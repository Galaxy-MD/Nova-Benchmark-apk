package com.novamark.omega.benchmark

import android.content.Context
import android.os.SystemClock
import com.novamark.omega.hardware.HardwareScanner
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class CpuScenario(
    val label: String,
    val durationMs: Long,
    val intensityMultiplier: Double
) {
    VORTEX("Vortex Strike", 12_000L, 1.3),
    ABYSSAL("Abyssal Core", 20_000L, 2.0),
    OMEGA("Omega Overkill", 30_000L, 3.0),
    HYPERION("Hyperion Max RAM+CPU", 40_000L, 4.2)
}

data class CpuBenchmarkLiveState(
    val isRunning: Boolean = false,
    val progressPct: Int = 0,
    val elapsedSec: Float = 0f,
    val totalOps: Long = 0L,
    val mopsPerSec: Double = 0.0,
    val ramStressMb: Long = 0L,
    val tempC: Float? = null,
    val maxTempC: Float? = null,
    val activeWorkers: Int = 0,
    val statusText: String = "Prêt"
)

data class CpuBenchmarkResult(
    val scenarioName: String,
    val score: Int,
    val totalOps: Long,
    val avgMopsPerSec: Double,
    val durationSec: Float,
    val maxTempC: Float?,
    val stoppedByThermalCut: Boolean,
    val stoppedManually: Boolean
)

class CpuBenchmarkEngine(private val context: Context) {

    companion object {
        const val THERMAL_CUT_CELSIUS = 70.0f
        const val THERMAL_WARN_CELSIUS = 60.0f
    }

    private val running = AtomicBoolean(false)
    private val manualStop = AtomicBoolean(false)
    private val thermalCut = AtomicBoolean(false)
    private val totalOpsCounter = AtomicLong(0L)
    private val activeRamMb = AtomicLong(0L)

    suspend fun runBenchmark(
        scenario: CpuScenario,
        onLiveUpdate: (CpuBenchmarkLiveState) -> Unit
    ): CpuBenchmarkResult = withContext(Dispatchers.Default) {
        if (running.getAndSet(true)) {
            return@withContext CpuBenchmarkResult(
                scenarioName = scenario.label,
                score = 0,
                totalOps = 0L,
                avgMopsPerSec = 0.0,
                durationSec = 0f,
                maxTempC = null,
                stoppedByThermalCut = false,
                stoppedManually = false
            )
        }

        manualStop.set(false)
        thermalCut.set(false)
        totalOpsCounter.set(0L)
        activeRamMb.set(0L)

        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(2)
        val workerCount = (cores * 2).coerceIn(4, 16)
        val startNano = System.nanoTime()
        val startMs = SystemClock.elapsedRealtime()
        var maxTemp: Float? = runCatching { HardwareScanner.readBestTemperature(context).first }.getOrNull()
        var lastSampleOps = 0L
        var lastSampleTime = startMs
        var currentMops = 0.0

        val workerJobs = List(workerCount) { workerIndex ->
            launch {
                var x = 1.137 + workerIndex * 0.19
                var y = 2.718 - workerIndex * 0.11
                val batchSize = (180_000 * scenario.intensityMultiplier).toInt().coerceAtLeast(80_000)

                // 2 x 2 Mo = 4 Mo par thread pour éviter l'OutOfMemoryError tout en brassant la RAM
                val intsPerBuffer = 524_288
                val memA = IntArray(intsPerBuffer) { idx -> (idx * 1103515245 + 12345 + workerIndex) }
                val memB = IntArray(intsPerBuffer) { idx -> (idx * 1664525 + 1013904223 - workerIndex) }
                activeRamMb.addAndGet(4L)

                var sinkGuard = 0
                try {
                    while (isActive && running.get()) {
                        var localSum = 0.0
                        val stride = 7
                        var memIdx = (workerIndex * 997) and (intsPerBuffer - 1)

                        for (i in 0 until batchSize) {
                            x = sin(x * 1.013 + i * 0.0031) * cos(y * 0.987 + i * 0.0053) + sqrt(abs(x * y) + 1.414)
                            if (x > 100.0 || x < -100.0) {
                                x = 1.137 + (i and 15) * 0.05
                            }
                            y = cos(x * 0.77 + i * 0.0023) * sin(y * 1.19 + i * 0.0041) + 0.5
                            localSum += x + y

                            if ((i and 3) == 0) {
                                val nextIdx = (memIdx + stride) and (intsPerBuffer - 1)
                                val mixed = (memA[memIdx] xor memB[nextIdx]) + i
                                memA[nextIdx] = mixed
                                memB[memIdx] = mixed.rotateLeft(5)
                                localSum += (mixed and 255) * 0.001
                                memIdx = nextIdx
                            }
                        }

                        if (localSum == Double.NaN) {
                            sinkGuard++
                        }
                        totalOpsCounter.addAndGet(batchSize.toLong() * 3L)
                        yield()
                    }
                } finally {
                    if (sinkGuard < 0) println(memA.size + memB.size)
                    activeRamMb.addAndGet(-4L)
                }
            }
        }

        val monitorJob = launch {
            while (isActive && running.get()) {
                delay(250L)
                val nowMs = SystemClock.elapsedRealtime()
                val elapsedMs = (nowMs - startMs).coerceAtLeast(0L)
                val tempVal: Float? = runCatching { HardwareScanner.readBestTemperature(context).first }.getOrNull()
                if (tempVal != null) {
                    maxTemp = maxTemp?.let { prev -> if (tempVal > prev) tempVal else prev } ?: tempVal
                    if (tempVal >= THERMAL_CUT_CELSIUS) {
                        thermalCut.set(true)
                        running.set(false)
                    }
                }

                val currentOps = totalOpsCounter.get()
                val dtSec = ((nowMs - lastSampleTime).coerceAtLeast(50L)) / 1000.0
                val deltaOps = (currentOps - lastSampleOps).coerceAtLeast(0L)
                currentMops = Math.round(((deltaOps / dtSec) / 1_000_000.0) * 10.0) / 10.0
                lastSampleOps = currentOps
                lastSampleTime = nowMs

                val pct = ((elapsedMs.toDouble() / scenario.durationMs.toDouble()) * 100.0)
                    .toInt()
                    .coerceIn(0, 100)

                val statusMsg = when {
                    thermalCut.get() -> "Coupure sécurité (${String.format("%.1f", tempVal ?: THERMAL_CUT_CELSIUS)}°C >= 70°C)"
                    tempVal != null && tempVal >= THERMAL_WARN_CELSIUS -> "Alerte chaleur (${String.format("%.1f", tempVal)}°C)"
                    else -> "Full CPU + RAM ($workerCount threads • ${activeRamMb.get()} Mo)"
                }

                withContext(NonCancellable + Dispatchers.Main) {
                    onLiveUpdate(
                        CpuBenchmarkLiveState(
                            isRunning = running.get(),
                            progressPct = pct,
                            elapsedSec = Math.round((elapsedMs / 1000f) * 10f) / 10f,
                            totalOps = currentOps,
                            mopsPerSec = currentMops,
                            ramStressMb = activeRamMb.get(),
                            tempC = tempVal,
                            maxTempC = maxTemp,
                            activeWorkers = workerCount,
                            statusText = statusMsg
                        )
                    )
                }

                if (elapsedMs >= scenario.durationMs) {
                    running.set(false)
                }
            }
        }

        try {
            monitorJob.join()
        } finally {
            running.set(false)
            workerJobs.forEach { it.cancel() }
            withContext(NonCancellable) {
                workerJobs.joinAll()
            }
            activeRamMb.set(0L)
        }

        val totalElapsedSec = ((System.nanoTime() - startNano).coerceAtLeast(1_000_000L)) / 1_000_000_000.0
        val finalOps = totalOpsCounter.get()
        val avgMops = Math.round(((finalOps / totalElapsedSec) / 1_000_000.0) * 10.0) / 10.0
        val computedScore = ((finalOps / 1_000_000.0) * 165.0 * scenario.intensityMultiplier)
            .toInt()
            .coerceAtLeast(100)

        val finalStatus = when {
            thermalCut.get() -> "Arrêté : température >= 70.0°C"
            manualStop.get() -> "Arrêté proprement"
            else -> "Terminé"
        }
        val endTemp: Float? = runCatching { HardwareScanner.readBestTemperature(context).first }.getOrNull()

        withContext(NonCancellable + Dispatchers.Main) {
            onLiveUpdate(
                CpuBenchmarkLiveState(
                    isRunning = false,
                    progressPct = 100,
                    elapsedSec = Math.round(totalElapsedSec.toFloat() * 10f) / 10f,
                    totalOps = finalOps,
                    mopsPerSec = 0.0,
                    ramStressMb = 0L,
                    tempC = endTemp,
                    maxTempC = maxTemp,
                    activeWorkers = 0,
                    statusText = finalStatus
                )
            )
        }

        CpuBenchmarkResult(
            scenarioName = scenario.label,
            score = computedScore,
            totalOps = finalOps,
            avgMopsPerSec = avgMops,
            durationSec = Math.round(totalElapsedSec.toFloat() * 10f) / 10f,
            maxTempC = maxTemp,
            stoppedByThermalCut = thermalCut.get(),
            stoppedManually = manualStop.get()
        )
    }

    fun stop() {
        manualStop.set(true)
        running.set(false)
    }
}

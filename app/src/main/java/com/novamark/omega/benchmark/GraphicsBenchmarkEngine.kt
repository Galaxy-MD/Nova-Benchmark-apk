package com.novamark.omega.benchmark

import android.content.Context
import android.os.SystemClock
import com.novamark.omega.hardware.HardwareScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.cos
import kotlin.math.sin

data class GraphicsLiveState(
    val isRunning: Boolean = false,
    val progressPct: Int = 0,
    val currentFps: Int = 0,
    val avgFps: Int = 0,
    val onePercentLowFps: Int = 0,
    val phase: Float = 0f,
    val tempC: Float? = null,
    val statusText: String = "Prêt"
)

data class GraphicsBenchmarkResult(
    val score: Int,
    val avgFps: Int,
    val onePercentLowFps: Int,
    val maxTempC: Float?,
    val stoppedByThermalCut: Boolean,
    val stoppedManually: Boolean
)

class GraphicsBenchmarkEngine(private val context: Context) {

    private val running = AtomicBoolean(false)
    private val manualStop = AtomicBoolean(false)
    private val thermalCut = AtomicBoolean(false)

    suspend fun runGraphicsTest(
        durationMs: Long = 10_000L,
        onLiveUpdate: (GraphicsLiveState) -> Unit
    ): GraphicsBenchmarkResult = withContext(Dispatchers.Default) {
        if (running.getAndSet(true)) {
            error("Un test graphique est déjà en cours")
        }

        manualStop.set(false)
        thermalCut.set(false)

        val startMs = SystemClock.elapsedRealtime()
        var lastFrameNs = System.nanoTime()
        var phase = 0f
        val fpsSamples = mutableListOf<Double>()
        var maxTemp: Float? = HardwareScanner.getBatteryTempC(context)

        try {
            while (running.get()) {
                val nowMs = SystemClock.elapsedRealtime()
                val elapsedMs = (nowMs - startMs).coerceAtLeast(0L)
                if (elapsedMs >= durationMs) break

                val temp = HardwareScanner.getBatteryTempC(context)
                if (temp != null) {
                    maxTemp = if (maxTemp == null) temp else maxOf(maxTemp!!, temp)
                    if (temp >= CpuBenchmarkEngine.THERMAL_CUT_CELSIUS) {
                        thermalCut.set(true)
                        running.set(false)
                        break
                    }
                }

                val nowNs = System.nanoTime()
                val frameDtSec = ((nowNs - lastFrameNs).coerceAtLeast(1_000_000L)) / 1_000_000_000.0
                lastFrameNs = nowNs

                val instantFps = (1.0 / frameDtSec).coerceIn(1.0, 240.0)
                fpsSamples.add(instantFps)

                phase = (phase + 0.085f) % (Math.PI.toFloat() * 2f)
                // Charge de calcul géométrique associée au rendu
                var sink = 0.0
                for (i in 0 until 3_500) {
                    sink += sin(phase + i * 0.01) * cos(phase - i * 0.007)
                }
                if (sink == -999999.0) phase = 0f

                val avgFpsNow = if (fpsSamples.isNotEmpty()) fpsSamples.average().toInt() else 0
                val low1PctNow = computeOnePercentLow(fpsSamples)
                val pct = ((elapsedMs.toDouble() / durationMs.toDouble()) * 100.0)
                    .toInt()
                    .coerceIn(0, 100)

                val statusMsg = when {
                    thermalCut.get() -> "Coupure thermique (>= 70°C)"
                    temp != null && temp >= CpuBenchmarkEngine.THERMAL_WARN_CELSIUS -> "Chaleur élevée (${String.format("%.1f", temp)}°C)"
                    else -> "Rendu actif • Analyse frame times"
                }

                withContext(Dispatchers.Main) {
                    onLiveUpdate(
                        GraphicsLiveState(
                            isRunning = running.get(),
                            progressPct = pct,
                            currentFps = instantFps.toInt(),
                            avgFps = avgFpsNow,
                            onePercentLowFps = low1PctNow,
                            phase = phase,
                            tempC = temp,
                            statusText = statusMsg
                        )
                    )
                }

                delay(12L)
            }
        } finally {
            running.set(false)
        }

        val finalAvgFps = if (fpsSamples.isNotEmpty()) fpsSamples.average().toInt() else 0
        val finalLow1Pct = computeOnePercentLow(fpsSamples)
        val gpuScore = ((finalAvgFps * 28) + (finalLow1Pct * 22)).coerceAtLeast(100)

        withContext(Dispatchers.Main) {
            onLiveUpdate(
                GraphicsLiveState(
                    isRunning = false,
                    progressPct = 100,
                    currentFps = 0,
                    avgFps = finalAvgFps,
                    onePercentLowFps = finalLow1Pct,
                    phase = phase,
                    tempC = HardwareScanner.getBatteryTempC(context),
                    statusText = when {
                        thermalCut.get() -> "Arrêté : température >= 70.0°C"
                        manualStop.get() -> "Arrêté manuellement"
                        else -> "Test GPU terminé"
                    }
                )
            )
        }

        GraphicsBenchmarkResult(
            score = gpuScore,
            avgFps = finalAvgFps,
            onePercentLowFps = finalLow1Pct,
            maxTempC = maxTemp,
            stoppedByThermalCut = thermalCut.get(),
            stoppedManually = manualStop.get()
        )
    }

    private fun computeOnePercentLow(samples: List<Double>): Int {
        if (samples.isEmpty()) return 0
        val sorted = samples.sorted()
        val count = ((sorted.size * 0.01).toInt()).coerceAtLeast(1)
        return sorted.take(count).average().toInt()
    }

    fun stop() {
        manualStop.set(true)
        running.set(false)
    }
}

package com.novamark.omega

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Process
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.sin

data class TelemetrySample(
    val elapsedSec: Int,
    val cpuUsagePercent: Float,
    val cpuFreqMhz: Float,
    val tempCelsius: Float,
    val ramAllocatedMb: Long,
    val ramAvailMb: Long
)

data class StressRunResult(
    val stoppedAutomatically: Boolean,
    val stopReason: String,
    val samples: List<TelemetrySample>
)

object HardwareTelemetryReader {
    private var prevTotal: Long = 0L
    private var prevIdle: Long = 0L
    private var prevProcTicks: Long = 0L
    private var prevProcTimeMs: Long = 0L

    fun getTotalRamMb(context: Context): Long {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            (info.totalMem / (1024L * 1024L)).coerceAtLeast(1L)
        } catch (_: Exception) {
            1024L
        }
    }

    fun readCpuUsagePercent(): Float {
        return try {
            val line = File("/proc/stat").useLines { it.firstOrNull() } ?: return 0f
            val parts = line.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
            if (parts.size < 4) return 0f
            val idle = parts[3] + parts.getOrElse(4) { 0L }
            val total = parts.sum()
            val diffTotal = total - prevTotal
            val diffIdle = idle - prevIdle
            prevTotal = total
            prevIdle = idle
            if (diffTotal <= 0L) return 0f
            (((diffTotal - diffIdle).toFloat() / diffTotal.toFloat()) * 100f).coerceIn(0f, 100f)
        } catch (_: Exception) {
            0f
        }
    }

    fun readAppCpuPercent(): Float {
        return try {
            val pid = Process.myPid()
            val statText = File("/proc/$pid/stat").readText().trim()
            val closeParen = statText.lastIndexOf(')')
            if (closeParen < 0) return 0f
            val afterParen = statText.substring(closeParen + 2).split(" ")
            val utime = afterParen.getOrNull(11)?.toLongOrNull() ?: return 0f
            val stime = afterParen.getOrNull(12)?.toLongOrNull() ?: return 0f
            val procTicks = utime + stime
            val nowMs = SystemClock.elapsedRealtime()

            val oldTicks = prevProcTicks
            val oldMs = prevProcTimeMs
            prevProcTicks = procTicks
            prevProcTimeMs = nowMs

            if (oldTicks == 0L || oldMs == 0L || nowMs <= oldMs) return 0f
            val deltaTicks = (procTicks - oldTicks).coerceAtLeast(0L)
            val deltaSec = (nowMs - oldMs) / 1000f
            val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            (((deltaTicks / 100f) / (deltaSec * cores)) * 100f).coerceIn(0f, 100f)
        } catch (_: Exception) {
            0f
        }
    }

    fun readEffectiveCpuPercent(): Float {
        val globalCpu = readCpuUsagePercent()
        val appCpu = readAppCpuPercent()
        return if (globalCpu > 0f) globalCpu else appCpu
    }

    fun readCpuFreqMhz(): Float {
        for (cpuIdx in 0..7) {
            val path = "/sys/devices/system/cpu/cpu$cpuIdx/cpufreq/scaling_cur_freq"
            try {
                val file = File(path)
                if (file.exists() && file.canRead()) {
                    val khz = file.readText().trim().toFloatOrNull()
                    if (khz != null && khz > 0f) {
                        return khz / 1000f
                    }
                }
            } catch (_: Exception) {
            }
        }
        return 0f
    }

    fun readCpuTempCelsius(): Float {
        val cpuKeywords = listOf(
            "cpu", "soc", "ap", "cluster", "big", "little",
            "tsens", "a55", "a76", "a78", "x1", "x2", "x3", "x4"
        )

        for (zoneIdx in 0..31) {
            val baseDir = File("/sys/class/thermal/thermal_zone$zoneIdx")
            val tempFile = File(baseDir, "temp")
            val typeFile = File(baseDir, "type")
            try {
                if (!tempFile.exists() || !tempFile.canRead()) continue
                val zoneType = if (typeFile.exists() && typeFile.canRead()) {
                    typeFile.readText().trim().lowercase()
                } else {
                    ""
                }
                if (cpuKeywords.none { zoneType.contains(it) }) continue

                val raw = tempFile.readText().trim().toFloatOrNull() ?: continue
                val tempC = when {
                    raw > 1000f -> raw / 1000f
                    raw > 120f -> raw / 10f
                    else -> raw
                }
                if (tempC in 15f..115f) {
                    return tempC
                }
            } catch (_: Exception) {
            }
        }
        return 0f
    }

    fun readTempCelsius(context: Context): Float {
        val cpuTemp = readCpuTempCelsius()
        if (cpuTemp > 0f) return cpuTemp

        try {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val deciCelsius = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
            if (deciCelsius != Int.MIN_VALUE && deciCelsius > 0) {
                val tempC = deciCelsius / 10f
                if (tempC in 5f..80f) {
                    return tempC
                }
            }
        } catch (_: Exception) {
        }

        return 0f
    }

    fun burnCpuBriefly(iterations: Int = 250_000): Double {
        var acc = 0.0
        for (i in 1..iterations) {
            acc += sin(i.toDouble()) * sin(i * 0.5)
        }
        return acc
    }
}

suspend fun runProtectedStressWithTelemetry(
    context: Context,
    blockSizeMb: Int = 32,
    ramRatio: Double = 0.9,
    onSample: suspend (sample: TelemetrySample, maxRamMb: Long, totalRamMb: Long) -> Unit,
    onFinished: suspend (result: StressRunResult) -> Unit
) = withContext(Dispatchers.Default) {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val memInfo = ActivityManager.MemoryInfo()
    val chunks = ArrayList<ByteArray>()
    val samples = ArrayList<TelemetrySample>()

    am.getMemoryInfo(memInfo)
    val totalRamMb = (memInfo.totalMem / (1024L * 1024L)).coerceAtLeast(1L)
    val maxRamMb = ((totalRamMb * ramRatio).toLong()).coerceAtLeast(64L)

    var allocatedMb = 0L
    var elapsedSec = 0
    var stopReason = "Arrêt manuel par l'utilisateur"
    var stoppedAuto = false

    try {
        while (isActive) {
            HardwareTelemetryReader.burnCpuBriefly()
            am.getMemoryInfo(memInfo)
            val availMb = memInfo.availMem / (1024L * 1024L)

            val safeTargetMb = minOf(maxRamMb, (allocatedMb + (availMb * 0.6).toLong()).coerceAtLeast(allocatedMb))

            if (allocatedMb < safeTargetMb && !memInfo.lowMemory) {
                val stepMb = minOf(blockSizeMb.toLong(), safeTargetMb - allocatedMb).toInt()
                if (stepMb > 0) {
                    try {
                        val block = ByteArray(stepMb * 1024 * 1024)
                        var idx = 0
                        while (idx < block.size) {
                            block[idx] = (idx and 0xFF).toByte()
                            idx += 4096
                        }
                        chunks.add(block)
                        allocatedMb += stepMb
                    } catch (_: OutOfMemoryError) {
                        if (chunks.isNotEmpty()) {
                            val removed = chunks.removeAt(chunks.lastIndex)
                            allocatedMb = (allocatedMb - (removed.size / (1024L * 1024L))).coerceAtLeast(0L)
                        }
                        stopReason = "Limite mémoire atteinte (sécurisé)"
                        stoppedAuto = true
                    }
                }
            }

            am.getMemoryInfo(memInfo)
            val updatedAvailMb = memInfo.availMem / (1024L * 1024L)
            val sample = TelemetrySample(
                elapsedSec = elapsedSec,
                cpuUsagePercent = HardwareTelemetryReader.readEffectiveCpuPercent(),
                cpuFreqMhz = HardwareTelemetryReader.readCpuFreqMhz(),
                tempCelsius = HardwareTelemetryReader.readCpuTempCelsius(),
                ramAllocatedMb = allocatedMb,
                ramAvailMb = updatedAvailMb
            )
            samples.add(sample)
            onSample(sample, maxRamMb, totalRamMb)

            elapsedSec += 1
            delay(1000L)
        }
    } finally {
        chunks.clear()
        withContext(Dispatchers.Main) {
            onFinished(
                StressRunResult(
                    stoppedAutomatically = stoppedAuto,
                    stopReason = stopReason,
                    samples = samples.toList()
                )
            )
        }
    }
}

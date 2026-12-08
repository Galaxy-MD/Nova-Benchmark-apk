package com.novamark.omega

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext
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

    fun getTotalRamMb(context: Context): Long {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.totalMem / (1024 * 1024)
    }

    fun readCpuUsagePercent(): Float {
        return try {
            val line = File("/proc/stat").useLines { it.firstOrNull() } ?: return 0f
            val parts = line.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
            if (parts.size < 4) return 0f
            val idle = parts[3] + (parts.getOrElse(4) { 0L })
            val total = parts.sum()
            val diffTotal = (total - prevTotal).coerceAtLeast(1L)
            val diffIdle = (idle - prevIdle).coerceAtLeast(0L)
            prevTotal = total
            prevIdle = idle
            (((diffTotal - diffIdle).toFloat() / diffTotal.toFloat()) * 100f).coerceIn(0f, 100f)
        } catch (_: Exception) {
            0f
        }
    }

    fun readCpuFreqMhz(): Float {
        return try {
            val khz = File("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq")
                .readText()
                .trim()
                .toFloatOrNull() ?: return 0f
            khz / 1000f
        } catch (_: Exception) {
            0f
        }
    }

    fun readTempCelsius(context: Context): Float {
        return try {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val deciCelsius = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
            if (deciCelsius > 0) deciCelsius / 10f else 0f
        } catch (_: Exception) {
            0f
        }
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
    blockSizeMb: Int = 64,
    ramRatio: Double = 0.9,
    minFreeRamMb: Long = 512L,
    maxTempCelsius: Float = 45.0f,
    onSample: suspend (sample: TelemetrySample, maxRamMb: Long, totalRamMb: Long) -> Unit,
    onFinished: suspend (result: StressRunResult) -> Unit
) = withContext(Dispatchers.Default) {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val memInfo = ActivityManager.MemoryInfo()
    val chunks = mutableListOf<ByteArray>()
    val samples = mutableListOf<TelemetrySample>()

    am.getMemoryInfo(memInfo)
    val totalRamMb = memInfo.totalMem / (1024 * 1024)
    val maxRamMb = ((totalRamMb * ramRatio).toLong()).coerceAtLeast(128L)

    var allocatedMb = 0L
    var elapsedSec = 0
    var stoppedAuto = false
    var stopReason = "Arrêt manuel par l'utilisateur"

    try {
        while (coroutineContext.isActive) {
            HardwareTelemetryReader.burnCpuBriefly()

            am.getMemoryInfo(memInfo)
            val availMb = memInfo.availMem / (1024 * 1024)
            val cpuUsage = HardwareTelemetryReader.readCpuUsagePercent()
            val cpuFreq = HardwareTelemetryReader.readCpuFreqMhz()
            val tempC = HardwareTelemetryReader.readTempCelsius(context)

            val sample = TelemetrySample(
                elapsedSec = elapsedSec,
                cpuUsagePercent = cpuUsage,
                cpuFreqMhz = cpuFreq,
                tempCelsius = tempC,
                ramAllocatedMb = allocatedMb,
                ramAvailMb = availMb
            )
            samples.add(sample)
            onSample(sample, maxRamMb, totalRamMb)

            if (memInfo.lowMemory) {
                stoppedAuto = true
                stopReason = "Saturation mémoire détectée (lowMemory actif)"
                break
            }
            if (availMb < minFreeRamMb) {
                stoppedAuto = true
                stopReason = "RAM libre critique (${availMb} Mo < ${minFreeRamMb} Mo)"
                break
            }
            if (tempC > 0f && tempC >= maxTempCelsius) {
                stoppedAuto = true
                stopReason = "Température limite atteinte (${tempC} °C >= ${maxTempCelsius} °C)"
                break
            }

            if (allocatedMb < maxRamMb) {
                val stepMb = minOf(blockSizeMb.toLong(), maxRamMb - allocatedMb).toInt()
                if (stepMb > 0) {
                    val block = ByteArray(stepMb * 1024 * 1024)
                    var idx = 0
                    while (idx < block.size) {
                        block[idx] = (idx and 0xFF).toByte()
                        idx += 4096
                    }
                    chunks.add(block)
                    allocatedMb += stepMb
                }
            }

            elapsedSec += 1
            delay(1000L)
        }
    } catch (_: OutOfMemoryError) {
        stoppedAuto = true
        stopReason = "Saturation mémoire (OutOfMemoryError intercepté)"
        if (chunks.isNotEmpty()) chunks.removeLastOrNull()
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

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
                // Essaie le cœur suivant si l'accès est refusé
            }
        }
        return 0f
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

            // Garde une marge de sécurité pour éviter que le système ne tue l'appli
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
                cpuUsagePercent = HardwareTelemetryReader.readCpuUsagePercent(),
                cpuFreqMhz = HardwareTelemetryReader.readCpuFreqMhz(),
                tempCelsius = HardwareTelemetryReader.readTempCelsius(context),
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

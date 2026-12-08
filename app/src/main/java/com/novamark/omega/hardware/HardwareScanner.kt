package com.novamark.omega.hardware

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class DeviceSpecs(
    val deviceName: String,
    val osVersion: String,
    val cpuName: String,
    val cores: Int,
    val cpuCurMhz: Int,
    val cpuMaxMhz: Int,
    val totalRamMb: Long,
    val usedRamMb: Long,
    val ramUsedPct: Int,
    val totalStorageGb: Long,
    val freeStorageGb: Long,
    val batteryTempC: Float?,
    val cpuMops: Double = 0.0
)

object HardwareScanner {

    fun detectRealCpuName(): String {
        val parts = linkedSetOf<String>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val socModel = Build.SOC_MODEL?.trim().orEmpty()
            val socMfr = Build.SOC_MANUFACTURER?.trim().orEmpty()
            if (socModel.isNotEmpty() && !socModel.equals("unknown", ignoreCase = true)) {
                if (socMfr.isNotEmpty() && !socMfr.equals("unknown", ignoreCase = true)
                    && !socModel.contains(socMfr, ignoreCase = true)
                ) {
                    parts.add("$socMfr $socModel")
                } else {
                    parts.add(socModel)
                }
            }
        }

        runCatching {
            File("/proc/cpuinfo").useLines { lines ->
                lines.forEach { line ->
                    val lower = line.lowercase()
                    if (lower.startsWith("hardware") || lower.startsWith("model name")) {
                        val value = line.substringAfter(':', "").trim()
                        if (value.isNotEmpty()
                            && !value.startsWith("aarch64", ignoreCase = true)
                            && !value.startsWith("processor", ignoreCase = true)
                        ) {
                            parts.add(value)
                        }
                    }
                }
            }
        }

        val hw = Build.HARDWARE?.trim().orEmpty()
        if (hw.isNotEmpty() && !hw.equals("goldfish", true) && !hw.equals("ranchu", true)) {
            parts.add(hw)
        }

        val board = Build.BOARD?.trim().orEmpty()
        if (board.isNotEmpty()) {
            parts.add("Board:$board")
        }

        return if (parts.isEmpty()) {
            "ARM (${System.getProperty("os.arch") ?: "Android"})"
        } else {
            parts.joinToString(" • ")
        }
    }

    private fun readFreqMhz(path: String): Int {
        return runCatching {
            val khz = File(path).readText().trim().toLong()
            if (khz > 0) (khz / 1000L).toInt() else -1
        }.getOrDefault(-1)
    }

    fun getCurrentCpuFrequencies(): Pair<Int, Int> {
        var curMax = -1
        var specMax = -1
        val cores = Runtime.getRuntime().availableProcessors()
        for (i in 0 until cores) {
            val c = readFreqMhz("/sys/devices/system/cpu/cpu$i/cpufreq/scaling_cur_freq")
            if (c > curMax) curMax = c
            val m = readFreqMhz("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq")
            if (m > specMax) specMax = m
        }
        return curMax to specMax
    }

    fun getBatteryTempC(context: Context): Float? {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val raw = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        return if (raw > 0) raw / 10f else null
    }

    fun measureCpuMops(iterations: Int = 800_000): Double {
        val t0 = System.nanoTime()
        var acc = 1.07
        for (i in 0 until iterations) {
            acc = ((acc * 1.0000017 + sin(i * 0.0019) * cos(i * 0.0011) + sqrt(abs(acc) + 1.0)) % 983.0)
        }
        val elapsedSec = ((System.nanoTime() - t0).coerceAtLeast(100_000L)) / 1_000_000_000.0
        val ops = iterations.toDouble() * 3.0
        return if (acc == -99999.0) 0.0 else Math.round(((ops / elapsedSec) / 1_000_000.0) * 10.0) / 10.0
    }

    fun scanAll(context: Context, withCpuProbe: Boolean = false): DeviceSpecs {
        val (curMhz, maxMhz) = getCurrentCpuFrequencies()

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        var totalRamMb = 0L
        var usedRamMb = 0L
        var ramPct = 0
        if (am != null) {
            am.getMemoryInfo(memInfo)
            totalRamMb = memInfo.totalMem / (1024 * 1024)
            val availMb = memInfo.availMem / (1024 * 1024)
            usedRamMb = (totalRamMb - availMb).coerceAtLeast(0L)
            ramPct = if (totalRamMb > 0) ((usedRamMb * 100) / totalRamMb).toInt() else 0
        }

        val stat = StatFs(Environment.getDataDirectory().path)
        val totalBytes = stat.blockSizeLong * stat.blockCountLong
        val freeBytes = stat.blockSizeLong * stat.availableBlocksLong
        val totalGb = Math.round(totalBytes / (1024.0 * 1024.0 * 1024.0))
        val freeGb = Math.round(freeBytes / (1024.0 * 1024.0 * 1024.0))

        val mops = if (withCpuProbe) measureCpuMops() else 0.0

        return DeviceSpecs(
            deviceName = "${Build.MANUFACTURER} ${Build.MODEL}",
            osVersion = "Android ${Build.VERSION.RELEASE}",
            cpuName = detectRealCpuName(),
            cores = Runtime.getRuntime().availableProcessors(),
            cpuCurMhz = curMhz,
            cpuMaxMhz = maxMhz,
            totalRamMb = totalRamMb,
            usedRamMb = usedRamMb,
            ramUsedPct = ramPct,
            totalStorageGb = totalGb,
            freeStorageGb = freeGb,
            batteryTempC = getBatteryTempC(context),
            cpuMops = mops
        )
    }
}

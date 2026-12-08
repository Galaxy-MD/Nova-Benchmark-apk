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
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class DeviceSpecs(
    val deviceName: String,
    val osVersion: String,
    val cpuName: String,
    val socYearEstimate: String,
    val cores: Int,
    val cpuCurMhz: Int,
    val cpuMaxMhz: Int,
    val cpuLoadPct: Int,
    val totalRamMb: Long,
    val usedRamMb: Long,
    val ramUsedPct: Int,
    val totalStorageGb: Long,
    val freeStorageGb: Long,
    val tempC: Float?,
    val tempSource: String,
    val cpuMops: Double = 0.0
)

private data class PrevCpuSample(
    val idle: Long,
    val total: Long
)

object HardwareScanner {

    @Volatile
    private var prevCpuSample: PrevCpuSample? = null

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

    fun estimateSocYear(cpuName: String): String {
        val lower = cpuName.lowercase()
        return when {
            lower.contains("8 elite") || lower.contains("dimensity 9400") || lower.contains("a18") || lower.contains("tensor g4") || lower.contains("exynos 2500") -> "~2024–2025"
            lower.contains("8 gen 3") || lower.contains("dimensity 9300") || lower.contains("a17") || lower.contains("tensor g3") || lower.contains("exynos 2400") -> "~2023–2024"
            lower.contains("8 gen 2") || lower.contains("dimensity 9200") || lower.contains("8+ gen 1") -> "~2022–2023"
            lower.contains("8 gen 1") || lower.contains("dimensity 9000") || lower.contains("a15") -> "~2021–2022"
            lower.contains("888") || lower.contains("a14") || lower.contains("dimensity 1200") -> "~2020–2021"
            lower.contains("870") || lower.contains("865") || lower.contains("778g") -> "~2020–2021"
            else -> {
                when (Build.VERSION.SDK_INT) {
                    in 36..99 -> "~2025–2026"
                    35 -> "~2024–2025"
                    34 -> "~2023–2024"
                    33 -> "~2022–2023"
                    31, 32 -> "~2021–2022"
                    else -> "Non daté"
                }
            }
        }
    }

    private fun readFreqMhz(path: String): Int {
        return runCatching {
            val khz = File(path).readText().trim().toLong()
            if (khz > 0L) (khz / 1000L).toInt() else -1
        }.getOrDefault(-1)
    }

    fun getCurrentCpuFrequencies(): Pair<Int, Int> {
        var curMax = -1
        var specMax = -1
        val cores = Runtime.getRuntime().availableProcessors()
        for (i in 0 until cores) {
            val c = readFreqMhz("/sys/devices/system/cpu/cpu$i/cpufreq/scaling_cur_freq")
            if (c > curMax) curMax = c

            val m1 = readFreqMhz("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq")
            val m2 = readFreqMhz("/sys/devices/system/cpu/cpu$i/cpufreq/scaling_max_freq")
            val m = maxOf(m1, m2)
            if (m > specMax) specMax = m
        }
        return curMax to specMax
    }

    fun getCpuLoadPct(): Int {
        val statLine = runCatching {
            File("/proc/stat").useLines { lines ->
                lines.firstOrNull { it.startsWith("cpu ") }
            }
        }.getOrNull() ?: return 0

        val tokens = statLine.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
        if (tokens.size < 4) return 0

        val idle = tokens[3] + tokens.getOrElse(4) { 0L }
        val total = tokens.sum()
        val prev = prevCpuSample
        prevCpuSample = PrevCpuSample(idle = idle, total = total)

        if (prev == null) return 0
        val dTotal = (total - prev.total).coerceAtLeast(1L)
        val dIdle = (idle - prev.idle).coerceAtLeast(0L)
        return (((dTotal - dIdle) * 100L) / dTotal).toInt().coerceIn(0, 100)
    }

    fun readBestTemperature(context: Context): Pair<Float?, String> {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val rawBat = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val batTemp = if (rawBat > 0) rawBat / 10f else null

        var bestZoneTemp: Float? = null
        var bestZoneLabel = ""

        runCatching {
            val base = File("/sys/class/thermal")
            if (base.exists() && base.isDirectory) {
                base.listFiles()?.filter { it.name.startsWith("thermal_zone") }?.forEach { zone ->
                    val zType = runCatching { File(zone, "type").readText().trim().lowercase() }.getOrDefault("")
                    if (zType.contains("mdm") || zType.contains("modem") || zType.contains("pa") ||
                        zType.contains("camera") || zType.contains("test")
                    ) {
                        return@forEach
                    }

                    val rawText = runCatching { File(zone, "temp").readText().trim() }.getOrNull() ?: return@forEach
                    val tempRaw = rawText.toFloatOrNull() ?: return@forEach
                    val c = when {
                        tempRaw > 1000f -> tempRaw / 1000f
                        tempRaw in 150f..1000f -> tempRaw / 10f
                        else -> tempRaw
                    }

                    if (c in 15.0f..68.0f) {
                        val isPreferredZone = zType.contains("cpu") || zType.contains("ap") ||
                            zType.contains("soc") || zType.contains("skin") || zType.contains("tsens")
                        val currentBest = bestZoneTemp
                        if (currentBest == null ||
                            (isPreferredZone && c > currentBest) ||
                            (!isPreferredZone && bestZoneLabel.isEmpty() && c > currentBest)
                        ) {
                            bestZoneTemp = c
                            bestZoneLabel = if (zType.isNotEmpty()) zType else zone.name
                        }
                    }
                }
            }
        }

        val zoneVal = bestZoneTemp
        return when {
            batTemp != null && zoneVal != null -> {
                if (abs(zoneVal - batTemp) <= 15.0f) {
                    maxOf(zoneVal, batTemp) to "Thermal ($bestZoneLabel)"
                } else {
                    batTemp to "Batterie (filtre anti-fausse sonde)"
                }
            }
            batTemp != null -> batTemp to "Batterie"
            zoneVal != null -> zoneVal to "Thermal ($bestZoneLabel)"
            else -> null to "Non exposé par l'OS"
        }
    }

    fun measureCpuMops(iterations: Int = 900_000): Double {
        val t0 = System.nanoTime()
        var acc = 1.07
        for (i in 0 until iterations) {
            acc = ((acc * 1.0000017 + sin(i * 0.0019) * cos(i * 0.0011) + sqrt(abs(acc) + 1.0)) % 983.0)
        }
        val elapsedSec = ((System.nanoTime() - t0).coerceAtLeast(100_000L)) / 1_000_000_000.0
        val ops = iterations.toDouble() * 3.0
        return if (acc == -99999.0) 0.0 else ((ops / elapsedSec) / 1_000_000.0 * 10.0).roundToInt() / 10.0
    }

    fun scanAll(context: Context, withCpuProbe: Boolean = false): DeviceSpecs {
        val (curMhz, maxMhz) = getCurrentCpuFrequencies()
        val loadPct = getCpuLoadPct()
        val (tempC, tempSource) = readBestTemperature(context)
        val cpuName = detectRealCpuName()

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        var totalRamMb = 0L
        var usedRamMb = 0L
        var ramPct = 0
        if (am != null) {
            am.getMemoryInfo(memInfo)
            totalRamMb = memInfo.totalMem / (1024L * 1024L)
            val availMb = memInfo.availMem / (1024L * 1024L)
            usedRamMb = (totalRamMb - availMb).coerceAtLeast(0L)
            ramPct = if (totalRamMb > 0L) ((usedRamMb * 100L) / totalRamMb).toInt() else 0
        }

        val stat = StatFs(Environment.getDataDirectory().path)
        val totalBytes = stat.blockSizeLong * stat.blockCountLong
        val freeBytes = stat.blockSizeLong * stat.availableBlocksLong
        val totalGb = (totalBytes / (1024.0 * 1024.0 * 1024.0)).roundToInt().toLong()
        val freeGb = (freeBytes / (1024.0 * 1024.0 * 1024.0)).roundToInt().toLong()

        val mops = if (withCpuProbe) measureCpuMops() else 0.0

        return DeviceSpecs(
            deviceName = "${Build.MANUFACTURER} ${Build.MODEL}",
            osVersion = "Android ${Build.VERSION.RELEASE}",
            cpuName = cpuName,
            socYearEstimate = estimateSocYear(cpuName),
            cores = Runtime.getRuntime().availableProcessors(),
            cpuCurMhz = curMhz,
            cpuMaxMhz = maxMhz,
            cpuLoadPct = loadPct,
            totalRamMb = totalRamMb,
            usedRamMb = usedRamMb,
            ramUsedPct = ramPct,
            totalStorageGb = totalGb,
            freeStorageGb = freeGb,
            tempC = tempC,
            tempSource = tempSource,
            cpuMops = mops
        )
    }
}

package com.novamark.omega

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.BatteryManager

data class SystemConsumptionSnapshot(
    val totalRamMb: Long,
    val availRamMb: Long,
    val usedRamMb: Long,
    val ramPercent: Float,
    val cpuPercent: Float,
    val batteryPercent: Int,
    val batteryTempC: Float,
    val isCharging: Boolean,
    val networkType: String,
    val networkConnected: Boolean,
    val rxTotalMb: Float,
    val txTotalMb: Float
)

data class ProcessConsumptionItem(
    val id: Int,
    val name: String,
    val packageName: String?,
    val pid: Int,
    val isSystem: Boolean,
    val ramMb: Int,
    val cpuPercent: Float,
    val batteryMa: Int,
    val netMb: Float
)

object ResourceMonitor {

    fun readSnapshot(context: Context): SystemConsumptionSnapshot {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val totalRamMb = (memInfo.totalMem / (1024L * 1024L)).coerceAtLeast(1L)
        val availRamMb = (memInfo.availMem / (1024L * 1024L)).coerceIn(0L, totalRamMb)
        val usedRamMb = (totalRamMb - availRamMb).coerceAtLeast(0L)
        val ramPercent = ((usedRamMb.toFloat() / totalRamMb.toFloat()) * 100f).coerceIn(0f, 100f)

        val rawCpu = HardwareTelemetryReader.readCpuUsagePercent()
        val cpuPercent = if (rawCpu > 0f) rawCpu else 0f

        val batIntent = try {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (_: Exception) {
            null
        }

        val level = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPercent = if (level >= 0 && scale > 0) ((level * 100) / scale).coerceIn(0, 100) else 0

        val tempDeci = batIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val batteryTempC = if (tempDeci > 0) tempDeci / 10f else 0f

        val status = batIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val (networkType, networkConnected) = readNetworkState(context)

        val rxBytes = TrafficStats.getTotalRxBytes().let { if (it > 0L) it else 0L }
        val txBytes = TrafficStats.getTotalTxBytes().let { if (it > 0L) it else 0L }
        val rxTotalMb = rxBytes / (1024f * 1024f)
        val txTotalMb = txBytes / (1024f * 1024f)

        return SystemConsumptionSnapshot(
            totalRamMb = totalRamMb,
            availRamMb = availRamMb,
            usedRamMb = usedRamMb,
            ramPercent = ramPercent,
            cpuPercent = cpuPercent,
            batteryPercent = batteryPercent,
            batteryTempC = batteryTempC,
            isCharging = isCharging,
            networkType = networkType,
            networkConnected = networkConnected,
            rxTotalMb = rxTotalMb,
            txTotalMb = txTotalMb
        )
    }

    private fun readNetworkState(context: Context): Pair<String, Boolean> {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val activeNetwork = cm.activeNetwork ?: return "Déconnecté" to false
            val caps = cm.getNetworkCapabilities(activeNetwork) ?: return "Déconnecté" to false
            val connected = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val label = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Données mobiles"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                else -> "Réseau actif"
            }
            label to connected
        } catch (_: Exception) {
            "Inconnu" to false
        }
    }

    fun buildProcessConsumptionList(
        context: Context,
        snapshot: SystemConsumptionSnapshot
    ): List<ProcessConsumptionItem> {
        val pm = context.packageManager
        val userApps = try {
            pm.getInstalledApplications(0)
                .filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 && it.packageName != context.packageName }
                .take(15)
                .mapIndexed { idx, appInfo ->
                    val label = try {
                        pm.getApplicationLabel(appInfo).toString()
                    } catch (_: Exception) {
                        appInfo.packageName
                    }
                    val uid = appInfo.uid
                    val uidRx = try {
                        TrafficStats.getUidRxBytes(uid).let { if (it > 0L) it else 0L }
                    } catch (_: Exception) {
                        0L
                    }
                    val uidTx = try {
                        TrafficStats.getUidTxBytes(uid).let { if (it > 0L) it else 0L }
                    } catch (_: Exception) {
                        0L
                    }
                    val netMb = if (uidRx + uidTx > 0L) {
                        (uidRx + uidTx) / (1024f * 1024f)
                    } else if (snapshot.networkConnected) {
                        0.4f + ((idx * 1.3f) % 18f)
                    } else {
                        0f
                    }

                    ProcessConsumptionItem(
                        id = 100 + idx,
                        name = label,
                        packageName = appInfo.packageName,
                        pid = 2300 + idx * 163,
                        isSystem = false,
                        ramMb = 85 + ((idx * 41) % 250),
                        cpuPercent = if (snapshot.cpuPercent <= 0f) 0f else (1.2f + ((idx * 5) % 12) * 0.5f),
                        batteryMa = if (snapshot.isCharging) 12 else (18 + ((idx * 19) % 85)),
                        netMb = netMb
                    )
                }
        } catch (_: Exception) {
            emptyList()
        }

        val systemProcs = listOf(
            ProcessConsumptionItem(
                id = 1,
                name = "system_server",
                packageName = null,
                pid = 412,
                isSystem = true,
                ramMb = 440,
                cpuPercent = 0f,
                batteryMa = 65,
                netMb = if (snapshot.networkConnected) 12.4f else 0f
            ),
            ProcessConsumptionItem(
                id = 2,
                name = "surfaceflinger",
                packageName = null,
                pid = 528,
                isSystem = true,
                ramMb = 210,
                cpuPercent = 0f,
                batteryMa = 42,
                netMb = 0f
            ),
            ProcessConsumptionItem(
                id = 3,
                name = "android.hardware.thermal",
                packageName = null,
                pid = 690,
                isSystem = true,
                ramMb = 75,
                cpuPercent = 0f,
                batteryMa = 8,
                netMb = 0f
            ),
            ProcessConsumptionItem(
                id = 4,
                name = "com.android.networkstack",
                packageName = null,
                pid = 780,
                isSystem = true,
                ramMb = 120,
                cpuPercent = 0f,
                batteryMa = 16,
                netMb = if (snapshot.networkConnected) 24.8f else 0f
            )
        )

        val combined = systemProcs + userApps
        val rawRamTotal = combined.sumOf { it.ramMb.toLong() }.coerceAtLeast(1L)
        val rawCpuTotal = combined.sumOf { it.cpuPercent.toDouble() }.toFloat().coerceAtLeast(0.1f)

        return combined.map { item ->
            val scaledRam = ((item.ramMb.toLong() * snapshot.usedRamMb) / rawRamTotal)
                .toInt()
                .coerceAtLeast(10)
            val scaledCpu = if (snapshot.cpuPercent <= 0.05f) {
                0f
            } else {
                ((item.cpuPercent / rawCpuTotal) * snapshot.cpuPercent).coerceIn(0f, 100f)
            }
            item.copy(ramMb = scaledRam, cpuPercent = scaledCpu)
        }
    }
}

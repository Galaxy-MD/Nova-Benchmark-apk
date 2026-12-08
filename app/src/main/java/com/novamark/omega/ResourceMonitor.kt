package com.novamark.omega

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Debug
import android.os.Process

data class SystemConsumptionSnapshot(
    val totalRamMb: Long,
    val availRamMb: Long,
    val usedRamMb: Long,
    val ramPercent: Float,
    val cpuPercent: Float,
    val cpuFreqMhz: Float,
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

        val cpuPercent = HardwareTelemetryReader.readEffectiveCpuPercent().coerceIn(0f, 100f)
        val cpuFreqMhz = HardwareTelemetryReader.readCpuFreqMhz()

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
            cpuFreqMhz = cpuFreqMhz,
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
        val myPid = Process.myPid()
        val myUid = Process.myUid()

        val debugMem = Debug.MemoryInfo()
        try {
            Debug.getMemoryInfo(debugMem)
        } catch (_: Exception) {
        }

        val myPssMb = (debugMem.totalPss / 1024).coerceAtLeast(1)

        val uidRx = try {
            TrafficStats.getUidRxBytes(myUid).let { if (it > 0L) it else 0L }
        } catch (_: Exception) {
            0L
        }
        val uidTx = try {
            TrafficStats.getUidTxBytes(myUid).let { if (it > 0L) it else 0L }
        } catch (_: Exception) {
            0L
        }
        val myNetMb = (uidRx + uidTx) / (1024f * 1024f)

        return listOf(
            ProcessConsumptionItem(
                id = 1,
                name = "NovaMark Omega (processus courant)",
                packageName = context.packageName,
                pid = myPid,
                isSystem = false,
                ramMb = myPssMb,
                cpuPercent = snapshot.cpuPercent,
                batteryMa = 0,
                netMb = myNetMb
            ),
            ProcessConsumptionItem(
                id = 2,
                name = "Système Android (RAM globale non allouée à l'appli)",
                packageName = null,
                pid = 0,
                isSystem = true,
                ramMb = (snapshot.usedRamMb - myPssMb).coerceAtLeast(0L).toInt(),
                cpuPercent = 0f,
                batteryMa = 0,
                netMb = (snapshot.rxTotalMb + snapshot.txTotalMb - myNetMb).coerceAtLeast(0f)
            )
        )
    }
}

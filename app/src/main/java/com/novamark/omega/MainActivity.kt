package com.novamark.omega

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.sin
import kotlin.system.measureTimeMillis

private data class BenchmarkEntry(
    val label: String,
    val score: Int,
    val durationMs: Long
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    NovaMarkOmegaApp()
                }
            }
        }
    }
}

@Composable
fun NovaMarkOmegaApp() {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Consommation", "Stress RAM", "Benchmark")

    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = selectedTab) {
            tabs.forEachIndexed { index, title ->
                Tab(
                    selected = selectedTab == index,
                    onClick = { selectedTab = index },
                    text = { Text(title) }
                )
            }
        }

        when (selectedTab) {
            0 -> ConsumptionManagerTab()
            1 -> StressAndCurvesTab()
            else -> BenchmarkLeaderboardTab()
        }
    }
}

@Composable
private fun ConsumptionManagerTab() {
    val context = LocalContext.current
    val initialSnap = remember { ResourceMonitor.readSnapshot(context) }

    var snap by remember { mutableStateOf(initialSnap) }
    var processes by remember {
        mutableStateOf(ResourceMonitor.buildProcessConsumptionList(context, initialSnap))
    }
    var showCharts by remember { mutableStateOf(true) }
    var overlayActive by remember { mutableStateOf(false) }
    var samples by remember { mutableStateOf<List<TelemetrySample>>(emptyList()) }

    LaunchedEffect(Unit) {
        var sec = 0
        while (true) {
            val current = ResourceMonitor.readSnapshot(context)
            snap = current
            processes = ResourceMonitor.buildProcessConsumptionList(context, current)
            samples = (samples + TelemetrySample(
                elapsedSec = sec++,
                cpuUsagePercent = current.cpuPercent,
                cpuFreqMhz = current.cpuFreqMhz,
                tempCelsius = current.cpuTempC,
                ramAllocatedMb = current.usedRamMb,
                ramAvailMb = current.availRamMb
            )).takeLast(40)
            delay(1500L)
        }
    }

    val cpuTempLabel = if (snap.cpuTempC > 0f) "${"%.1f".format(snap.cpuTempC)} °C" else "N/D"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Mesures système réelles",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "RAM globale : ${snap.usedRamMb} / ${snap.totalRamMb} Mo (${snap.ramPercent.toInt()} %)",
                    fontWeight = FontWeight.SemiBold
                )
                LinearProgressIndicator(
                    progress = { (snap.ramPercent / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "CPU : ${"%.1f".format(snap.cpuPercent)} % (${snap.cpuFreqMhz.toInt()} MHz) • Processeur température : $cpuTempLabel • Batterie : ${snap.batteryPercent} % (${if (snap.isCharging) "En charge" else "Sur batterie"})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Réseau : ${snap.networkType} (${if (snap.networkConnected) "Connecté" else "Hors ligne"}) • ↓ ${"%.1f".format(snap.rxTotalMb)} Mo / ↑ ${"%.1f".format(snap.txTotalMb)} Mo",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Button(
            onClick = {
                if (!Settings.canDrawOverlays(context)) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    )
                    context.startActivity(intent)
                } else {
                    val svcIntent = Intent(context, OverlayTelemetryService::class.java)
                    if (!overlayActive) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            context.startForegroundService(svcIntent)
                        } else {
                            context.startService(svcIntent)
                        }
                        overlayActive = true
                    } else {
                        context.stopService(svcIntent)
                        overlayActive = false
                    }
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (overlayActive) "Masquer la bulle flottante" else "Afficher par-dessus (jeux / applis)")
        }

        OutlinedButton(
            onClick = { showCharts = !showCharts },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (showCharts) "Masquer les courbes" else "Afficher les courbes")
        }

        if (showCharts) {
            PerformanceChartsSection(samples = samples)
        }

        Text(
            text = "Répartition mesurée",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )

        processes.forEach { proc ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = if (proc.pid > 0) "${proc.name} (PID ${proc.pid})" else proc.name,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "RAM : ${proc.ramMb} Mo • CPU mesuré : ${"%.1f".format(proc.cpuPercent)} %",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Trafic réseau : ${"%.1f".format(proc.netMb)} Mo",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
private fun StressAndCurvesTab() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val totalRamMb = remember { HardwareTelemetryReader.getTotalRamMb(context) }
    val maxRamMb = remember { ((totalRamMb * 0.9).toLong()).coerceAtLeast(128L) }

    var isRunning by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var currentAllocatedMb by remember { mutableLongStateOf(0L) }
    var currentAvailMb by remember { mutableLongStateOf(0L) }
    var samples by remember { mutableStateOf<List<TelemetrySample>>(emptyList()) }

    val snap = ResourceMonitor.readSnapshot(context)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "NovaMark Omega — Stress RAM",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "RAM globale : ${snap.usedRamMb} / ${snap.totalRamMb} Mo (${snap.ramPercent.toInt()} %) • Cible 90 % : ${maxRamMb} Mo",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                enabled = !isRunning,
                onClick = {
                    samples = emptyList()
                    currentAllocatedMb = 0L
                    isRunning = true

                    job = scope.launch {
                        runProtectedStressWithTelemetry(
                            context = context,
                            blockSizeMb = 32,
                            ramRatio = 0.9,
                            onSample = { sample, _, _ ->
                                currentAllocatedMb = sample.ramAllocatedMb
                                currentAvailMb = sample.ramAvailMb
                                samples = samples + sample
                            },
                            onFinished = {
                                isRunning = false
                                samples = emptyList()
                                currentAllocatedMb = 0L
                            }
                        )
                    }
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("DÉMARRER")
            }

            Button(
                enabled = isRunning,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error
                ),
                onClick = {
                    job?.cancel()
                    isRunning = false
                    samples = emptyList()
                    currentAllocatedMb = 0L
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("STOP TEST")
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("RAM allouée par le test : $currentAllocatedMb / $maxRamMb Mo", fontWeight = FontWeight.SemiBold)
                Text("RAM disponible système : $currentAvailMb Mo")
            }
        }

        if (isRunning) {
            PerformanceChartsSection(samples = samples)
        }
    }
}

@Composable
private fun BenchmarkLeaderboardTab() {
    val scope = rememberCoroutineScope()
    var isBenchRunning by remember { mutableStateOf(false) }
    var progressText by remember { mutableStateOf("Prêt pour le benchmark") }
    var liveSamples by remember { mutableStateOf<List<TelemetrySample>>(emptyList()) }
    var leaderboard by remember {
        mutableStateOf(
            listOf(
                BenchmarkEntry("Référence Flagship", 9420, 1420L),
                BenchmarkEntry("Référence Milieu de gamme", 6180, 2380L)
            )
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Benchmark & Classement",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )
        Text(text = progressText, style = MaterialTheme.typography.bodyMedium)

        Button(
            enabled = !isBenchRunning,
            onClick = {
                isBenchRunning = true
                liveSamples = emptyList()
                progressText = "Exécution du benchmark CPU / Mémoire..."

                scope.launch {
                    var checksum = 0.0
                    val elapsed = measureTimeMillis {
                        for (step in 1..6) {
                            for (i in 1..400_000) {
                                checksum += sin(i.toDouble()) * sin(i * 0.25)
                            }
                            liveSamples = liveSamples + TelemetrySample(
                                elapsedSec = step,
                                cpuUsagePercent = HardwareTelemetryReader.readEffectiveCpuPercent(),
                                cpuFreqMhz = HardwareTelemetryReader.readCpuFreqMhz(),
                                tempCelsius = HardwareTelemetryReader.readCpuTempCelsius(),
                                ramAllocatedMb = (step * 48L),
                                ramAvailMb = 1024L
                            )
                            delay(250L)
                        }
                    }
                    val computedScore = (
                        (4_500_000L / elapsed.coerceAtLeast(1L)).toInt() +
                            (checksum.toInt() and 0xFF)
                        ).coerceAtLeast(500)
                    leaderboard = (leaderboard + BenchmarkEntry("Run #${leaderboard.size + 1}", computedScore, elapsed))
                        .sortedByDescending { it.score }
                    progressText = "Terminé en ${elapsed} ms • Score : $computedScore"
                    isBenchRunning = false
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("LANCER LE BENCHMARK")
        }

        if (isBenchRunning) {
            PerformanceChartsSection(samples = liveSamples)
        }

        Text(
            text = "Leaderboard local",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )

        leaderboard.forEachIndexed { index, entry ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("#${index + 1} • ${entry.label}", fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "Durée : ${entry.durationMs} ms",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "${entry.score} pts",
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

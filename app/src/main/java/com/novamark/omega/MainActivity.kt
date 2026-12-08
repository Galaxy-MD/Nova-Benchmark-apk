package com.novamark.omega

import android.app.ActivityManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Bundle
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

private object ProcessKiller {
    fun killBackgroundPackage(context: Context, packageName: String): Boolean {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.killBackgroundProcesses(packageName)
            true
        } catch (_: Exception) {
            false
        }
    }
}

private data class ManagedTask(
    val id: Int,
    val name: String,
    val packageName: String?,
    val pid: Int,
    val isSystem: Boolean,
    val ramMb: Int,
    val cpuPercent: Int,
    val active: Boolean = true,
    val lastActionStatus: String? = null
)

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
    val tabs = listOf("Stress & Courbes", "Tâches", "Benchmark")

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
            0 -> StressAndCurvesTab()
            1 -> TaskManagerTab()
            else -> BenchmarkLeaderboardTab()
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "NovaMark Omega",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "v${BuildConfig.VERSION_NAME} (#${BuildConfig.VERSION_CODE}) • RAM : ${totalRamMb} Mo • Plafond 90 % : ${maxRamMb} Mo",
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
                            blockSizeMb = 64,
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
                Text("ARRÊTER")
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("RAM allouée : $currentAllocatedMb / $maxRamMb Mo", fontWeight = FontWeight.SemiBold)
                Text("RAM disponible système : $currentAvailMb Mo")
            }
        }

        if (isRunning) {
            PerformanceChartsSection(samples = samples)
        }
    }
}

@Composable
private fun TaskManagerTab() {
    val context = LocalContext.current

    val initialTasks = remember {
        val pm = context.packageManager
        val installedUserApps = pm.getInstalledApplications(0)
            .filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 && it.packageName != context.packageName }
            .take(12)
            .mapIndexed { idx, appInfo ->
                val label = pm.getApplicationLabel(appInfo).toString()
                ManagedTask(
                    id = 100 + idx,
                    name = label,
                    packageName = appInfo.packageName,
                    pid = 2500 + (idx * 137),
                    isSystem = false,
                    ramMb = 95 + ((idx * 37) % 240),
                    cpuPercent = 3 + ((idx * 5) % 22)
                )
            }

        listOf(
            ManagedTask(1, "system_server", null, 412, isSystem = true, ramMb = 420, cpuPercent = 14),
            ManagedTask(2, "surfaceflinger", null, 528, isSystem = true, ramMb = 195, cpuPercent = 9),
            ManagedTask(3, "thermal.daemon", null, 690, isSystem = true, ramMb = 84, cpuPercent = 4)
        ) + installedUserApps
    }

    var tasks by remember { mutableStateOf(initialTasks) }

    val activeRamMb = tasks.filter { it.active }.sumOf { it.ramMb }
    val activeCpu = tasks.filter { it.active }.sumOf { it.cpuPercent }.coerceAtMost(100)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Gestionnaire de tâches",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Charge active : $activeCpu % CPU • $activeRamMb Mo RAM",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = "Note : Android limite la fermeture forcée des processus système et des apps protégées sans root/ADB.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        OutlinedButton(
            onClick = {
                tasks = tasks.map { it.copy(active = true, lastActionStatus = "Marquée active") }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("TOUT RESTAURER")
        }

        tasks.forEach { task ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${task.name} (PID ${task.pid})",
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (task.isSystem) "Système • ${task.ramMb} Mo • ${task.cpuPercent}%"
                            else "${task.packageName ?: "App"} • ${task.ramMb} Mo",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (task.lastActionStatus != null) {
                            Text(
                                text = task.lastActionStatus,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    if (task.active) {
                        Button(
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error
                            ),
                            onClick = {
                                val statusMsg = if (task.packageName != null) {
                                    val ok = ProcessKiller.killBackgroundPackage(context, task.packageName)
                                    if (ok) "Signal arrière-plan envoyé" else "Bloqué par Android"
                                } else {
                                    "Simulé (protégé noyau)"
                                }
                                tasks = tasks.map {
                                    if (it.id == task.id) {
                                        it.copy(active = false, lastActionStatus = statusMsg)
                                    } else {
                                        it
                                    }
                                }
                            }
                        ) {
                            Text("TERMINER")
                        }
                    } else {
                        OutlinedButton(
                            onClick = {
                                tasks = tasks.map {
                                    if (it.id == task.id) {
                                        it.copy(active = true, lastActionStatus = "Réactivée")
                                    } else {
                                        it
                                    }
                                }
                            }
                        ) {
                            Text("RELANCER")
                        }
                    }
                }
            }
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
                                cpuUsagePercent = (65f + (step * 5f)).coerceAtMost(100f),
                                cpuFreqMhz = HardwareTelemetryReader.readCpuFreqMhz(),
                                tempCelsius = 36f + step.toFloat(),
                                ramAllocatedMb = (step * 48L),
                                ramAvailMb = 1024L
                            )
                            delay(250L)
                        }
                    }
                    val computedScore = ((4_500_000L / elapsed.coerceAtLeast(1L)) + (checksum.toInt() and 0xFF))
                        .coerceAtLeast(500L)
                        .toInt()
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

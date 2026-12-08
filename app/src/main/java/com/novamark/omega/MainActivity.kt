package com.novamark.omega

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novamark.omega.benchmark.*
import com.novamark.omega.hardware.HardwareScanner
import com.novamark.omega.network.LeaderboardClient
import com.novamark.omega.network.LeaderboardEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.sin

private enum class AppTab(val title: String) {
    HARDWARE("Matériel"),
    BENCHMARKS("Benchmarks"),
    LEADERBOARD("Classement")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NovaMarkOmegaApp()
        }
    }
}

@Composable
fun NovaMarkOmegaApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cpuEngine = remember { CpuBenchmarkEngine(context) }
    val gpuEngine = remember { GraphicsBenchmarkEngine(context) }

    var selectedTab by remember { mutableStateOf(AppTab.HARDWARE) }

    var specs by remember { mutableStateOf(HardwareScanner.scanAll(context, withCpuProbe = false)) }
    var isScanning by remember { mutableStateOf(false) }

    var selectedScenario by remember { mutableStateOf(CpuScenario.VORTEX) }
    var cpuLive by remember { mutableStateOf(CpuBenchmarkLiveState()) }
    var lastCpuResult by remember { mutableStateOf<CpuBenchmarkResult?>(null) }
    var cpuJob by remember { mutableStateOf<Job?>(null) }

    var gpuLive by remember { mutableStateOf(GraphicsLiveState()) }
    var lastGpuResult by remember { mutableStateOf<GraphicsBenchmarkResult?>(null) }
    var gpuJob by remember { mutableStateOf<Job?>(null) }

    var playerPseudo by remember { mutableStateOf("Galaxy-MD") }
    var leaderboard by remember { mutableStateOf(LeaderboardClient.loadLocalCache(context)) }
    var boardStatus by remember { mutableStateOf("Prêt") }
    var isSyncingBoard by remember { mutableStateOf(false) }

    val anyRunning = cpuLive.isRunning || gpuLive.isRunning || isScanning

    fun runHardwareScan() {
        if (anyRunning) return
        isScanning = true
        scope.launch {
            val scanned = withContext(Dispatchers.Default) {
                HardwareScanner.scanAll(context, withCpuProbe = true)
            }
            specs = scanned
            isScanning = false
        }
    }

    fun startCpuTest() {
        if (anyRunning) return
        lastCpuResult = null
        cpuJob = scope.launch {
            val res = cpuEngine.runBenchmark(selectedScenario) { updated ->
                cpuLive = updated
            }
            lastCpuResult = res
            specs = HardwareScanner.scanAll(context, withCpuProbe = false)
        }
    }

    fun startGpuTest() {
        if (anyRunning) return
        lastGpuResult = null
        gpuJob = scope.launch {
            val res = gpuEngine.runGraphicsTest { updated ->
                gpuLive = updated
            }
            lastGpuResult = res
            specs = HardwareScanner.scanAll(context, withCpuProbe = false)
        }
    }

    fun stopAllTests() {
        cpuEngine.stop()
        gpuEngine.stop()
        cpuJob?.cancel()
        gpuJob?.cancel()
    }

    fun refreshLeaderboard() {
        if (isSyncingBoard) return
        isSyncingBoard = true
        boardStatus = "Synchronisation..."
        scope.launch {
            LeaderboardClient.fetchTopScores(context)
                .onSuccess { rows ->
                    leaderboard = rows
                    boardStatus = "${rows.size} entrée(s)"
                }
                .onFailure { err ->
                    boardStatus = "Mode local (${err.message ?: "hors ligne"})"
                }
            isSyncingBoard = false
        }
    }

    fun publishBestScore() {
        val bestScenario = lastCpuResult?.scenarioName ?: "GPU-FPS"
        val bestScore = maxOf(lastCpuResult?.score ?: 0, lastGpuResult?.score ?: 0)
        if (bestScore <= 0 || isSyncingBoard || anyRunning) return

        isSyncingBoard = true
        boardStatus = "Envoi du score..."
        val cleanPseudo = playerPseudo.trim().ifEmpty { Build.MODEL }
        val entry = LeaderboardEntry(
            player = cleanPseudo,
            device = specs.deviceName,
            cpu = specs.cpuName,
            scenario = bestScenario,
            score = bestScore
        )
        scope.launch {
            LeaderboardClient.submitScore(context, entry)
                .onSuccess { msg ->
                    boardStatus = msg
                    LeaderboardClient.fetchTopScores(context).onSuccess { rows ->
                        leaderboard = rows
                    }
                }
                .onFailure { err ->
                    boardStatus = "Sauvegardé localement (${err.message ?: "réseau"})"
                    leaderboard = LeaderboardClient.loadLocalCache(context)
                }
            isSyncingBoard = false
        }
    }

    LaunchedEffect(Unit) {
        refreshLeaderboard()
    }

    val bgDark = Color(0xFF060911)
    val cardDark = Color(0xFF0F1624)
    val borderDark = Color(0xFF1E293B)
    val blueAccent = Color(0xFF60A5FA)
    val cyanAccent = Color(0xFF22D3EE)
    val orangeWarn = Color(0xFFFB923C)
    val redHot = Color(0xFFEF4444)

    val activeTemp = gpuLive.tempC ?: cpuLive.tempC ?: specs.batteryTempC

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bgDark)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "NOVAMARK OMEGA",
                color = blueAccent,
                fontSize = 20.sp,
                fontWeight = FontWeight.Black
            )
            Text(
                text = activeTemp?.let { String.format("%.1f °C", it) } ?: "N/A",
                color = when {
                    activeTemp == null -> Color(0xFF9CA3AF)
                    activeTemp >= 70f -> redHot
                    activeTemp >= 60f -> orangeWarn
                    else -> cyanAccent
                },
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .background(cardDark, RoundedCornerShape(8.dp))
                    .border(1.dp, borderDark, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AppTab.entries.forEach { tab ->
                val isSelected = tab == selectedTab
                Button(
                    onClick = { selectedTab = tab },
                    enabled = !anyRunning,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isSelected) Color(0xFF2563EB) else Color(0xFF131C2E)
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = tab.title,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }
        }

        when (selectedTab) {
            AppTab.HARDWARE -> {
                SectionCard("Système & SoC", cardDark, borderDark) {
                    InfoLine("Modèle & OS", "${specs.deviceName} • ${specs.osVersion}")
                    InfoLine("Processeur / SoC", specs.cpuName)
                    InfoLine(
                        "Cœurs & Fréquence",
                        "${specs.cores} cœurs • Act. ${if (specs.cpuCurMhz > 0) "${specs.cpuCurMhz} MHz" else "N/A"} / Max ${if (specs.cpuMaxMhz > 0) "${specs.cpuMaxMhz} MHz" else "N/A"}"
                    )
                    InfoLine("Mémoire RAM", "${specs.usedRamMb} / ${specs.totalRamMb} Mo (${specs.ramUsedPct}%)")
                    InfoLine("Stockage", "${specs.totalStorageGb} Go total • ${specs.freeStorageGb} Go libres")
                    if (specs.cpuMops > 0.0) {
                        InfoLine("Sonde CPU", "${specs.cpuMops} Mops/s")
                    }
                }

                Button(
                    onClick = { runHardwareScan() },
                    enabled = !anyRunning,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0891B2)),
                    modifier = Modifier.fillMaxWidth().height(50.dp)
                ) {
                    Text(
                        text = if (isScanning) "ANALYSE EN COURS..." else "SCANNER LE MATÉRIEL",
                        fontWeight = FontWeight.Black,
                        color = Color.White
                    )
                }
            }

            AppTab.BENCHMARKS -> {
                SectionCard("Stress CPU Multi-Cœur", cardDark, borderDark) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CpuScenario.entries.forEach { scenario ->
                            val selected = scenario == selectedScenario
                            Button(
                                onClick = { if (!anyRunning) selectedScenario = scenario },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (selected) Color(0xFF2563EB) else Color(0xFF172033)
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
                            ) {
                                Text(scenario.name, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            }
                        }
                    }

                    if (!cpuLive.isRunning && !gpuLive.isRunning) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = { startCpuTest() },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Text("LANCER CPU", fontWeight = FontWeight.Black, color = Color.White)
                            }
                            Button(
                                onClick = { startGpuTest() },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7C3AED)),
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Text("LANCER GPU / FPS", fontWeight = FontWeight.Black, color = Color.White)
                            }
                        }
                    } else {
                        Button(
                            onClick = { stopAllTests() },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = redHot),
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        ) {
                            Text("ARRÊTER LE TEST", fontWeight = FontWeight.Black, color = Color.White)
                        }
                    }

                    if (cpuLive.isRunning || cpuLive.progressPct > 0) {
                        Text(cpuLive.statusText, color = blueAccent, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        LinearProgressIndicator(
                            progress = { (cpuLive.progressPct / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(7.dp),
                            color = blueAccent,
                            trackColor = borderDark
                        )
                        InfoLine("CPU Live", "${cpuLive.progressPct}% • ${cpuLive.elapsedSec}s • ${cpuLive.mopsPerSec} Mops/s")
                    }

                    lastCpuResult?.let { res ->
                        InfoLine("Score CPU (${res.scenarioName})", "${res.score} pts • Moy. ${res.avgMopsPerSec} Mops/s")
                    }
                }

                SectionCard("Test Graphique & FPS", cardDark, borderDark) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(130.dp)
                            .background(Color(0xFF070B14), RoundedCornerShape(10.dp))
                            .border(1.dp, borderDark, RoundedCornerShape(10.dp))
                    ) {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val radius = minOf(size.width, size.height) * 0.34f
                        val p = gpuLive.phase
                        for (i in 0 until 24) {
                            val angle = p + (i * 0.26f)
                            val x = cx + cos(angle) * radius
                            val y = cy + sin(angle * 1.4f) * (radius * 0.75f)
                            drawCircle(
                                color = if (i % 2 == 0) cyanAccent else Color(0xFFA78BFA),
                                radius = 7f,
                                center = Offset(x, y)
                            )
                        }
                    }

                    if (gpuLive.isRunning || gpuLive.progressPct > 0) {
                        Text(gpuLive.statusText, color = cyanAccent, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        InfoLine("FPS actuel / Moy / 1% Low", "${gpuLive.currentFps} / ${gpuLive.avgFps} / ${gpuLive.onePercentLowFps} FPS")
                    }

                    lastGpuResult?.let { gRes ->
                        InfoLine("Score GPU", "${gRes.score} pts • Moy ${gRes.avgFps} FPS • 1% Low ${gRes.onePercentLowFps} FPS")
                    }
                }
            }

            AppTab.LEADERBOARD -> {
                SectionCard("Classement Cloudflare", cardDark, borderDark) {
                    OutlinedTextField(
                        value = playerPseudo,
                        onValueChange = { playerPseudo = it },
                        singleLine = true,
                        label = { Text("Pseudo", color = Color(0xFF9CA3AF), fontSize = 12.sp) },
                        modifier = Modifier.fillMaxWidth()
                    )

                    val bestAvailable = maxOf(lastCpuResult?.score ?: 0, lastGpuResult?.score ?: 0)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { publishBestScore() },
                            enabled = bestAvailable > 0 && !isSyncingBoard && !anyRunning,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = if (bestAvailable > 0) "PUBLIER ($bestAvailable)" else "AUCUN SCORE",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Black,
                                color = Color.Black
                            )
                        }
                        Button(
                            onClick = { refreshLeaderboard() },
                            enabled = !isSyncingBoard,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E293B)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("ACTUALISER", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }

                    Text(boardStatus, color = Color(0xFF9CA3AF), fontSize = 11.sp, fontFamily = FontFamily.Monospace)

                    leaderboard.take(15).forEachIndexed { index, item ->
                        InfoLine(
                            "#${index + 1} • ${item.player} (${item.scenario})",
                            "${item.score} pts • ${item.device}"
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    cardColor: Color,
    borderColor: Color,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(cardColor, RoundedCornerShape(12.dp))
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(text = title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        content()
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = label, color = Color(0xFF9CA3AF), fontSize = 11.sp)
        Text(text = value, color = Color(0xFFE2E8F0), fontSize = 13.sp, fontFamily = FontFamily.Monospace)
    }
}

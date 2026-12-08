package com.novamark.omega

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.*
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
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
private fun NovaMarkLogo(isActive: Boolean) {
    val infiniteTransition = rememberInfiniteTransition(label = "logoAnim")
    val angle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isActive) 1800 else 9000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "logoAngle"
    )
    val pulse by infiniteTransition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "logoPulse"
    )

    Canvas(modifier = Modifier.size(44.dp)) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val r = (size.minDimension / 2f) * pulse
        rotate(degrees = angle, pivot = c) {
            drawCircle(
                color = Color(0xFF38BDF8),
                radius = r * 0.88f,
                center = c,
                style = Stroke(width = 3.5f, cap = StrokeCap.Round)
            )
            val tri = Path().apply {
                moveTo(c.x, c.y - r * 0.55f)
                lineTo(c.x + r * 0.48f, c.y + r * 0.35f)
                lineTo(c.x - r * 0.48f, c.y + r * 0.35f)
                close()
            }
            drawPath(path = tri, color = Color(0xFFA855F7))
        }
        drawCircle(color = Color(0xFFF8FAFC), radius = 4.5f, center = c)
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

    var gpuLive by remember { mutableStateOf(GraphicsLiveState()) }
    var lastGpuResult by remember { mutableStateOf<GraphicsBenchmarkResult?>(null) }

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
        scope.launch {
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
        scope.launch {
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

    val bgDark = Color(0xFF090D16)
    val cardDark = Color(0xFF121A2B)
    val borderDark = Color(0xFF28354E)
    val textPrimary = Color(0xFFF8FAFC)
    val textSecondary = Color(0xFFCBD5E1)
    val blueAccent = Color(0xFF38BDF8)
    val cyanAccent = Color(0xFF22D3EE)
    val orangeWarn = Color(0xFFFB923C)
    val redHot = Color(0xFFEF4444)

    val activeTemp = gpuLive.tempC ?: cpuLive.tempC ?: specs.tempC
    val animatedCpuPct by animateFloatAsState(
        targetValue = (cpuLive.progressPct / 100f).coerceIn(0f, 1f),
        animationSpec = tween(180),
        label = "cpuPctAnim"
    )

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
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NovaMarkLogo(isActive = cpuLive.isRunning || gpuLive.isRunning)
                Column {
                    Text(
                        text = "NOVAMARK OMEGA",
                        color = textPrimary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Black
                    )
                    Text(
                        text = "ALAT / BENCHMARK NATIVE",
                        color = cyanAccent,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            Text(
                text = activeTemp?.let { String.format("%.1f °C", it) } ?: "N/A",
                color = when {
                    activeTemp == null -> textSecondary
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
                    .padding(horizontal = 10.dp, vertical = 6.dp)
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
                        containerColor = if (isSelected) Color(0xFF0284C7) else Color(0xFF1A253A)
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = tab.title,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = textPrimary
                    )
                }
            }
        }

        when (selectedTab) {
            AppTab.HARDWARE -> {
                SectionCard("Système, Processeur & Capteurs", cardDark, borderDark, textPrimary) {
                    InfoLine("Modèle & OS", "${specs.deviceName} • ${specs.osVersion}", textSecondary, textPrimary)
                    InfoLine("Processeur / SoC", specs.cpuName, textSecondary, textPrimary)
                    InfoLine("Année estimée SoC", specs.socYearEstimate, textSecondary, cyanAccent)
                    InfoLine(
                        "Cœurs, Charge & Fréq. Max",
                        "${specs.cores} cœurs • Charge ${specs.cpuLoadPct}% • Max ${if (specs.cpuMaxMhz > 0) "${specs.cpuMaxMhz} MHz" else "N/A"}",
                        textSecondary,
                        textPrimary
                    )
                    InfoLine(
                        "Température relevée",
                        "${specs.tempC?.let { String.format("%.1f °C", it) } ?: "N/A"} (${specs.tempSource})",
                        textSecondary,
                        orangeWarn
                    )
                    InfoLine("Mémoire RAM", "${specs.usedRamMb} / ${specs.totalRamMb} Mo (${specs.ramUsedPct}%)", textSecondary, textPrimary)
                    InfoLine("Stockage", "${specs.totalStorageGb} Go total • ${specs.freeStorageGb} Go libres", textSecondary, textPrimary)
                    if (specs.cpuMops > 0.0) {
                        InfoLine("Débit sonde CPU", "${specs.cpuMops} Mops/s", textSecondary, blueAccent)
                    }
                }

                Button(
                    onClick = { runHardwareScan() },
                    enabled = !anyRunning,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                    modifier = Modifier.fillMaxWidth().height(50.dp)
                ) {
                    Text(
                        text = if (isScanning) "SCAN MATÉRIEL EN COURS..." else "LANCER LE SCAN COMPLET",
                        fontWeight = FontWeight.Black,
                        color = textPrimary
                    )
                }
            }

            AppTab.BENCHMARKS -> {
                SectionCard("Stress CPU Multi-Thread", cardDark, borderDark, textPrimary) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CpuScenario.entries.forEach { scenario ->
                            val selected = scenario == selectedScenario
                            Button(
                                onClick = { if (!anyRunning) selectedScenario = scenario },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (selected) Color(0xFF0284C7) else Color(0xFF1A253A)
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = scenario.name.take(7),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = textPrimary
                                )
                            }
                        }
                    }

                    if (!cpuLive.isRunning && !gpuLive.isRunning) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = { startCpuTest() },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Text("STRESS CPU", fontWeight = FontWeight.Black, color = textPrimary)
                            }
                            Button(
                                onClick = { startGpuTest() },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7E22CE)),
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Text("STRESS GPU", fontWeight = FontWeight.Black, color = textPrimary)
                            }
                        }
                    } else {
                        Button(
                            onClick = { stopAllTests() },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = redHot),
                            modifier = Modifier.fillMaxWidth().height(50.dp)
                        ) {
                            Text("ARRÊTER LE TEST", fontWeight = FontWeight.Black, color = textPrimary)
                        }
                    }

                    if (cpuLive.isRunning || cpuLive.progressPct > 0) {
                        Text(cpuLive.statusText, color = blueAccent, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        LinearProgressIndicator(
                            progress = { animatedCpuPct },
                            modifier = Modifier.fillMaxWidth().height(8.dp),
                            color = blueAccent,
                            trackColor = borderDark
                        )
                        InfoLine(
                            "Télémétrie CPU",
                            "${cpuLive.progressPct}% • ${cpuLive.elapsedSec}s • ${cpuLive.mopsPerSec} Mops/s • ${cpuLive.activeWorkers} threads",
                            textSecondary,
                            textPrimary
                        )
                    }

                    lastCpuResult?.let { res ->
                        InfoLine(
                            "Score CPU (${res.scenarioName})",
                            "${res.score} pts • Moy. ${res.avgMopsPerSec} Mops/s • Max ${res.maxTempC?.let { String.format("%.1f°C", it) } ?: "N/A"}",
                            textSecondary,
                            cyanAccent
                        )
                    }
                }

                SectionCard("Test Graphique & FPS", cardDark, borderDark, textPrimary) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(145.dp)
                            .background(Color(0xFF070B14), RoundedCornerShape(10.dp))
                            .border(1.dp, borderDark, RoundedCornerShape(10.dp))
                    ) {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val rx = size.width * 0.40f
                        val ry = size.height * 0.36f
                        val p = gpuLive.phase
                        for (i in 0 until 60) {
                            val angle = p + (i * 0.105f)
                            val x = cx + cos(angle) * rx
                            val y = cy + sin(angle * 2f) * ry
                            drawCircle(
                                color = if (i % 3 == 0) cyanAccent else if (i % 3 == 1) Color(0xFFC084FC) else Color(0xFF38BDF8),
                                radius = if (gpuLive.isRunning) 7.5f else 5.5f,
                                center = Offset(x, y)
                            )
                        }
                    }

                    if (gpuLive.isRunning || gpuLive.progressPct > 0) {
                        Text(gpuLive.statusText, color = cyanAccent, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        InfoLine(
                            "FPS Actuel / Moy / 1% Low",
                            "${gpuLive.currentFps} / ${gpuLive.avgFps} / ${gpuLive.onePercentLowFps} FPS",
                            textSecondary,
                            textPrimary
                        )
                    }

                    lastGpuResult?.let { gRes ->
                        InfoLine(
                            "Score GPU",
                            "${gRes.score} pts • Moy ${gRes.avgFps} FPS • 1% Low ${gRes.onePercentLowFps} FPS",
                            textSecondary,
                            Color(0xFFC084FC)
                        )
                    }
                }
            }

            AppTab.LEADERBOARD -> {
                SectionCard("Classement Cloudflare", cardDark, borderDark, textPrimary) {
                    OutlinedTextField(
                        value = playerPseudo,
                        onValueChange = { playerPseudo = it },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = textPrimary,
                            unfocusedTextColor = textPrimary,
                            focusedBorderColor = blueAccent,
                            unfocusedBorderColor = borderDark
                        ),
                        label = { Text("Pseudo", color = textSecondary, fontSize = 12.sp) },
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
                                color = Color(0xFF090D16)
                            )
                        }
                        Button(
                            onClick = { refreshLeaderboard() },
                            enabled = !isSyncingBoard,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E293B)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("ACTUALISER", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = textPrimary)
                        }
                    }

                    Text(boardStatus, color = textSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)

                    leaderboard.take(15).forEachIndexed { index, item ->
                        InfoLine(
                            "#${index + 1} • ${item.player} (${item.scenario})",
                            "${item.score} pts • ${item.device}",
                            textSecondary,
                            textPrimary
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
    titleColor: Color,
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
        Text(text = title, color = titleColor, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        content()
    }
}

@Composable
private fun InfoLine(label: String, value: String, labelColor: Color, valueColor: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = label, color = labelColor, fontSize = 11.sp)
        Text(text = value, color = valueColor, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
    }
}

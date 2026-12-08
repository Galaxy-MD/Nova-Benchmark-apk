package com.novamark.omega

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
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
import com.novamark.omega.update.UpdateManager
import com.novamark.omega.update.UpdateUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.sin

private enum class AppTab(val title: String, val badge: String) {
    HARDWARE("Matériel", "SYS"),
    BENCHMARKS("Benchmarks", "STRESS"),
    LEADERBOARD("Classement", "CLOUD")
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
    val infiniteTransition = rememberInfiniteTransition(label = "novaLogo")
    val angle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isActive) 1500 else 8000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "novaAngle"
    )
    val counterAngle by infiniteTransition.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isActive) 2400 else 11000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "novaCounterAngle"
    )
    val pulse by infiniteTransition.animateFloat(
        initialValue = 0.90f,
        targetValue = 1.10f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "novaPulse"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(Color(0xFF162238).copy(alpha = 0.75f))
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    listOf(Color(0xFF38BDF8).copy(alpha = 0.85f), Color(0xFFC084FC).copy(alpha = 0.75f))
                ),
                shape = CircleShape
            )
    ) {
        Canvas(modifier = Modifier.size(38.dp)) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val r = (size.minDimension / 2f) * pulse

            rotate(degrees = angle, pivot = c) {
                drawCircle(
                    color = Color(0xFF38BDF8),
                    radius = r * 0.90f,
                    center = c,
                    style = Stroke(width = 3f, cap = StrokeCap.Round)
                )
            }

            rotate(degrees = counterAngle, pivot = c) {
                val tri = Path().apply {
                    moveTo(c.x, c.y - r * 0.56f)
                    lineTo(c.x + r * 0.48f, c.y + r * 0.36f)
                    lineTo(c.x - r * 0.48f, c.y + r * 0.36f)
                    close()
                }
                drawPath(path = tri, color = Color(0xFFA855F7).copy(alpha = 0.9f))
            }

            drawCircle(color = Color(0xFFF8FAFC), radius = 4f, center = c)
        }
    }
}

@Composable
private fun LiquidGlassMenu(
    selectedTab: AppTab,
    enabled: Boolean,
    onSelect: (AppTab) -> Unit
) {
    val glassMenuBg = Color(0xFF101829).copy(alpha = 0.78f)
    val glassBorder = Brush.linearGradient(
        listOf(
            Color.White.copy(alpha = 0.24f),
            Color(0xFF38BDF8).copy(alpha = 0.25f),
            Color(0xFFC084FC).copy(alpha = 0.22f)
        )
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(glassMenuBg)
            .border(1.dp, glassBorder, RoundedCornerShape(22.dp))
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        AppTab.entries.forEach { tab ->
            val isSelected = tab == selectedTab
            val pillBg by animateColorAsState(
                targetValue = if (isSelected) Color(0xFF0284C7).copy(alpha = 0.88f) else Color.Transparent,
                animationSpec = tween(220),
                label = "pillBg"
            )
            val pillBorder by animateColorAsState(
                targetValue = if (isSelected) Color(0xFF7DD3FC).copy(alpha = 0.65f) else Color.Transparent,
                animationSpec = tween(220),
                label = "pillBorder"
            )

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(17.dp))
                    .background(pillBg)
                    .border(1.dp, pillBorder, RoundedCornerShape(17.dp))
                    .clickable(enabled = enabled) { onSelect(tab) }
                    .padding(vertical = 8.dp, horizontal = 6.dp)
            ) {
                Text(
                    text = tab.badge,
                    color = if (isSelected) Color(0xFFE0F2FE) else Color(0xFF94A3B8),
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = tab.title,
                    color = Color(0xFFF8FAFC),
                    fontSize = 12.sp,
                    fontWeight = if (isSelected) FontWeight.Black else FontWeight.SemiBold
                )
            }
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

    var gpuLive by remember { mutableStateOf(GraphicsLiveState()) }
    var lastGpuResult by remember { mutableStateOf<GraphicsBenchmarkResult?>(null) }

    var playerPseudo by remember { mutableStateOf("Galaxy-MD") }
    var leaderboard by remember { mutableStateOf(LeaderboardClient.loadLocalCache(context)) }
    var boardStatus by remember { mutableStateOf("Prêt") }
    var isSyncingBoard by remember { mutableStateOf(false) }

    var updateState by remember { mutableStateOf(UpdateUiState()) }

    val anyRunning = cpuLive.isRunning || gpuLive.isRunning || isScanning

    fun checkUpdateNonBlocking() {
        if (updateState.isChecking || updateState.isDownloading) return
        updateState = updateState.copy(isChecking = true, statusMessage = "Vérification des versions...")
        scope.launch {
            UpdateManager.checkForUpdate()
                .onSuccess { info ->
                    val hasNewer = info.versionCode > updateState.currentVersionCode
                    updateState = updateState.copy(
                        isChecking = false,
                        updateAvailable = hasNewer,
                        remoteInfo = info,
                        statusMessage = if (hasNewer) {
                            "MAJ dispo : v${info.latestVersion} (#${info.versionCode})"
                        } else {
                            "À jour : v${updateState.currentVersionName} (#${updateState.currentVersionCode})"
                        }
                    )
                }
                .onFailure {
                    updateState = updateState.copy(
                        isChecking = false,
                        statusMessage = "v${updateState.currentVersionName} (vérif. hors ligne)"
                    )
                }
        }
    }

    fun startUpdateNonBlocking() {
        val info = updateState.remoteInfo ?: return
        if (updateState.isDownloading) return
        updateState = updateState.copy(
            isDownloading = true,
            downloadPct = 0,
            statusMessage = "Téléchargement v${info.latestVersion}..."
        )
        scope.launch {
            UpdateManager.downloadAndInstallApk(
                context = context,
                apkUrl = info.apkUrl,
                onProgress = { pct ->
                    updateState = updateState.copy(downloadPct = pct)
                }
            ).onSuccess {
                updateState = updateState.copy(
                    isDownloading = false,
                    statusMessage = "Installateur lancé (v${info.latestVersion})"
                )
            }.onFailure { err ->
                updateState = updateState.copy(
                    isDownloading = false,
                    statusMessage = "Erreur MAJ : ${err.message ?: "réseau"}"
                )
            }
        }
    }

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
        checkUpdateNonBlocking()
    }

    val ambientBg = Brush.verticalGradient(
        colors = listOf(
            Color(0xFF0A1326),
            Color(0xFF070B14),
            Color(0xFF0D091A)
        )
    )
    val glassCard = Color(0xFF111B2E).copy(alpha = 0.72f)
    val glassBorder = Brush.linearGradient(
        listOf(
            Color.White.copy(alpha = 0.22f),
            Color(0xFF38BDF8).copy(alpha = 0.22f),
            Color(0xFFC084FC).copy(alpha = 0.18f)
        )
    )
    val textPrimary = Color(0xFFF8FAFC)
    val textSecondary = Color(0xFFCBD5E1)
    val blueAccent = Color(0xFF38BDF8)
    val cyanAccent = Color(0xFF22D3EE)
    val orangeWarn = Color(0xFFFB923C)
    val redHot = Color(0xFFEF4444)

    val activeTemp: Float? = gpuLive.tempC ?: cpuLive.tempC ?: specs.tempC
    val animatedCpuPct by animateFloatAsState(
        targetValue = (cpuLive.progressPct / 100f).coerceIn(0f, 1f),
        animationSpec = tween(200),
        label = "cpuPctAnim"
    )
    val animatedGpuPct by animateFloatAsState(
        targetValue = (gpuLive.progressPct / 100f).coerceIn(0f, 1f),
        animationSpec = tween(200),
        label = "gpuPctAnim"
    )
    val animatedDlPct by animateFloatAsState(
        targetValue = (updateState.downloadPct / 100f).coerceIn(0f, 1f),
        animationSpec = tween(200),
        label = "dlPctAnim"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ambientBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF10192C).copy(alpha = 0.76f))
                .border(1.dp, glassBorder, RoundedCornerShape(20.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NovaMarkLogo(isActive = cpuLive.isRunning || gpuLive.isRunning)
                Column {
                    Text(
                        text = "NOVAMARK OMEGA",
                        color = textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Black
                    )
                    Text(
                        text = "v${updateState.currentVersionName} (#${updateState.currentVersionCode})",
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
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF090F1D).copy(alpha = 0.82f))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }

        GlassCard("Versions & Mise à jour", glassCard, glassBorder, textPrimary) {
            Text(updateState.statusMessage, color = textSecondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            updateState.remoteInfo?.let { info ->
                if (info.releaseNotes.isNotBlank()) {
                    Text(info.releaseNotes, color = textPrimary, fontSize = 12.sp)
                }
            }
            if (updateState.isDownloading) {
                LinearProgressIndicator(
                    progress = { animatedDlPct },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(8.dp)),
                    color = cyanAccent,
                    trackColor = Color(0xFF1E293B).copy(alpha = 0.7f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { checkUpdateNonBlocking() },
                    enabled = !updateState.isChecking && !updateState.isDownloading,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E293B).copy(alpha = 0.85f)),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = if (updateState.isChecking) "VÉRIF..." else "VÉRIFIER MAJ",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = textPrimary
                    )
                }
                Button(
                    onClick = { startUpdateNonBlocking() },
                    enabled = updateState.updateAvailable && !updateState.isDownloading,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (updateState.updateAvailable) Color(0xFF10B981) else Color(0xFF1A263D).copy(alpha = 0.6f)
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = when {
                            updateState.isDownloading -> "${updateState.downloadPct}%"
                            updateState.updateAvailable -> "METTRE À JOUR"
                            else -> "À JOUR"
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        color = textPrimary
                    )
                }
            }
        }

        LiquidGlassMenu(
            selectedTab = selectedTab,
            enabled = !anyRunning,
            onSelect = { selectedTab = it }
        )

        AnimatedContent(
            targetState = selectedTab,
            transitionSpec = {
                (fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 12 }) togetherWith
                    (fadeOut(tween(160)) + slideOutVertically(tween(160)) { -it / 12 })
            },
            label = "tabTransition"
        ) { currentTab ->
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                when (currentTab) {
                    AppTab.HARDWARE -> {
                        GlassCard("Système, Processeur & Capteurs", glassCard, glassBorder, textPrimary) {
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
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7).copy(alpha = 0.9f)),
                            modifier = Modifier.fillMaxWidth().height(52.dp)
                        ) {
                            Text(
                                text = if (isScanning) "SCAN MATÉRIEL EN COURS..." else "LANCER LE SCAN COMPLET",
                                fontWeight = FontWeight.Black,
                                color = textPrimary
                            )
                        }
                    }

                    AppTab.BENCHMARKS -> {
                        GlassCard("Stress CPU + RAM Multi-Thread", glassCard, glassBorder, textPrimary) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                CpuScenario.entries.forEach { scenario ->
                                    val selected = scenario == selectedScenario
                                    Button(
                                        onClick = { if (!anyRunning) selectedScenario = scenario },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = if (selected) Color(0xFF0284C7).copy(alpha = 0.9f) else Color(0xFF1A263D).copy(alpha = 0.75f)
                                        ),
                                        shape = RoundedCornerShape(12.dp),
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
                                        shape = RoundedCornerShape(14.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7).copy(alpha = 0.9f)),
                                        modifier = Modifier.weight(1f).height(48.dp)
                                    ) {
                                        Text("STRESS CPU+RAM", fontWeight = FontWeight.Black, color = textPrimary)
                                    }
                                    Button(
                                        onClick = { startGpuTest() },
                                        shape = RoundedCornerShape(14.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7E22CE).copy(alpha = 0.9f)),
                                        modifier = Modifier.weight(1f).height(48.dp)
                                    ) {
                                        Text("STRESS GPU", fontWeight = FontWeight.Black, color = textPrimary)
                                    }
                                }
                            } else {
                                Button(
                                    onClick = { stopAllTests() },
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = redHot.copy(alpha = 0.92f)),
                                    modifier = Modifier.fillMaxWidth().height(50.dp)
                                ) {
                                    Text("ARRÊTER LE TEST", fontWeight = FontWeight.Black, color = textPrimary)
                                }
                            }

                            if (cpuLive.isRunning || cpuLive.progressPct > 0) {
                                Text(cpuLive.statusText, color = blueAccent, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                                LinearProgressIndicator(
                                    progress = { animatedCpuPct },
                                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(8.dp)),
                                    color = blueAccent,
                                    trackColor = Color(0xFF1E293B).copy(alpha = 0.7f)
                                )
                                InfoLine(
                                    "Télémétrie CPU + RAM",
                                    "${cpuLive.progressPct}% • ${cpuLive.elapsedSec}s • ${cpuLive.mopsPerSec} Mops/s • ${cpuLive.ramStressMb} Mo RAM • ${cpuLive.activeWorkers} threads",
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

                        GlassCard("Test Graphique & FPS", glassCard, glassBorder, textPrimary) {
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(155.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0xFF070C18).copy(alpha = 0.85f))
                                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
                            ) {
                                val cx = size.width / 2f
                                val cy = size.height / 2f
                                val rx = size.width * 0.40f
                                val ry = size.height * 0.36f
                                val p = gpuLive.phase

                                drawCircle(
                                    color = Color(0xFF38BDF8).copy(alpha = 0.18f),
                                    radius = minOf(rx, ry) * 0.85f,
                                    center = Offset(cx, cy),
                                    style = Stroke(width = 2f)
                                )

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
                                LinearProgressIndicator(
                                    progress = { animatedGpuPct },
                                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(8.dp)),
                                    color = Color(0xFFC084FC),
                                    trackColor = Color(0xFF1E293B).copy(alpha = 0.7f)
                                )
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
                        GlassCard("Classement Cloudflare", glassCard, glassBorder, textPrimary) {
                            OutlinedTextField(
                                value = playerPseudo,
                                onValueChange = { playerPseudo = it },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = textPrimary,
                                    unfocusedTextColor = textPrimary,
                                    focusedBorderColor = blueAccent,
                                    unfocusedBorderColor = Color.White.copy(alpha = 0.2f),
                                    focusedContainerColor = Color(0xFF0A1120).copy(alpha = 0.65f),
                                    unfocusedContainerColor = Color(0xFF0A1120).copy(alpha = 0.55f)
                                ),
                                label = { Text("Pseudo", color = textSecondary, fontSize = 12.sp) },
                                modifier = Modifier.fillMaxWidth()
                            )

                            val bestAvailable = maxOf(lastCpuResult?.score ?: 0, lastGpuResult?.score ?: 0)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                Button(
                                    onClick = { publishBestScore() },
                                    enabled = bestAvailable > 0 && !isSyncingBoard && !anyRunning,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B).copy(alpha = 0.92f)),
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
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E293B).copy(alpha = 0.85f)),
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
    }
}

@Composable
private fun GlassCard(
    title: String,
    cardColor: Color,
    borderBrush: Brush,
    titleColor: Color,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(cardColor)
            .border(1.dp, borderBrush, RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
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

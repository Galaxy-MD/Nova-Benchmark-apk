package com.novamark.omega

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novamark.omega.benchmark.CpuBenchmarkEngine
import com.novamark.omega.benchmark.CpuBenchmarkLiveState
import com.novamark.omega.benchmark.CpuBenchmarkResult
import com.novamark.omega.benchmark.CpuScenario
import com.novamark.omega.hardware.HardwareScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NovaMarkHomeScreen()
        }
    }
}

@Composable
fun NovaMarkHomeScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine = remember { CpuBenchmarkEngine(context) }

    var specs by remember { mutableStateOf(HardwareScanner.scanAll(context, withCpuProbe = false)) }
    var isScanning by remember { mutableStateOf(false) }
    var selectedScenario by remember { mutableStateOf(CpuScenario.VORTEX) }
    var liveState by remember { mutableStateOf(CpuBenchmarkLiveState()) }
    var lastResult by remember { mutableStateOf<CpuBenchmarkResult?>(null) }
    var benchmarkJob by remember { mutableStateOf<Job?>(null) }

    fun triggerScan() {
        if (isScanning || liveState.isRunning) return
        isScanning = true
        scope.launch {
            val result = withContext(Dispatchers.Default) {
                HardwareScanner.scanAll(context, withCpuProbe = true)
            }
            specs = result
            isScanning = false
        }
    }

    fun startBenchmark() {
        if (liveState.isRunning || isScanning) return
        lastResult = null
        benchmarkJob = scope.launch {
            val res = engine.runBenchmark(selectedScenario) { updated ->
                liveState = updated
            }
            lastResult = res
            specs = HardwareScanner.scanAll(context, withCpuProbe = false)
        }
    }

    fun stopBenchmark() {
        engine.stop()
        benchmarkJob?.cancel()
    }

    val bgDark = Color(0xFF060911)
    val cardDark = Color(0xFF0F1624)
    val borderDark = Color(0xFF1E293B)
    val blueAccent = Color(0xFF60A5FA)
    val orangeWarn = Color(0xFFFB923C)
    val redHot = Color(0xFFEF4444)

    val activeTemp = liveState.tempC ?: specs.batteryTempC

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bgDark)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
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
                text = "KOTLIN NATIVE",
                color = Color(0xFFC4B5FD),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .background(Color(0xFF1E1B4B), RoundedCornerShape(6.dp))
                    .border(1.dp, Color(0xFF4C1D95), RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }

        SpecCard("Matériel détecté", cardDark, borderDark) {
            SpecRow("Appareil & OS", "${specs.deviceName} • ${specs.osVersion}")
            SpecRow("Processeur / SoC", specs.cpuName)
            SpecRow(
                "Cœurs & Fréquence",
                "${specs.cores} cœurs • Act. ${if (specs.cpuCurMhz > 0) "${specs.cpuCurMhz} MHz" else "N/A"} / Max ${if (specs.cpuMaxMhz > 0) "${specs.cpuMaxMhz} MHz" else "N/A"}"
            )
            SpecRow("Mémoire RAM", "${specs.usedRamMb} / ${specs.totalRamMb} Mo (${specs.ramUsedPct}%)")
            SpecRow("Stockage", "${specs.totalStorageGb} Go total • ${specs.freeStorageGb} Go libres")
            if (specs.cpuMops > 0.0) {
                SpecRow("Débit CPU scan", "${specs.cpuMops} Mops/s")
            }
        }

        SpecCard("Température (alerte 60°C • cut 70°C)", cardDark, borderDark) {
            val tempText = if (activeTemp != null) String.format("%.1f °C", activeTemp) else "N/A"
            val tempColor = when {
                activeTemp == null -> Color(0xFF9CA3AF)
                activeTemp >= 70f -> redHot
                else -> orangeWarn
            }
            Text(
                text = tempText,
                color = tempColor,
                fontSize = 28.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace
            )
        }

        SpecCard("Scénario CPU", cardDark, borderDark) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CpuScenario.entries.forEach { scenario ->
                    val selected = scenario == selectedScenario
                    Button(
                        onClick = { if (!liveState.isRunning) selectedScenario = scenario },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (selected) Color(0xFF2563EB) else Color(0xFF172033)
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = scenario.name,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            if (!liveState.isRunning) {
                Button(
                    onClick = { startBenchmark() },
                    enabled = !isScanning,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                    modifier = Modifier.weight(1f).height(52.dp)
                ) {
                    Text("LANCER CPU", fontWeight = FontWeight.Black, color = Color.White)
                }
                Button(
                    onClick = { triggerScan() },
                    enabled = !isScanning,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0891B2)),
                    modifier = Modifier.height(52.dp)
                ) {
                    Text(if (isScanning) "SCAN..." else "SCAN", fontWeight = FontWeight.Black, color = Color.White)
                }
            } else {
                Button(
                    onClick = { stopBenchmark() },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = redHot),
                    modifier = Modifier.fillMaxWidth().height(52.dp)
                ) {
                    Text("STOP", fontWeight = FontWeight.Black, color = Color.White)
                }
            }
        }

        SpecCard("Télémétrie & Résultat", cardDark, borderDark) {
            Text(
                text = liveState.statusText,
                color = blueAccent,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace
            )
            if (liveState.isRunning || liveState.progressPct > 0) {
                LinearProgressIndicator(
                    progress = { (liveState.progressPct / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(8.dp),
                    color = blueAccent,
                    trackColor = Color(0xFF1E293B)
                )
                SpecRow("Progression", "${liveState.progressPct}% • ${liveState.elapsedSec}s • ${liveState.mopsPerSec} Mops/s")
            }
            lastResult?.let { res ->
                SpecRow("Dernier score (${res.scenarioName})", "${res.score} pts • Moy. ${res.avgMopsPerSec} Mops/s")
                SpecRow("Température max", res.maxTempC?.let { String.format("%.1f °C", it) } ?: "N/A")
            }
        }
    }
}

@Composable
private fun SpecCard(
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
        Text(
            text = title,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp
        )
        content()
    }
}

@Composable
private fun SpecRow(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = label, color = Color(0xFF9CA3AF), fontSize = 11.sp)
        Text(
            text = value,
            color = Color(0xFFE2E8F0),
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

package com.novamark.omega

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    NovaMarkStressScreen()
                }
            }
        }
    }
}

@Composable
fun NovaMarkStressScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val totalRamMb = remember { HardwareTelemetryReader.getTotalRamMb(context) }
    val maxRamMb = remember { ((totalRamMb * 0.9).toLong()).coerceAtLeast(128L) }

    var isRunning by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var currentAllocatedMb by remember { mutableLongStateOf(0L) }
    var currentAvailMb by remember { mutableLongStateOf(0L) }
    var samples by remember { mutableStateOf<List<TelemetrySample>>(emptyList()) }
    var stopReason by remember { mutableStateOf<String?>(null) }
    var stoppedAutomatically by remember { mutableStateOf(false) }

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
            text = "Version ${BuildConfig.VERSION_NAME} (#${BuildConfig.VERSION_CODE}) • RAM détectée : ${totalRamMb} Mo • Plafond 90 % : ${maxRamMb} Mo",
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
                    stopReason = null
                    stoppedAutomatically = false
                    currentAllocatedMb = 0L
                    isRunning = true

                    job = scope.launch {
                        runProtectedStressWithTelemetry(
                            context = context,
                            blockSizeMb = 64,
                            ramRatio = 0.9,
                            minFreeRamMb = 512L,
                            maxTempCelsius = 45.0f,
                            onSample = { sample, _, _ ->
                                currentAllocatedMb = sample.ramAllocatedMb
                                currentAvailMb = sample.ramAvailMb
                                samples = samples + sample
                            },
                            onFinished = { result ->
                                isRunning = false
                                stoppedAutomatically = result.stoppedAutomatically
                                stopReason = result.stopReason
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
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("ARRÊTER LE TEST")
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

        PerformanceChartsSection(
            samples = samples,
            stopReason = stopReason,
            stoppedAutomatically = stoppedAutomatically
        )
    }
}

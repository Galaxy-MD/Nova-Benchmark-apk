package com.novamark.omega

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun PerformanceChartsSection(
    samples: List<TelemetrySample>,
    stopReason: String?,
    stoppedAutomatically: Boolean,
    modifier: Modifier = Modifier
) {
    if (samples.isEmpty()) return

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (stopReason != null) {
            Surface(
                color = if (stoppedAutomatically) Color(0xFF3B1818) else Color(0xFF182A3B),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (stoppedAutomatically) "Arrêt sécurité : $stopReason" else stopReason,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        MetricCurveCard(
            title = "Utilisation processeur (%)",
            latestValue = "${samples.last().cpuUsagePercent.toInt()} %",
            values = samples.map { it.cpuUsagePercent },
            maxValue = 100f,
            lineColor = Color(0xFF38BDF8)
        )

        MetricCurveCard(
            title = "Vitesse processeur (MHz)",
            latestValue = "${samples.last().cpuFreqMhz.toInt()} MHz",
            values = samples.map { it.cpuFreqMhz },
            maxValue = (samples.maxOf { it.cpuFreqMhz } * 1.15f).coerceAtLeast(1000f),
            lineColor = Color(0xFFA855F7)
        )

        MetricCurveCard(
            title = "Température (°C)",
            latestValue = "${samples.last().tempCelsius} °C",
            values = samples.map { it.tempCelsius },
            maxValue = (samples.maxOf { it.tempCelsius } * 1.15f).coerceAtLeast(50f),
            lineColor = Color(0xFFF97316)
        )

        MetricCurveCard(
            title = "RAM allouée (Mo)",
            latestValue = "${samples.last().ramAllocatedMb} Mo",
            values = samples.map { it.ramAllocatedMb.toFloat() },
            maxValue = (samples.maxOf { it.ramAllocatedMb }.toFloat() * 1.15f).coerceAtLeast(256f),
            lineColor = Color(0xFF22C55E)
        )

        Text(
            text = "Tableau des performances",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .background(Color(0xFF141821), RoundedCornerShape(10.dp))
                .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Temps", fontWeight = FontWeight.Bold, color = Color.Gray)
                samples.forEach { Text("${it.elapsedSec}s", color = Color.White) }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("CPU %", fontWeight = FontWeight.Bold, color = Color(0xFF38BDF8))
                samples.forEach { Text("${it.cpuUsagePercent.toInt()}%", color = Color.White) }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Fréq. CPU", fontWeight = FontWeight.Bold, color = Color(0xFFA855F7))
                samples.forEach { Text("${it.cpuFreqMhz.toInt()} MHz", color = Color.White) }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Temp.", fontWeight = FontWeight.Bold, color = Color(0xFFF97316))
                samples.forEach { Text("${it.tempCelsius} °C", color = Color.White) }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("RAM", fontWeight = FontWeight.Bold, color = Color(0xFF22C55E))
                samples.forEach { Text("${it.ramAllocatedMb} Mo", color = Color.White) }
            }
        }
    }
}

@Composable
private fun MetricCurveCard(
    title: String,
    latestValue: String,
    values: List<Float>,
    maxValue: Float,
    lineColor: Color
) {
    Surface(
        color = Color(0xFF141821),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(title, color = Color.White, fontWeight = FontWeight.Medium)
                Text(latestValue, color = lineColor, fontWeight = FontWeight.Bold)
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp)
            ) {
                if (values.size < 2) return@Canvas
                val stepX = size.width / (values.size - 1)
                val path = Path()

                values.forEachIndexed { index, v ->
                    val x = index * stepX
                    val ratio = (v / maxValue).coerceIn(0f, 1f)
                    val y = size.height - (ratio * size.height)
                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }

                drawLine(
                    color = Color.White.copy(alpha = 0.08f),
                    start = Offset(0f, size.height * 0.5f),
                    end = Offset(size.width, size.height * 0.5f),
                    strokeWidth = 1.dp.toPx()
                )

                drawPath(
                    path = path,
                    color = lineColor,
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }
    }
}

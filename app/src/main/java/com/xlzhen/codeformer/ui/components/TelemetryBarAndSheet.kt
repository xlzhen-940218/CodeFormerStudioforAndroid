package com.xlzhen.codeformer.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xlzhen.codeformer.R
import com.xlzhen.codeformer.engine.ComputeBackend
import com.xlzhen.codeformer.engine.ModelInventoryStatus
import com.xlzhen.codeformer.monitor.HardwareMetricsSnapshot
import kotlin.math.roundToInt

@Composable
fun LiveTelemetryPill(
    metrics: HardwareMetricsSnapshot,
    modelStatus: ModelInventoryStatus,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val gpuColor by animateColorAsState(
        targetValue = loadColor(metrics.gpuUsagePercent),
        label = "gpuColor"
    )
    val cpuColor by animateColorAsState(
        targetValue = loadColor(metrics.cpuUsagePercent),
        label = "cpuColor"
    )
    val ramColor by animateColorAsState(
        targetValue = loadColor(metrics.systemRamUsedPercent),
        label = "ramColor"
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 1.dp,
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricDotLabel("GPU", "${metrics.gpuUsagePercent.roundToInt()}%", gpuColor)
                MetricDotLabel("CPU", "${metrics.cpuUsagePercent.roundToInt()}%", cpuColor)
                MetricDotLabel("RAM", "${metrics.systemRamUsedPercent.roundToInt()}%", ramColor)
            }

            Spacer(Modifier.width(8.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (modelStatus.actualBackend != ComputeBackend.CPU) {
                        MaterialTheme.colorScheme.tertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    }
                ) {
                    Text(
                        text = modelStatus.actualBackend.shortLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        color = if (modelStatus.actualBackend != ComputeBackend.CPU) {
                            MaterialTheme.colorScheme.onTertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
                Spacer(Modifier.width(2.dp))
                Icon(
                    imageVector = Icons.Rounded.ExpandMore,
                    contentDescription = stringResource(R.string.telemetry_expand_cd),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun MetricDotLabel(label: String, value: String, dotColor: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = "$label ",
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            softWrap = false,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TelemetryDashboardSheet(
    metrics: HardwareMetricsSnapshot,
    history: List<HardwareMetricsSnapshot>,
    modelStatus: ModelInventoryStatus,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.telemetry_sheet_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${metrics.gpuRendererName} · ${modelStatus.activeEngineName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Thermostat,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.telemetry_thermal, stringResource(metrics.thermalLevel.labelRes)),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }

            MetricChartCard(
                title = stringResource(R.string.telemetry_gpu_title, stringResource(metrics.gpuSource.labelRes)),
                valueText = "${metrics.gpuUsagePercent.roundToInt()}%",
                subtitle = stringResource(R.string.telemetry_gpu_sub, modelStatus.actualBackend.displayName),
                values = history.map { it.gpuUsagePercent },
                lineColor = MaterialTheme.colorScheme.tertiary
            )

            MetricChartCard(
                title = stringResource(R.string.telemetry_cpu_title),
                valueText = "${metrics.cpuUsagePercent.roundToInt()}%",
                subtitle = if (metrics.cpuFreqMhz > 0) {
                    stringResource(R.string.telemetry_cpu_freq, metrics.cpuFreqMhz)
                } else {
                    stringResource(R.string.telemetry_cpu_multi)
                },
                values = history.map { it.cpuUsagePercent },
                lineColor = MaterialTheme.colorScheme.primary
            )

            MetricChartCard(
                title = stringResource(R.string.telemetry_ram_title),
                valueText = "${metrics.systemRamUsedPercent.roundToInt()}% · ${metrics.appMemoryMb.roundToInt()} MB",
                subtitle = stringResource(
                    R.string.telemetry_ram_sub,
                    metrics.systemRamUsedGb,
                    metrics.systemRamTotalGb,
                    metrics.javaHeapMb
                ),
                values = history.map { it.systemRamUsedPercent },
                lineColor = MaterialTheme.colorScheme.secondary
            )
        }
    }
}

@Composable
private fun MetricChartCard(
    title: String,
    valueText: String,
    subtitle: String,
    values: List<Float>,
    lineColor: Color
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = lineColor
                )
            }
            Spacer(Modifier.height(10.dp))
            SparklineChart(
                values = values,
                lineColor = lineColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
            )
        }
    }
}

@Composable
private fun SparklineChart(
    values: List<Float>,
    lineColor: Color,
    modifier: Modifier = Modifier
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        // Horizontal reference lines (0%, 50%, 100%)
        listOf(0.25f, 0.5f, 0.75f).forEach { frac ->
            drawLine(
                color = gridColor,
                start = Offset(0f, h * frac),
                end = Offset(w, h * frac),
                strokeWidth = 1.dp.toPx()
            )
        }

        if (values.size < 2) return@Canvas

        val maxPoints = 60
        val stepX = w / (maxPoints - 1).toFloat()
        val startOffset = (maxPoints - values.size).coerceAtLeast(0)

        val linePath = Path()
        val fillPath = Path()

        values.forEachIndexed { idx, rawVal ->
            val x = (startOffset + idx) * stepX
            val y = h - (rawVal.coerceIn(0f, 100f) / 100f) * h
            if (idx == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, h)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        val lastX = (startOffset + values.lastIndex) * stepX
        fillPath.lineTo(lastX, h)
        fillPath.close()

        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(lineColor.copy(alpha = 0.32f), lineColor.copy(alpha = 0.02f))
            )
        )
        drawPath(
            path = linePath,
            color = lineColor,
            style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}

private fun loadColor(percent: Float): Color = when {
    percent >= 85f -> Color(0xFFE53935)
    percent >= 60f -> Color(0xFFFB8C00)
    else -> Color(0xFF2E7D32)
}

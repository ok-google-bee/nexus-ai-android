package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.BenchmarkRun
import com.example.data.model.ContextBudget
import com.example.data.model.TokenChip
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLabColors

@Composable
fun ContextBudgetBar(
    budget: ContextBudget,
    modifier: Modifier = Modifier
) {
    val lab = LocalLabColors.current
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val segments = listOf(
        Triple("System", budget.systemTokens, lab.indigo),
        Triple("Memory", budget.memoryTokens, lab.emerald),
        Triple("Summary", budget.summaryTokens, lab.amber),
        Triple("History", budget.historyTokens, lab.cyan)
    )
    val scaleDenominator = maxOf(budget.totalUsed, 2048).toFloat()

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Context Window Utilization",
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                text = "${budget.totalUsed} / ${budget.maxWindowTokens / 1000}K tok",
                style = MaterialTheme.typography.labelSmall,
                color = lab.cyan
            )
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp)
                .clip(RoundedCornerShape(8.dp))
        ) {
            drawRoundRect(
                color = trackColor,
                size = size,
                cornerRadius = CornerRadius(16f, 16f)
            )
            var cursor = 0f
            segments.forEach { (_, count, color) ->
                if (count > 0) {
                    val segWidth = (count / scaleDenominator) * size.width
                    drawRect(
                        color = color,
                        topLeft = Offset(cursor, 0f),
                        size = Size(segWidth.coerceAtLeast(4f), size.height)
                    )
                    cursor += segWidth
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            segments.forEach { (label, count, color) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(color)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "$label $count",
                        style = MaterialTheme.typography.bodySmall,
                        color = lab.mutedText
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TokenChipFlow(
    chips: List<TokenChip>,
    modifier: Modifier = Modifier
) {
    val lab = LocalLabColors.current
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        chips.forEach { chip ->
            val bg = when (chip.kind) {
                "word" -> lab.cyan.copy(alpha = 0.16f)
                "subword" -> lab.indigo.copy(alpha = 0.22f)
                "number" -> lab.amber.copy(alpha = 0.20f)
                "punct" -> lab.coral.copy(alpha = 0.18f)
                else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
            }
            val fg = when (chip.kind) {
                "word" -> lab.cyan
                "subword" -> lab.indigo
                "number" -> lab.amber
                "punct" -> lab.coral
                else -> lab.mutedText
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(bg)
                    .border(0.5.dp, fg.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 3.dp)
            ) {
                Text(
                    text = chip.text,
                    fontFamily = JetBrainsMonoFamily,
                    style = MaterialTheme.typography.labelSmall,
                    color = fg
                )
            }
        }
    }
}

@Composable
fun BenchmarkComparisonChart(
    runs: List<BenchmarkRun>,
    modifier: Modifier = Modifier
) {
    val lab = LocalLabColors.current
    val displayed = runs.take(5)
    if (displayed.isEmpty()) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Pass Rate & Latency Comparison (Latest Runs)",
            style = MaterialTheme.typography.titleSmall
        )

        displayed.forEach { run ->
            val passRatio = if (run.totalCases > 0) run.passedCases.toFloat() / run.totalCases else 0f
            val barColor = when (run.mode) {
                "rule" -> lab.amber
                "rag" -> lab.emerald
                "agent" -> lab.indigo
                else -> lab.cyan
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${run.mode.uppercase()} · ${run.modelId}",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1
                    )
                    Text(
                        text = "${run.passedCases}/${run.totalCases} pass · ${run.avgLatencyMs}ms",
                        style = MaterialTheme.typography.labelSmall,
                        color = barColor
                    )
                }
                val track = MaterialTheme.colorScheme.surface
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(RoundedCornerShape(6.dp))
                ) {
                    drawRoundRect(color = track, size = size, cornerRadius = CornerRadius(10f, 10f))
                    drawRoundRect(
                        color = barColor,
                        size = Size((size.width * passRatio).coerceAtLeast(6f), size.height),
                        cornerRadius = CornerRadius(10f, 10f)
                    )
                }
            }
        }
    }
}

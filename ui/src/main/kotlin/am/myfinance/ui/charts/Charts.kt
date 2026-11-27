package am.myfinance.ui.charts

import am.myfinance.core.i18n.tr

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

data class ChartSlice(val label: String, val value: Long, val color: Color, val valueText: String)

/** Animated vertical bars. Tapping a bar shows its value. Values are already-computed amounts (no math here). */
@Composable
fun BarChart(
    values: List<Long>, labels: List<String>, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary,
    highlight: Set<Int> = emptySet(), highlightColor: Color = MaterialTheme.colorScheme.error, valueText: (Long) -> String = { it.toString() },
    secondary: List<Long>? = null, secondaryColor: Color = MaterialTheme.colorScheme.tertiary, height: Int = 130,
) {
    val anim = remember(values) { Animatable(0f) }
    LaunchedEffect(values) { anim.animateTo(1f, tween(600)) }
    var selected by remember(values) { mutableStateOf<Int?>(null) }
    val max = maxOf(1L, values.maxOrNull() ?: 0L, secondary?.maxOrNull() ?: 0L)
    val grid = MaterialTheme.colorScheme.outlineVariant
    Column(modifier.semantics { contentDescription = tr("Bar chart with %1\$s values", values.size) }) {
        Box(Modifier.fillMaxWidth().height(22.dp)) {
            selected?.let { i -> Text("${labels.getOrElse(i) { "" }}: ${valueText(values[i])}" + (secondary?.let { " / ${valueText(it[i])}" } ?: ""), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Canvas(
            Modifier.fillMaxWidth().height(height.dp).pointerInput(values) {
                detectTapGestures { o -> if (values.isNotEmpty()) selected = (o.x / (size.width / values.size)).toInt().coerceIn(0, values.lastIndex) }
            },
        ) {
            val n = values.size.coerceAtLeast(1)
            val slot = size.width / n
            val groups = if (secondary != null) 2 else 1
            val barW = (slot * 0.62f / groups).coerceAtMost(28.dp.toPx())
            for (g in 1..3) drawLine(grid.copy(alpha = 0.5f), Offset(0f, size.height * g / 4), Offset(size.width, size.height * g / 4), 1f)
            values.forEachIndexed { i, v ->
                val h = size.height * (v.coerceAtLeast(0).toFloat() / max) * anim.value
                val x = i * slot + (slot - barW * groups) / 2
                val c = when { selected == i -> color.copy(alpha = 1f); i in highlight -> highlightColor; else -> color.copy(alpha = 0.85f) }
                drawRoundRect(c, Offset(x, size.height - h), Size(barW, h), CornerRadius(6.dp.toPx()))
                secondary?.getOrNull(i)?.let { s ->
                    val h2 = size.height * (s.coerceAtLeast(0).toFloat() / max) * anim.value
                    drawRoundRect(secondaryColor, Offset(x + barW, size.height - h2), Size(barW, h2), CornerRadius(6.dp.toPx()))
                }
            }
        }
        if (labels.isNotEmpty()) {
            val step = ((labels.size + 6) / 7).coerceAtLeast(1)
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                labels.forEachIndexed { i, l ->
                    Text(if (i % step == 0) l else "", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

/** Donut with legend. Negative/zero slices are omitted from the ring. */
@Composable
fun DonutChart(slices: List<ChartSlice>, centerTitle: String, centerValue: String, modifier: Modifier = Modifier, maxLegend: Int = 8) {
    val anim = remember(slices) { Animatable(0f) }
    LaunchedEffect(slices) { anim.animateTo(1f, tween(700)) }
    val positive = slices.filter { it.value > 0 }
    val total = positive.sumOf { it.value }.coerceAtLeast(1)
    val track = MaterialTheme.colorScheme.surfaceVariant
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(150.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(150.dp).semantics { contentDescription = tr("Donut chart, %1\$s %2\$s", centerTitle, centerValue) }) {
                val stroke = 22.dp.toPx()
                val d = size.minDimension - stroke
                val tl = Offset((size.width - d) / 2, (size.height - d) / 2)
                drawArc(track, 0f, 360f, false, tl, Size(d, d), style = Stroke(stroke))
                var start = -90f
                positive.forEach { s ->
                    val sweep = 360f * s.value / total * anim.value
                    drawArc(s.color, start, (sweep - 1.5f).coerceAtLeast(0.5f), false, tl, Size(d, d), style = Stroke(stroke, cap = StrokeCap.Butt))
                    start += sweep
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(centerTitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(centerValue, style = MaterialTheme.typography.titleSmall, maxLines = 1)
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            positive.take(maxLegend).forEach { s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(s.color))
                    Spacer(Modifier.width(8.dp))
                    Text(s.label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${(s.value * 100 / total)}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (positive.size > maxLegend) Text(tr("+%1\$s more", positive.size - maxLegend), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Horizontal ranked bars (merchants, cards, groups). */
@Composable
fun RankedBars(slices: List<ChartSlice>, modifier: Modifier = Modifier, onClick: ((Int) -> Unit)? = null) {
    val max = slices.maxOfOrNull { it.value }?.coerceAtLeast(1) ?: 1
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        slices.forEachIndexed { i, s ->
            Column(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.pointerInput(i) { detectTapGestures { onClick(i) } } else Modifier)) {
                Row { Text(s.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(s.valueText, style = MaterialTheme.typography.bodyMedium) }
                Spacer(Modifier.height(4.dp))
                Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
                    Box(Modifier.fillMaxWidth((s.value.coerceAtLeast(0).toFloat() / max)).height(8.dp).clip(CircleShape).background(s.color))
                }
            }
        }
    }
}

/** Two-series line chart (e.g. this period vs previous). */
@Composable
fun LineChart(series: List<List<Long>>, colors: List<Color>, modifier: Modifier = Modifier, height: Int = 150) {
    val anim = remember(series) { Animatable(0f) }
    LaunchedEffect(series) { anim.animateTo(1f, tween(800)) }
    val max = series.flatten().maxOrNull()?.coerceAtLeast(1) ?: 1
    val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.fillMaxWidth().height(height.dp)) {
        for (g in 1..3) drawLine(grid.copy(alpha = 0.5f), Offset(0f, size.height * g / 4), Offset(size.width, size.height * g / 4), 1f)
        series.forEachIndexed { si, pts ->
            if (pts.size < 2) return@forEachIndexed
            val path = Path()
            val dx = size.width / (pts.size - 1)
            pts.forEachIndexed { i, v ->
                val p = Offset(i * dx, size.height - size.height * (v.toFloat() / max) * anim.value)
                if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            drawPath(path, colors[si % colors.size], style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

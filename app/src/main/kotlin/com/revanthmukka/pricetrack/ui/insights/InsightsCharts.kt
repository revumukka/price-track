package com.revanthmukka.pricetrack.ui.insights

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.revanthmukka.pricetrack.domain.insights.PricePoint
import com.revanthmukka.pricetrack.domain.savings.MonthTotal
import com.revanthmukka.pricetrack.ui.theme.Spacing
import java.time.format.TextStyle
import java.util.Locale

/** Category colors, in slice order; they repeat after the last one (the list next to the chart has the names). */
private val SlicePalette =
  listOf(
    Color(0xFF2E7D32),
    Color(0xFF1565C0),
    Color(0xFFEF6C00),
    Color(0xFF6A1B9A),
    Color(0xFFC62828),
    Color(0xFF00838F),
    Color(0xFF9E9D24),
    Color(0xFF4E342E),
    Color(0xFFAD1457),
    Color(0xFF546E7A),
  )

fun sliceColor(index: Int): Color = SlicePalette[index % SlicePalette.size]

/** A donut of shares (largest first, from 12 o'clock). TalkBack reads [summary]; the list beside it has the details. */
@Composable
fun Donut(
  values: List<Long>,
  summary: String,
  modifier: Modifier = Modifier,
  size: Dp = 140.dp,
  /** Tapped slice index; TalkBack users open categories from the rows under the chart instead. */
  onSlice: ((Int) -> Unit)? = null,
  /** Per-slice colors; missing ones fall back to [sliceColor]. */
  colors: List<Color>? = null,
) {
  val track = MaterialTheme.colorScheme.surfaceContainerHighest
  val total = values.sum().coerceAtLeast(1).toFloat()
  val tap =
    if (onSlice == null) {
      Modifier
    } else {
      Modifier.pointerInput(values) {
        detectTapGestures { p ->
          sliceAt(p.x - this.size.width / 2f, p.y - this.size.height / 2f, values, total)?.let(onSlice)
        }
      }
    }
  Canvas(modifier.size(size).then(tap).clearAndSetSemantics { contentDescription = summary }) {
    val stroke = this.size.minDimension * 0.18f
    val inset = stroke / 2
    val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
    drawArc(track, 0f, 360f, useCenter = false, topLeft = Offset(inset, inset), size = arcSize, style = Stroke(stroke))
    var start = -90f
    values.forEachIndexed { i, v ->
      val sweep = 360f * v / total
      if (sweep > 0f) {
        // A hairline gap keeps neighbouring slices apart.
        drawArc(colors?.getOrNull(i) ?: sliceColor(i), start, (sweep - 0.8f).coerceAtLeast(0.4f), useCenter = false, topLeft = Offset(inset, inset), size = arcSize, style = Stroke(stroke))
      }
      start += sweep
    }
  }
}

/** One bar per month with narrow month letters underneath; TalkBack reads [summary]. */
@Composable
fun MonthBars(
  months: List<MonthTotal>,
  summary: String,
  color: Color,
  modifier: Modifier = Modifier,
) {
  val zeroColor = MaterialTheme.colorScheme.outlineVariant
  val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  val max = months.maxOfOrNull { it.cents }?.coerceAtLeast(1) ?: 1
  Column(modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = summary }) {
    Canvas(Modifier.fillMaxWidth().height(120.dp)) {
      val slot = size.width / months.size.coerceAtLeast(1)
      val barWidth = slot * 0.6f
      val radius = CornerRadius(3.dp.toPx())
      months.forEachIndexed { i, m ->
        val height = if (m.cents <= 0) 2.dp.toPx() else maxOf(4.dp.toPx(), size.height * m.cents / max)
        val index = if (rtl) months.size - 1 - i else i
        drawRoundRect(
          color = if (m.cents <= 0) zeroColor else color,
          topLeft = Offset(index * slot + (slot - barWidth) / 2, size.height - height),
          size = Size(barWidth, height),
          cornerRadius = radius,
        )
      }
    }
    Row(Modifier.fillMaxWidth().padding(top = Spacing.xs)) {
      months.forEach { m ->
        Text(
          m.month.month.getDisplayName(TextStyle.NARROW, Locale.US),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
          maxLines = 1,
          softWrap = false,
          modifier = Modifier.weight(1f),
        )
      }
    }
  }
}

/** Price per unit over time as a line with a dot on the latest price. Decorative: callers describe it in text. */
@Composable
fun Sparkline(
  points: List<PricePoint>,
  color: Color,
  modifier: Modifier = Modifier,
) {
  if (points.size < 2) return
  val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  Canvas(modifier.clearAndSetSemantics {}) {
    val min = points.minOf { it.unitCents }
    val max = points.maxOf { it.unitCents }
    val span = (max - min).coerceAtLeast(1).toFloat()
    val pad = 3.dp.toPx()
    val w = size.width - pad * 2
    val h = size.height - pad * 2
    val first = points.first().date.toEpochDay()
    val days = (points.last().date.toEpochDay() - first).coerceAtLeast(1).toFloat()
    val offsets =
      points.map { p ->
        val fx = (p.date.toEpochDay() - first) / days
        val x = pad + (if (rtl) 1 - fx else fx) * w
        val y = pad + h - (if (max == min) 0.5f else (p.unitCents - min) / span) * h
        Offset(x, y)
      }
    offsets.zipWithNext { a, b -> drawLine(color, a, b, strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round) }
    drawCircle(color, radius = 3.dp.toPx(), center = offsets.last())
  }
}

/** The slice under a tap at ([dx], [dy]) from the donut's centre; slices start at 12 o'clock and run clockwise. */
internal fun sliceAt(
  dx: Float,
  dy: Float,
  values: List<Long>,
  total: Float,
): Int? {
  if (values.isEmpty() || total <= 0f) return null
  val clockwiseFromTop = (Math.toDegrees(kotlin.math.atan2(dy.toDouble(), dx.toDouble())) + 90.0 + 360.0) % 360.0
  var end = 0.0
  values.forEachIndexed { i, v ->
    end += 360.0 * v / total
    if (clockwiseFromTop < end) return i
  }
  return values.lastIndex
}

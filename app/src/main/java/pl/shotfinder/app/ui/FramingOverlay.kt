package pl.shotfinder.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.hypot

val Aligned = Color(0xFF4CE07A)

/** Target frame, arrow and level. State is read only while drawing, so movement does not recompose the screen. */
@Composable
fun FramingOverlay(state: FramingState, modifier: Modifier) {
    Canvas(modifier.clipToBounds()) {
        val middle = Offset(size.width / 2, size.height / 2)
        state.roll?.let { angle ->
            val off = angle - 90 * Math.round(angle / 90)
            if (abs(off) > 1f && abs(off) < 12f) rotate(angle, middle) {
                val half = 60.dp.toPx()
                drawLine(Color.White.copy(alpha = 0.8f), middle - Offset(half, 0f), middle + Offset(half, 0f), 2.dp.toPx())
            }
        }
        val g = state.guidance ?: return@Canvas
        val color = if (g.aligned) Aligned else Accent
        g.corners?.let { list ->
            val points = list.map { Offset(it.first * size.width, it.second * size.height) }
            val frame = Path().apply {
                moveTo(points[0].x, points[0].y)
                for (i in 1..3) lineTo(points[i].x, points[i].y)
                close()
            }
            clipPath(frame, ClipOp.Difference) { drawRect(Color.Black.copy(alpha = 0.4f)) }
            drawPath(frame, color.copy(alpha = 0.5f), style = Stroke(1.5.dp.toPx()))
            for (i in 0..3) for (j in intArrayOf((i + 1) % 4, (i + 3) % 4)) {
                drawLine(color, points[i], points[i] + (points[j] - points[i]) * 0.18f, 5.dp.toPx(), StrokeCap.Round)
            }
        }
        // The ring is the image center, the dot is the target: just bring the dot into the ring.
        drawCircle(Color.White, 14.dp.toPx(), middle, style = Stroke(2.dp.toPx()))
        val shift = Offset(g.dx * size.width, g.dy * size.height)
        val length = hypot(shift.x, shift.y)
        if (g.corners == null || length < 1f) return@Canvas
        drawCircle(color, 6.dp.toPx(), middle + shift)
        if (!g.centered) {
            val unit = shift / length
            val end = middle + unit * minOf(length, 70.dp.toPx())
            val side = Offset(-unit.y, unit.x)
            val arrow = 11.dp.toPx()
            drawLine(color, middle + unit * 18.dp.toPx(), end, 3.dp.toPx(), StrokeCap.Round)
            drawLine(color, end, end - unit * arrow + side * arrow * 0.7f, 3.dp.toPx(), StrokeCap.Round)
            drawLine(color, end, end - unit * arrow - side * arrow * 0.7f, 3.dp.toPx(), StrokeCap.Round)
        }
    }
}

/** Rotates a label together with its layout space so it stays readable when the phone is held sideways. */
fun Modifier.turned(degrees: Int): Modifier =
    if (degrees % 180 == 0) rotate(degrees.toFloat()) else layout { measurable, limits ->
        val p = measurable.measure(Constraints(maxWidth = limits.maxHeight, maxHeight = limits.maxWidth))
        layout(p.height, p.width) { p.place((p.height - p.width) / 2, (p.width - p.height) / 2) }
    }.rotate(degrees.toFloat())

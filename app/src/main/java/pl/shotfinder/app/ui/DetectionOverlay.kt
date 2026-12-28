package pl.shotfinder.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.shotfinder.app.analysis.DetectedBox

@Composable
fun DetectionOverlay(boxes: List<DetectedBox>, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    Canvas(modifier.clipToBounds()) {
        for (box in boxes) {
            val r = box.rect
            val start = Offset(r.left * size.width, r.top * size.height)
            drawRoundRect(
                color = if (box.label != null) Accent else Color.White,
                topLeft = start,
                size = Size(r.width() * size.width, r.height() * size.height),
                cornerRadius = CornerRadius(10.dp.toPx()),
                style = Stroke(2.dp.toPx())
            )
            box.label?.let {
                val text = measurer.measure(" $it ", TextStyle(color = Color.Black, background = Accent, fontSize = 13.sp))
                drawText(text, topLeft = Offset(start.x.coerceAtLeast(0f), start.y.coerceAtLeast(0f)))
            }
        }
    }
}

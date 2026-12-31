package pl.shotfinder.app.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.shotfinder.app.framing.Look

private val Gold = Color(0xFFFFD21F)

@Composable
fun Chip(text: String, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        color = if (on) Color.Black else if (enabled) Color.White else Color.Gray,
        modifier = Modifier.clip(CircleShape).background(if (on) Gold else Color(0xFF1C1C22))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp)
    )
}

@Composable
fun LookStrip(selected: Look, tune: pl.shotfinder.app.framing.Tune, onSelect: (Look) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        for (look in Look.entries) {
            // The swatch is a sample colour passed through the look.
            val m = look.matrix(1f, tune)
            fun channel(row: Int) = ((m[row] * 205f + m[row + 1] * 135f + m[row + 2] * 95f + m[row + 4]) / 255f).coerceIn(0f, 1f)
            Column(
                Modifier.clickable { onSelect(look) },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(Modifier.size(34.dp).clip(CircleShape).background(Color(channel(0), channel(5), channel(10)))
                    .border(2.dp, if (look == selected) Gold else Color.Transparent, CircleShape))
                Text(if (look == Look.CUSTOM) tune.name else look.label, fontSize = 11.sp, color = if (look == selected) Gold else Color.Gray)
            }
        }
    }
}

/** 1: rule of thirds, 2: golden ratio. */
@Composable
fun GridOverlay(mode: Int, modifier: Modifier) {
    val first = if (mode == 1) 1f / 3f else 0.382f
    Canvas(modifier) {
        for (f in listOf(first, 1f - first)) {
            drawLine(Color.White.copy(alpha = 0.45f), Offset(size.width * f, 0f), Offset(size.width * f, size.height), 1.dp.toPx())
            drawLine(Color.White.copy(alpha = 0.45f), Offset(0f, size.height * f), Offset(size.width, size.height * f), 1.dp.toPx())
        }
    }
}

/** Lets the volume buttons press the shutter. */
object ShutterKey {
    var press: (() -> Unit)? = null
}

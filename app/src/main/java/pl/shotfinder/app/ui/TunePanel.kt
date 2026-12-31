package pl.shotfinder.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.shotfinder.app.framing.Tune

/** Bottom sheet; [onLook] gets changes to the custom filter, [onChange] to everything else. */
@Composable
fun TunePanel(tune: Tune, onLook: (Tune) -> Unit, onChange: (Tune) -> Unit, onClose: () -> Unit, modifier: Modifier) {
    BackHandler { onClose() }
    Column(
        modifier.fillMaxWidth().heightIn(max = 380.dp).clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
            .background(Color(0xF0101014)).pointerInput(Unit) {}.navigationBarsPadding().imePadding()
            .verticalScroll(rememberScrollState()).padding(16.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Tune", color = Color.White, fontSize = 18.sp)
            Chip("Done", true, onClick = onClose)
        }
        @Composable
        fun line(label: String, value: Float, low: Float, set: (Float) -> Unit) =
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = Color.Gray, fontSize = 13.sp, modifier = Modifier.width(76.dp))
                Slider(value, set, Modifier.weight(1f).height(40.dp), valueRange = low..1f)
            }
        OutlinedTextField(tune.name, { onLook(tune.copy(name = it.take(12))) }, label = { Text("Filter name") }, singleLine = true)
        line("Warmth", tune.warmth, -1f) { onLook(tune.copy(warmth = it)) }
        line("Contrast", tune.contrast, -1f) { onLook(tune.copy(contrast = it)) }
        line("Grain", tune.grain, 0f) { onLook(tune.copy(grain = it)) }
        line("Vignette", tune.vignette, 0f) { onLook(tune.copy(vignette = it)) }
        line("Leaks", tune.leaks, 0f) { onChange(tune.copy(leaks = it)) }
        OutlinedTextField(tune.caption, { onChange(tune.copy(caption = it.take(28))) },
            label = { Text("Polaroid caption") }, singleLine = true)
    }
}

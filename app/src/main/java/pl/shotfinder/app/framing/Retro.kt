package pl.shotfinder.app.framing

import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/** Retro film look: strong colors, warm highlights, teal shadows, grain, vignette, rounded black frame. */
class Retro(private val width: Int, private val height: Int) {
    private val curve = IntArray(256) {
        val x = it / 255f
        val s = x * x * (3 - 2 * x)
        ((x + (s - x) * 0.55f) * 255).toInt()
    }
    private val random = Random(width * 31 + height)
    private val short = min(width, height)
    private val border = short * 0.022f
    private val radius = short * 0.08f

    /** Changes ARGB pixels in place. [pixels] holds whole rows, the first one being row [top]. */
    fun apply(pixels: IntArray, top: Int) {
        for (i in pixels.indices) {
            val x = i % width
            val y = top + i / width
            val dx = max(max(border + radius - x, x - (width - 1 - border - radius)), 0f)
            val dy = max(max(border + radius - y, y - (height - 1 - border - radius)), 0f)
            if (dx * dx + dy * dy > radius * radius || x < border || y < border ||
                x > width - 1 - border || y > height - 1 - border
            ) {
                pixels[i] = 0xFF080706.toInt()
                continue
            }
            val p = pixels[i]
            var r = curve[p shr 16 and 255].toFloat()
            var g = curve[p shr 8 and 255].toFloat()
            var b = curve[p and 255].toFloat()
            val luma = 0.3f * r + 0.59f * g + 0.11f * b
            r = luma + (r - luma) * 1.3f
            g = luma + (g - luma) * 1.3f
            b = luma + (b - luma) * 1.3f
            val light = luma / 255f
            val dark = 1f - light
            r += 18f * light - 8f * dark
            g += 6f * light + 8f * dark
            b += -16f * light + 14f * dark
            val u = (x - width / 2f) / width
            val v = (y - height / 2f) / height
            val shade = 1f - 0.55f * (u * u + v * v)
            val grain = random.nextInt(-14, 15)
            fun out(c: Float) = (c * shade + grain).toInt().coerceIn(0, 255)
            pixels[i] = (0xFF shl 24) or (out(r) shl 16) or (out(g) shl 8) or out(b)
        }
    }
}

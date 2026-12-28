package pl.shotfinder.app.framing

import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/** Old compact camera look: soft lens, color fringes, halation, light leak, heavy grain, dust, faded film. */
class Retro(private val width: Int, private val height: Int, seed: Int = Random.nextInt()) {
    private val random = Random(seed)
    private val short = min(width, height)
    private val unit = max(1, short / 700)
    private val border = short * 0.025f
    private val radius = short * 0.07f

    private fun noise(x: Int, y: Int): Int {
        var h = x * 374761393 + y * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        return (h ushr 24) - 128
    }

    fun apply(src: IntArray): IntArray {
        fun at(x: Int, y: Int) = src[y.coerceIn(0, height - 1) * width + x.coerceIn(0, width - 1)]
        // Small map of bright areas, used for the reddish glow around lights.
        val cell = max(1, short / 40)
        val gw = width / cell + 2
        val gh = height / cell + 2
        val glow = FloatArray(gw * gh) { i ->
            val p = at(i % gw * cell, i / gw * cell)
            max(0, ((p shr 16 and 255) + (p shr 8 and 255) + (p and 255)) / 3 - 180) / 75f
        }
        val leftLeak = random.nextBoolean()
        val leak = 0.5f + random.nextFloat() * 0.5f
        val out = IntArray(src.size)
        for (y in 0 until height) for (x in 0 until width) {
            val i = y * width + x
            val u = x.toFloat() / width - 0.5f
            val v = y.toFloat() / height - 0.5f
            val edge = u * u + v * v
            // Blur grows towards the corners; red and blue drift apart like in a cheap lens.
            val k = unit + (edge * 6 * unit).toInt()
            val sx = (u * short * 0.012f).toInt()
            val sy = (v * short * 0.012f).toInt()
            val a = at(x - k, y)
            val b = at(x + k, y)
            val c = at(x, y - k)
            val d = at(x, y + k)
            val m = src[i]
            fun soft(shift: Int, center: Int) =
                ((a shr shift and 255) + (b shr shift and 255) + (c shr shift and 255) +
                    (d shr shift and 255) + (center shr shift and 255) * 2) / 6f
            var r = soft(16, at(x + sx, y + sy))
            var g = soft(8, m)
            var bl = soft(0, at(x - sx, y - sy))

            val fx = x.toFloat() / cell
            val fy = y.toFloat() / cell
            val j = fy.toInt() * gw + fx.toInt()
            val tx = fx - fx.toInt()
            val ty = fy - fy.toInt()
            val h = (glow[j] * (1 - tx) + glow[j + 1] * tx) * (1 - ty) +
                (glow[j + gw] * (1 - tx) + glow[j + gw + 1] * tx) * ty
            r += 55 * h
            g += 18 * h

            val luma = 0.3f * r + 0.59f * g + 0.11f * bl
            val light = (luma / 255f).coerceIn(0f, 1f)
            val dark = 1 - light
            fun film(value: Float): Float {
                val t = ((luma + (value - luma) * 1.15f) / 255f).coerceIn(0f, 1f)
                // Contrasty middle, lifted blacks, soft whites.
                return 28 + (t + (t * t * (3 - 2 * t) - t) * 0.7f) * 215
            }
            r = film(r) + 24 * light - 10 * dark
            g = film(g) + 8 * light + 12 * dark
            bl = film(bl) - 30 * light + 10 * dark

            val side = if (leftLeak) u + 0.5f else 0.5f - u
            val l = max(0f, 1 - side / 0.35f).let { it * it } * leak * (1 - v * v)
            r += (255 - r) * l * 0.85f
            g += (255 - g) * l * 0.35f

            val shade = max(0.25f, 1 - 1.1f * edge * (0.5f + edge))
            var grain = noise(x / unit, y / unit) * 0.22f * (1 - 0.5f * light)
            val dust = noise(x / (unit * 3) + 9973, y / (unit * 3))
            if (dust == 127 && noise(x / (unit * 3), y / (unit * 3) + 7919) > 100) grain += 120f

            val dx = max(max(border + radius - x, x - (width - 1 - border - radius)), 0f)
            val dy = max(max(border + radius - y, y - (height - 1 - border - radius)), 0f)
            val framed = x < border || y < border || x > width - 1 - border || y > height - 1 - border ||
                dx * dx + dy * dy > radius * radius
            fun px(value: Float) = (value * shade + grain).toInt().coerceIn(0, 255)
            out[i] = if (framed) 0xFF0B0908.toInt()
                else (0xFF shl 24) or (px(r) shl 16) or (px(g) shl 8) or px(bl)
        }
        return out
    }
}

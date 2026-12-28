package pl.shotfinder.app.framing

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Rectangle in 0..1 coordinates (no Android dependencies, so it can be tested on a computer). */
data class Area(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val cx get() = (left + right) / 2
    val cy get() = (top + bottom) / 2
    val area get() = max(0f, width) * max(0f, height)

    fun common(o: Area) =
        max(0f, min(right, o.right) - max(left, o.left)) * max(0f, min(bottom, o.bottom) - max(top, o.top))

    fun iou(o: Area) = common(o).let { it / (area + o.area - it) }
}

data class Subject(val area: Area, val label: String?)

/** A shot proposal. [scale] is the shot side relative to the current image, so the needed zoom-in is 1/scale. */
data class Shot(val area: Area, val scale: Float, val score: Float, val reason: String, val variant: Boolean = false)

/** [shots] best first; the list is empty only when a person is cut off or there is no zoom headroom. */
data class Composition(val shots: List<Shot>, val tip: String?, val focus: Pair<Float, Float>? = null)

/**
 * Finds the best shot inside the image. Composition rules pick the candidates,
 * and a neural network ([aesthetics], score about 1..10) decides between them.
 */
class ShotComposer(private val aesthetics: ((Area) -> Float)?) {

    /** [pixels] is a small ARGB image, [minScale] limits the zoom-in. */
    fun compose(pixels: IntArray, width: Int, height: Int, subjects: List<Subject>, minScale: Float): Composition {
        val scene = Scene(pixels, width, height)
        val main = mainSubject(subjects)
        val full = Area(0f, 0f, 1f, 1f)
        // A plain sofa or wall: nothing to frame, so we do not invent anything.
        if (!scene.hasContent(full)) return Composition(emptyList(), "I see no subject here. Point the camera elsewhere")
        val candidates = ArrayList<Pair<Area, Float>>()
        for (scale in SCALES) {
            if (scale < minScale - 0.001f) continue
            val free = 1f - scale
            for (iy in 0..STEPS) for (ix in 0..STEPS) {
                val x = free * ix / STEPS
                val y = free * iy / STEPS
                val area = Area(x, y, x + scale, y + scale)
                if (!scene.hasContent(area)) continue
                candidates += area to rules(area, scene, main, subjects)
            }
        }
        // The network gets the best shots that also differ from each other.
        val picked = distinct(candidates.sortedByDescending { it.second }, AI_CANDIDATES, 0.8f)
        val aiFull = aesthetics?.invoke(full) ?: 0f
        val fullScore = rules(full, scene, main, subjects)
        val scored = picked.map { (area, rule) ->
            area to rule + if (aesthetics != null) AI_WEIGHT * (aesthetics.invoke(area) - aiFull) else 0f
        }.sortedByDescending { it.second }

        val cut = main != null && isPerson(main) && (main.area.left < 0.01f || main.area.right > 0.99f || main.area.top < 0.01f)
        var best = distinct(scored.filter { it.second > fullScore + MIN_GAIN }, 3, 0.55f)
        // Nothing clearly better: still show variants, but only ones that actually change something.
        val variants = best.isEmpty() && !cut
        if (variants) best = distinct(scored.filter { it.first.width <= MAX_VARIANT }, 3, 0.55f)
        val shots = best.map { (area, score) ->
            val why = reason(area, scene, main)
            Shot(area, area.width, score, if (variants) "Variant: ${why.replaceFirstChar { it.lowercase() }}" else why, variants)
        }
        return Composition(shots, if (cut) "The person is cut off: zoom out or step back" else null, main?.let { focus(it) })
    }

    private fun distinct(sorted: List<Pair<Area, Float>>, count: Int, maxIou: Float): List<Pair<Area, Float>> {
        val out = ArrayList<Pair<Area, Float>>()
        for (c in sorted) {
            if (out.none { it.first.iou(c.first) > maxIou }) out += c
            if (out.size == count) break
        }
        return out
    }

    private fun rules(c: Area, scene: Scene, main: Subject?, subjects: List<Subject>): Float {
        val scale = c.width
        var score = -0.9f * max(0f, 0.55f - scale)
        // Important content inside, calm edges.
        score += 0.6f * scene.kept(c) - 0.5f * scene.border(c)
        if (main != null) {
            var others = 0f
            for (s in subjects) {
                val inside = s.area.common(c) / max(1e-6f, s.area.area)
                val weight = if (s === main) 1.4f else 0.35f
                val portraitCrop = isPerson(s) && s.area.top >= c.top && s.area.left >= c.left && s.area.right <= c.right &&
                    s.area.bottom > c.bottom && inside > 0.45f
                val penalty = if (portraitCrop) 0.1f else weight * min(1f, 2.5f * if (s === main) 1f - inside else min(inside, 1f - inside))
                if (s === main) score -= penalty else others += penalty
            }
            // Indoors there are many objects, so together they must not block every shot.
            score -= min(others, 0.5f)
            val share = main.area.common(c) / c.area
            score += 0.45f * band(share, 0.10f, 0.45f)
            score += 0.55f * placement(focus(main), c)
            val head = (main.area.top - c.top) / scale
            if (head < 0.04f && main.area.top > 0.02f) score -= 0.25f
        } else {
            score += 0.45f * placement(scene.focusIn(c), c)
        }
        scene.horizon?.let { y ->
            val at = (y - c.top) / scale
            score += scene.horizonStrength * when {
                at < 0.08f || at > 0.92f -> -0.25f
                else -> 0.45f * bump(min(abs(at - 1 / 3f), abs(at - 2 / 3f)), 0.07f) - 0.1f * bump(at - 0.5f, 0.05f)
            }
        }
        return score
    }

    private fun reason(c: Area, scene: Scene, main: Subject?): String {
        val horizon = scene.horizon?.let { (it - c.top) / c.width }
        if (main != null) {
            val (x, _) = focus(main)
            val name = main.label?.replaceFirstChar { it.uppercase() } ?: "Main subject"
            val at = (x - c.left) / c.width
            return if (abs(at - 0.5f) < 0.1f) "$name at the center of attention" else "$name on a strong point of the frame"
        }
        if (horizon != null && scene.horizonStrength > 0.8f && min(abs(horizon - 1 / 3f), abs(horizon - 2 / 3f)) < 0.08f) {
            return if (horizon > 0.5f) "More sky, low horizon" else "More foreground, high horizon"
        }
        return if (c.width < 0.6f) "An interesting part of the scene" else "Calmer edges, stronger subject"
    }

    companion object {
        private val SCALES = floatArrayOf(1f, 0.9f, 0.8f, 0.71f, 0.63f, 0.56f, 0.5f, 0.42f, 0.35f)
        private const val STEPS = 8
        const val AI_CANDIDATES = 24
        private const val AI_WEIGHT = 0.7f
        private const val MIN_GAIN = 0.12f
        private const val MAX_VARIANT = 0.81f

        /** The most important object in the image; focus and metering go to it too. */
        fun mainSubject(subjects: List<Subject>) =
            subjects.filter { it.area.area > 0.004f }.maxByOrNull { importance(it) }

        private fun importance(s: Subject): Float {
            val kind = when (s.label) {
                "person" -> 2f
                "dog", "cat", "bird", "horse" -> 1.8f
                null -> 0.6f
                else -> 1f
            }
            val centered = 1f - 0.5f * hypot(s.area.cx - 0.5f, s.area.cy - 0.5f)
            return kind * sqrt(s.area.area) * centered
        }
    }

    private fun isPerson(s: Subject) = s.label == "person"

    /** For a person the head matters, not the middle of the body. */
    private fun focus(s: Subject) =
        s.area.cx to if (isPerson(s)) s.area.top + 0.2f * s.area.height else s.area.cy

    private fun placement(p: Pair<Float, Float>, c: Area): Float {
        val x = (p.first - c.left) / c.width
        val y = (p.second - c.top) / c.height
        val dx = min(abs(x - 1 / 3f), abs(x - 2 / 3f))
        val dy = min(abs(y - 1 / 3f), abs(y - 2 / 3f))
        val thirds = bump(hypot(dx, dy), 0.12f)
        val centered = 0.8f * bump(x - 0.5f, 0.06f) * bump(y - 0.45f, 0.14f)
        return max(thirds, centered)
    }

    private fun bump(d: Float, sigma: Float) = exp(-d * d / (2 * sigma * sigma))
    private fun band(v: Float, lo: Float, hi: Float) =
        if (v < lo) v / lo else if (v > hi) max(0f, 1f - (v - hi) / (1f - hi)) else 1f
}

/** Simple image analysis: attention map (color contrast with the surroundings) and horizon line. */
internal class Scene(pixels: IntArray, private val w: Int, private val h: Int) {
    private val sum: DoubleArray
    private val sumX: DoubleArray
    private val sumY: DoubleArray
    private val standout: DoubleArray
    var horizon: Float? = null
        private set
    var horizonStrength = 0f
        private set

    init {
        val n = w * h
        val channels = Array(3) { FloatArray(n) }
        for (i in 0 until n) {
            val r = pixels[i] shr 16 and 255
            val g = pixels[i] shr 8 and 255
            val b = pixels[i] and 255
            channels[0][i] = 0.3f * r + 0.59f * g + 0.11f * b
            channels[1][i] = (r - g).toFloat()
            channels[2][i] = 0.5f * (r + g) - b
        }
        val attention = FloatArray(n)
        for (c in channels) {
            val table = integral(c) { _, v -> v.toDouble() }
            for (y in 0 until h) for (x in 0 until w) {
                val near = mean(table, x, y, max(1, w / 60))
                for (radius in intArrayOf(w / 8, w / 4)) {
                    attention[y * w + x] += abs(near - mean(table, x, y, radius)).toFloat()
                }
            }
        }
        standout = integral(attention) { _, v -> if (v > STANDOUT) 1.0 else 0.0 }
        // Below-average background does not draw the eye.
        val average = attention.average().toFloat()
        for (i in 0 until n) attention[i] = max(0f, attention[i] - average)
        sum = integral(attention) { _, v -> v.toDouble() }
        sumX = integral(attention) { i, v -> v.toDouble() * (i % w) }
        sumY = integral(attention) { i, v -> v.toDouble() * (i / w) }
        findHorizon(channels)
    }

    /** Horizon: the row where most columns change color in the same direction. */
    private fun findHorizon(channels: Array<FloatArray>) {
        val gap = max(2, h / 24)
        val tables = channels.map { c -> integral(c) { _, v -> v.toDouble() } }
        val blocks = 12
        var best = 0f
        var bestY = 0
        for (y in h / 6 until h * 5 / 6) {
            for (t in tables) {
                var total = 0.0
                var signs = 0
                for (b in 0 until blocks) {
                    val x0 = b * w / blocks
                    val x1 = (b + 1) * w / blocks
                    val d = box(t, x0, y, x1, y + gap) / ((x1 - x0) * gap) - box(t, x0, y - gap, x1, y) / ((x1 - x0) * gap)
                    total += d.coerceIn(-60.0, 60.0)
                    signs += if (d > 4) 1 else if (d < -4) -1 else 0
                }
                val agree = abs(signs) / blocks.toFloat()
                val strength = if (agree > 0.7f) (abs(total) / blocks).toFloat() * agree else 0f
                if (strength > best) { best = strength; bestY = y }
            }
        }
        if (best > 14f) {
            horizon = bestY / h.toFloat()
            horizonStrength = min(1f, best / 30f)
        }
    }

    /** Whether anything in this area clearly stands out (noise, soft shadows and folds do not count). */
    fun hasContent(a: Area) = inArea(standout, a) > MIN_CONTENT * a.area * w * h

    /** How much important content remains, corrected for the fact that a bigger shot always holds more. */
    fun kept(c: Area): Float {
        val share = (inArea(sum, c) / max(1e-6, sum.last())).toFloat()
        return (share - 0.5f * c.area).coerceIn(0f, 1f)
    }

    /** Average "attention" on the shot edge relative to the inside (0 = calm edge). */
    fun border(c: Area): Float {
        val m = 0.06f * c.width
        val inner = Area(c.left + m, c.top + m, c.right - m, c.bottom - m)
        val all = inArea(sum, c)
        val edge = (all - inArea(sum, inner)) / (c.area - inner.area)
        return (edge / max(1e-6, all / c.area)).toFloat().coerceIn(0f, 2f)
    }

    fun focusIn(c: Area): Pair<Float, Float> {
        val all = inArea(sum, c)
        if (all < 1e-3) return c.cx to c.cy
        return (inArea(sumX, c) / all / w).toFloat() to (inArea(sumY, c) / all / h).toFloat()
    }

    private companion object {
        /** Threshold and minimum pixel share, tuned on plain surfaces and ordinary photos. */
        const val STANDOUT = 45f
        const val MIN_CONTENT = 0.005f
    }

    private inline fun integral(v: FloatArray, value: (Int, Float) -> Double): DoubleArray {
        val out = DoubleArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var row = 0.0
            for (x in 0 until w) {
                row += value(y * w + x, v[y * w + x])
                out[(y + 1) * (w + 1) + x + 1] = out[y * (w + 1) + x + 1] + row
            }
        }
        return out
    }

    private fun box(t: DoubleArray, x0: Int, y0: Int, x1: Int, y1: Int) =
        t[y1 * (w + 1) + x1] - t[y0 * (w + 1) + x1] - t[y1 * (w + 1) + x0] + t[y0 * (w + 1) + x0]

    private fun mean(t: DoubleArray, x: Int, y: Int, r: Int): Double {
        val x0 = max(0, x - r); val x1 = min(w, x + r + 1)
        val y0 = max(0, y - r); val y1 = min(h, y + r + 1)
        return box(t, x0, y0, x1, y1) / ((x1 - x0) * (y1 - y0))
    }

    private fun inArea(t: DoubleArray, a: Area) = box(
        t, (a.left * w).toInt().coerceIn(0, w), (a.top * h).toInt().coerceIn(0, h),
        (a.right * w + 0.5f).toInt().coerceIn(0, w), (a.bottom * h + 0.5f).toInt().coerceIn(0, h)
    )
}

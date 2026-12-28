package pl.shotfinder.app.framing

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Rear camera in a portrait preview. [tanX] and [tanY] are tangents of half the field of view at 1x zoom.
 * Phone axes as in Android: x right, y up, z from the screen towards the user (the camera looks along -z).
 * Pose is a 3x3 "phone -> world" matrix from SensorManager.getRotationMatrixFromVector.
 */
class Lens(val tanX: Float, private val tanY: Float) {

    /** World direction for a preview point (0..1, y down). */
    fun toWorld(x: Float, y: Float, zoom: Float, pose: FloatArray): FloatArray {
        val dx = (2 * x - 1) * tanX / zoom
        val dy = (1 - 2 * y) * tanY / zoom
        val n = sqrt(dx * dx + dy * dy + 1)
        return FloatArray(3) { (pose[3 * it] * dx + pose[3 * it + 1] * dy - pose[3 * it + 2]) / n }
    }

    /** Preview point for a world direction, or null when it is behind the camera. */
    fun toScreen(dir: FloatArray, zoom: Float, pose: FloatArray): Pair<Float, Float>? {
        val d = FloatArray(3) { pose[it] * dir[0] + pose[3 + it] * dir[1] + pose[6 + it] * dir[2] }
        if (d[2] > -0.15f) return null
        return (d[0] / -d[2] * zoom / tanX + 1) / 2 to (1 - d[1] / -d[2] * zoom / tanY) / 2
    }

    companion object {
        /** From focal length and sensor size (mm), after cropping to 4:3. */
        fun of(focal: Float, sensorWidth: Float, sensorHeight: Float): Lens {
            var long = max(sensorWidth, sensorHeight)
            var short = minOf(sensorWidth, sensorHeight)
            if (long / short > 4 / 3f) long = short * 4 / 3f else short = long * 3 / 4f
            return Lens(short / 2 / focal, long / 2 / focal)
        }

        /** A typical phone main camera (about 26 mm). */
        val TYPICAL = Lens(0.52f, 0.69f)
    }
}

/** A shot anchored in the world: corners and center as directions, plus the target zoom. */
class Target(val corners: List<FloatArray>, val center: FloatArray, val zoom: Float, val reason: String, val focus: FloatArray? = null)

/** What to show on screen. [corners] and [center] are in 0..1 preview coordinates. */
data class Guidance(
    val corners: List<Pair<Float, Float>>?, val dx: Float, val dy: Float,
    val centered: Boolean, val aligned: Boolean, val hint: String
)

fun anchor(area: Area, scale: Float, reason: String, lens: Lens, zoom: Float, pose: FloatArray, focus: Pair<Float, Float>? = null) = Target(
    listOf(area.left to area.top, area.right to area.top, area.right to area.bottom, area.left to area.bottom)
        .map { (x, y) -> lens.toWorld(x, y, zoom, pose) },
    lens.toWorld(area.cx, area.cy, zoom, pose), zoom / scale, reason,
    focus?.let { (x, y) -> lens.toWorld(x, y, zoom, pose) }
)

/** Guidance to the target; "left" means left also when the phone is held sideways. */
fun guide(target: Target, lens: Lens, zoom: Float, pose: FloatArray, wasAligned: Boolean): Guidance {
    val at = lens.toScreen(target.center, zoom, pose)
        ?: return Guidance(null, 0f, 0f, false, false, "Turn back towards the shot")
    val corners = target.corners.map { lens.toScreen(it, zoom, pose) }
    val dx = at.first - 0.5f
    val dy = at.second - 0.5f
    // Error measured as it will look after the target zoom.
    val error = hypot(dx, dy) * target.zoom / zoom
    val centered = error < if (wasAligned) 0.12f else 0.08f
    val zoomOk = abs(zoom / target.zoom - 1) < 0.05f
    val (sx, sy) = when (quadrant(pose)) {
        90 -> dy to -dx
        180 -> -dx to -dy
        -90 -> -dy to dx
        else -> dx to dy
    }
    val hint = when {
        centered && zoomOk -> "Perfect, take the photo!"
        centered -> if (zoom < target.zoom) "Zoom in" else "Zoom out"
        else -> {
            val horizontal = if (sx > 0) "right" else "left"
            val vertical = if (sy > 0) "down" else "up"
            "Aim " + when {
                abs(sx) > 2 * abs(sy) -> horizontal
                abs(sy) > 2 * abs(sx) -> vertical
                else -> "$horizontal and $vertical"
            }
        }
    }
    return Guidance(corners.filterNotNull().takeIf { it.size == 4 }, dx, dy, centered, centered && zoomOk, hint)
}

/** Angle between the view directions of two poses, in radians. */
fun viewAngle(a: FloatArray, b: FloatArray) =
    acos((a[2] * b[2] + a[5] * b[5] + a[8] * b[8]).coerceIn(-1f, 1f))

/** Phone rotation in degrees: 0 = upright, 90 = right side up, -90 = left side up; null when lying flat. */
fun roll(pose: FloatArray): Float? {
    val x = pose[6]
    val y = pose[7]
    return if (hypot(x, y) < 0.5f) null else Math.toDegrees(atan2(x, y).toDouble()).toFloat()
}

/** [roll] rounded to 0, 90, 180 or -90. */
fun quadrant(pose: FloatArray): Int {
    val q = Math.round((roll(pose) ?: 0f) / 90) * 90
    return if (q == -180) 180 else q
}

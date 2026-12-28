package pl.shotfinder.app.framing

/** Light metering: share of blown-out pixels, share of those the next brightening would blow out ([near]), and typical brightness (0..255) of the subject or the whole image. */
class Light(val clipped: Float, val near: Float, val level: Int, val onSubject: Boolean)

fun measureLight(pixels: IntArray, width: Int, height: Int, subject: Area?): Light {
    val all = IntArray(256)
    val inside = IntArray(256)
    var count = 0
    for (i in pixels.indices) {
        val p = pixels[i]
        val luma = (77 * (p shr 16 and 255) + 150 * (p shr 8 and 255) + 29 * (p and 255)) shr 8
        all[luma]++
        if (subject != null) {
            val x = (i % width + 0.5f) / width
            val y = (i / width + 0.5f) / height
            if (x in subject.left..subject.right && y in subject.top..subject.bottom) {
                inside[luma]++
                count++
            }
        }
    }
    val onSubject = count >= pixels.size / 100
    fun share(from: Int) = (from..255).sumOf { all[it] } / pixels.size.toFloat()
    return Light(share(250), share(210), median(if (onSubject) inside else all), onSubject)
}

private fun median(histogram: IntArray): Int {
    val half = histogram.sum() / 2
    var sum = 0
    for (i in histogram.indices) {
        sum += histogram[i]
        if (sum > half) return i
    }
    return 255
}

/**
 * Next exposure correction in EV. It changes in small steps, and the brightening and darkening
 * thresholds are far apart so the image does not pulse.
 */
fun nextExposure(ev: Float, light: Light): Float {
    val step = 1 / 3f
    val brightest = if (light.onSubject) 1.35f else 0.7f
    val change = when {
        // Backlit subject: more important than a blown-out background.
        light.onSubject && light.level < 75 -> if (light.clipped < 0.55f) step else 0f
        light.clipped > 0.05f && light.level > 90 -> -step
        !light.onSubject && light.clipped > 0.05f -> -step
        !light.onSubject && light.level < 50 && light.near < 0.03f -> step
        ev > 0.1f && light.level > 140 -> -step
        ev < -0.1f && light.near < 0.03f && light.level < 115 -> step
        else -> 0f
    }
    return (ev + change).coerceIn(-1.35f, brightest)
}

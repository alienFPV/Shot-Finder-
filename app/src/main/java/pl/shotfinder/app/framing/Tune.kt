package pl.shotfinder.app.framing

/** The user's own filter, light leaks and the Polaroid caption. Sliders run 0..1, warmth and contrast -1..1. */
data class Tune(
    val name: String = "My look",
    val warmth: Float = 0f,
    val contrast: Float = 0f,
    val grain: Float = 0f,
    val vignette: Float = 0f,
    val leaks: Float = 0f,
    val caption: String = ""
) {
    fun matrix(): FloatArray {
        val k = 1f + .5f * contrast
        val o = 128f * (1f - k)
        return floatArrayOf(k * (1f + .2f * warmth),0f,0f,0f,o, 0f,k,0f,0f,o, 0f,0f,k * (1f - .2f * warmth),0f,o, 0f,0f,0f,1f,0f)
    }
}

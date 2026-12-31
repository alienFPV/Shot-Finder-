package pl.shotfinder.app.framing

/** Colour looks. The same matrix drives the preview and the saved photo. */
enum class Look(val label: String, private val m: FloatArray) {
    NONE("Original", floatArrayOf(1f,0f,0f,0f,0f, 0f,1f,0f,0f,0f, 0f,0f,1f,0f,0f, 0f,0f,0f,1f,0f)),
    RETRO("Retro", floatArrayOf(1.15f,.05f,-.1f,0f,22f, 0f,1.05f,0f,0f,16f, 0f,.1f,.75f,0f,24f, 0f,0f,0f,1f,0f)),
    NOIR("Noir", floatArrayOf(.245f,.822f,.083f,0f,-16f, .245f,.822f,.083f,0f,-16f, .245f,.822f,.083f,0f,-16f, 0f,0f,0f,1f,0f)),
    GOLDEN("Golden", floatArrayOf(1.14f,0f,0f,0f,10f, 0f,1.04f,0f,0f,4f, 0f,0f,.82f,0f,-4f, 0f,0f,0f,1f,0f)),
    ICE("Ice", floatArrayOf(.88f,0f,0f,0f,-4f, 0f,1.02f,0f,0f,2f, 0f,0f,1.18f,0f,10f, 0f,0f,0f,1f,0f)),
    VIVID("Vivid", floatArrayOf(1.315f,-.286f,-.029f,0f,0f, -.085f,1.114f,-.029f,0f,0f, -.085f,-.286f,1.371f,0f,0f, 0f,0f,0f,1f,0f)),
    SEPIA("Sepia", floatArrayOf(.393f,.769f,.189f,0f,0f, .349f,.686f,.168f,0f,0f, .272f,.534f,.131f,0f,0f, 0f,0f,0f,1f,0f)),
    FADE("Fade", floatArrayOf(.8f,.08f,.04f,0f,30f, .04f,.8f,.04f,0f,30f, .04f,.08f,.8f,0f,38f, 0f,0f,0f,1f,0f)),
    CINEMA("Cinema", floatArrayOf(1.18f,-.05f,-.05f,0f,0f, 0f,1.02f,0f,0f,0f, -.08f,.1f,1.02f,0f,8f, 0f,0f,0f,1f,0f)),
    NEON("Neon", floatArrayOf(1.25f,0f,.1f,0f,0f, -.1f,.95f,0f,0f,0f, .1f,0f,1.35f,0f,12f, 0f,0f,0f,1f,0f)),
    CUSTOM("My look", Tune().matrix());

    fun matrix(strength: Float, tune: Tune = Tune()) = (if (this == CUSTOM) tune.matrix() else m).let { m -> FloatArray(20) { i ->
        val same = if (i % 6 == 0) 1f else 0f
        same + (m[i] - same) * strength
    } }
}

/** Frames drawn over the photo; sizes are fractions of the shorter side. */
enum class Frame(val label: String, val side: Float, val bottom: Float, val radius: Float, val color: Int) {
    ROUNDED("Rounded", FRAME_BORDER, FRAME_BORDER, FRAME_RADIUS, FRAME_COLOR),
    POLAROID("Polaroid", .05f, .17f, .012f, 0xFFF4EFE4.toInt()),
    NONE("No frame", 0f, 0f, 0f, 0)
}

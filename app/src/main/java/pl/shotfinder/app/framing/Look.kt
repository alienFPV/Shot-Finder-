package pl.shotfinder.app.framing

/** Colour looks. The same matrix drives the preview and the saved photo. */
enum class Look(val label: String, private val m: FloatArray) {
    NONE("Original", floatArrayOf(1f,0f,0f,0f,0f, 0f,1f,0f,0f,0f, 0f,0f,1f,0f,0f, 0f,0f,0f,1f,0f)),
    RETRO("Retro", floatArrayOf(1.15f,.05f,-.1f,0f,22f, 0f,1.05f,0f,0f,16f, 0f,.1f,.75f,0f,24f, 0f,0f,0f,1f,0f)),
    NOIR("Noir", floatArrayOf(.245f,.822f,.083f,0f,-16f, .245f,.822f,.083f,0f,-16f, .245f,.822f,.083f,0f,-16f, 0f,0f,0f,1f,0f)),
    GOLDEN("Golden", floatArrayOf(1.14f,0f,0f,0f,10f, 0f,1.04f,0f,0f,4f, 0f,0f,.82f,0f,-4f, 0f,0f,0f,1f,0f)),
    ICE("Ice", floatArrayOf(.88f,0f,0f,0f,-4f, 0f,1.02f,0f,0f,2f, 0f,0f,1.18f,0f,10f, 0f,0f,0f,1f,0f)),
    VIVID("Vivid", floatArrayOf(1.315f,-.286f,-.029f,0f,0f, -.085f,1.114f,-.029f,0f,0f, -.085f,-.286f,1.371f,0f,0f, 0f,0f,0f,1f,0f));

    fun matrix(strength: Float) = FloatArray(20) { i ->
        val same = if (i % 6 == 0) 1f else 0f
        same + (m[i] - same) * strength
    }
}

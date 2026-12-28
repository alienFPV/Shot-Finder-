package pl.shotfinder.app.analysis

import android.content.Context
import android.graphics.Bitmap
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.tensorflow.lite.Interpreter
import pl.shotfinder.app.framing.Area

/** NIMA (MobileNet, idealo weights, Apache 2.0): predicted aesthetic score of a photo, about 1..10. Works offline. */
class AestheticModel(context: Context) : AutoCloseable {
    private val interpreter: Interpreter
    private val input = ByteBuffer.allocateDirect(SIZE * SIZE * 3 * 4).order(ByteOrder.nativeOrder())
    private val output = Array(1) { FloatArray(1) }
    private val pixels = IntArray(SIZE * SIZE)

    init {
        val bytes = context.assets.open("aesthetic.tflite").use { it.readBytes() }
        val model = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        model.put(bytes)
        model.rewind()
        interpreter = Interpreter(model, Interpreter.Options().setNumThreads(4))
    }

    fun rate(bitmap: Bitmap, area: Area): Float {
        val x = (area.left * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
        val y = (area.top * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
        val w = (area.width * bitmap.width).toInt().coerceIn(1, bitmap.width - x)
        val h = (area.height * bitmap.height).toInt().coerceIn(1, bitmap.height - y)
        val crop = Bitmap.createBitmap(bitmap, x, y, w, h)
        Bitmap.createScaledBitmap(crop, SIZE, SIZE, true).getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        input.rewind()
        for (p in pixels) {
            input.putFloat((p shr 16 and 255) / 127.5f - 1f)
            input.putFloat((p shr 8 and 255) / 127.5f - 1f)
            input.putFloat((p and 255) / 127.5f - 1f)
        }
        input.rewind()
        interpreter.run(input, output)
        return output[0][0]
    }

    override fun close() = interpreter.close()

    private companion object {
        const val SIZE = 224
    }
}

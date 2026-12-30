package pl.shotfinder.app.camera

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Typeface
import android.graphics.Paint
import android.graphics.Path
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.MediaStore
import pl.shotfinder.app.framing.FRAME_BORDER
import pl.shotfinder.app.framing.FRAME_COLOR
import pl.shotfinder.app.framing.FRAME_RADIUS
import pl.shotfinder.app.framing.Look
import pl.shotfinder.app.framing.Retro
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Saves a framed copy of [source] next to the original, with the chosen look and date. Call off the main thread. */
fun saveStyled(context: Context, source: Uri, look: Look, strength: Float, stamp: Boolean): Uri {
    val retro = if (look == Look.RETRO) strength else 0f
    val resolver = context.contentResolver
    // The retro look is computed pixel by pixel, so it gets a smaller image.
    val limit = if (retro > 0f) 2000 else 4096
    // ImageDecoder applies the EXIF rotation. The long side is capped to save memory.
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, source)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.isMutableRequired = true
        val long = maxOf(info.size.width, info.size.height)
        if (long > limit) decoder.setTargetSize(info.size.width * limit / long, info.size.height * limit / long)
    }
    if (retro > 0f) {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        bitmap.setPixels(Retro(w, h).apply(pixels, retro), 0, w, 0, 0, w, h)
    }
    val styled = if (look == Look.NONE || look == Look.RETRO) bitmap else
        Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawBitmap(bitmap, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(look.matrix(strength)) })
            bitmap.recycle()
        }
    drawFrame(styled)
    if (stamp) drawDate(styled)
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, "SF2_" + look.name + "_" + System.currentTimeMillis())
        put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
        put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/ShotFinder")
    }
    val target = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
    try {
        checkNotNull(resolver.openOutputStream(target)).use { check(styled.compress(Bitmap.CompressFormat.JPEG, 94, it)) }
    } catch (e: Exception) {
        resolver.delete(target, null, null)
        throw e
    } finally {
        styled.recycle()
    }
    return target
}

private fun drawFrame(bitmap: Bitmap) {
    val w = bitmap.width.toFloat()
    val h = bitmap.height.toFloat()
    val border = minOf(w, h) * FRAME_BORDER
    val radius = minOf(w, h) * FRAME_RADIUS
    val path = Path().apply {
        fillType = Path.FillType.EVEN_ODD
        addRect(0f, 0f, w, h, Path.Direction.CW)
        addRoundRect(border, border, w - border, h - border, radius, radius, Path.Direction.CW)
    }
    Canvas(bitmap).drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = FRAME_COLOR })
}

/** Orange date in the corner, like on old compact cameras. */
private fun drawDate(bitmap: Bitmap) {
    val short = minOf(bitmap.width, bitmap.height)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFF9A2E.toInt()
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textSize = short * 0.04f
        textAlign = Paint.Align.RIGHT
        setShadowLayer(short * 0.006f, 0f, 0f, 0xCCFF5A00.toInt())
    }
    val text = SimpleDateFormat("''yy MM dd", Locale.US).format(Date())
    Canvas(bitmap).drawText(text, bitmap.width - short * 0.09f, bitmap.height - short * 0.08f, paint)
}

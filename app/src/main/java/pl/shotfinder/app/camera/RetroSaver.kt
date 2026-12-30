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
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import pl.shotfinder.app.framing.Frame
import pl.shotfinder.app.framing.Look
import pl.shotfinder.app.framing.Retro
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Saves a framed copy of [source] next to the original, with the chosen look and date. Call off the main thread. */
fun saveStyled(context: Context, source: Uri, look: Look, strength: Float, stamp: Boolean, frame: Frame, second: Uri?): Uri {
    val retro = if (look == Look.RETRO) strength else 0f
    val resolver = context.contentResolver
    // The retro look is computed pixel by pixel, so it gets a smaller image.
    val limit = if (retro > 0f) 2000 else 4096
    // ImageDecoder applies the EXIF rotation. The long side is capped to save memory.
    fun decode(uri: Uri) = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.isMutableRequired = true
        val long = maxOf(info.size.width, info.size.height)
        if (long > limit) decoder.setTargetSize(info.size.width * limit / long, info.size.height * limit / long)
    }
    val bitmap = decode(source)
    if (second != null) {
        // Double exposure: the earlier shot, centre-cropped, screened over this one.
        val other = decode(second)
        val scale = maxOf(bitmap.width.toFloat() / other.width, bitmap.height.toFloat() / other.height)
        val w = (bitmap.width / scale).toInt()
        val h = (bitmap.height / scale).toInt()
        val x = (other.width - w) / 2
        val y = (other.height - h) / 2
        Canvas(bitmap).drawBitmap(other, Rect(x, y, x + w, y + h), Rect(0, 0, bitmap.width, bitmap.height),
            Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN); alpha = 210 })
        other.recycle()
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
    drawFrame(styled, frame)
    if (stamp) drawDate(styled)
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, "RS_" + look.name + "_" + System.currentTimeMillis())
        put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
        put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/RetroShot")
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

private fun drawFrame(bitmap: Bitmap, frame: Frame) {
    if (frame == Frame.NONE) return
    val w = bitmap.width.toFloat()
    val h = bitmap.height.toFloat()
    val short = minOf(w, h)
    val side = short * frame.side
    val path = Path().apply {
        fillType = Path.FillType.EVEN_ODD
        addRect(0f, 0f, w, h, Path.Direction.CW)
        addRoundRect(side, side, w - side, h - short * frame.bottom, short * frame.radius, short * frame.radius, Path.Direction.CW)
    }
    Canvas(bitmap).drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = frame.color })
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

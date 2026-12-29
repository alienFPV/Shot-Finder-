package pl.shotfinder.app.camera

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.MediaStore
import pl.shotfinder.app.framing.FRAME_BORDER
import pl.shotfinder.app.framing.FRAME_COLOR
import pl.shotfinder.app.framing.FRAME_RADIUS
import pl.shotfinder.app.framing.Retro

/** Saves a framed copy of [source] next to the original, with the retro look when [retro] > 0. Call off the main thread. */
fun saveStyled(context: Context, source: Uri, retro: Float): Uri {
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
    drawFrame(bitmap)
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, (if (retro > 0f) "SF_retro_" else "SF_frame_") + System.currentTimeMillis())
        put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
        put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/ShotFinder")
    }
    val target = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
    try {
        checkNotNull(resolver.openOutputStream(target)).use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 94, it)) }
    } catch (e: Exception) {
        resolver.delete(target, null, null)
        throw e
    } finally {
        bitmap.recycle()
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

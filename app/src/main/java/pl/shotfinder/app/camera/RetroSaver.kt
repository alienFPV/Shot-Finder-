package pl.shotfinder.app.camera

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.MediaStore
import pl.shotfinder.app.framing.Retro

/** Saves a retro copy of [source] next to the original. Call off the main thread. */
fun saveRetro(context: Context, source: Uri): Uri {
    val resolver = context.contentResolver
    // ImageDecoder applies the EXIF rotation. The long side is capped to save memory.
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, source)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.isMutableRequired = true
        val long = maxOf(info.size.width, info.size.height)
        if (long > 3000) decoder.setTargetSize(info.size.width * 3000 / long, info.size.height * 3000 / long)
    }
    val retro = Retro(bitmap.width, bitmap.height)
    var top = 0
    while (top < bitmap.height) {
        val rows = minOf(64, bitmap.height - top)
        val pixels = IntArray(bitmap.width * rows)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, top, bitmap.width, rows)
        retro.apply(pixels, top)
        bitmap.setPixels(pixels, 0, bitmap.width, 0, top, bitmap.width, rows)
        top += rows
    }
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, "SF_retro_" + System.currentTimeMillis())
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

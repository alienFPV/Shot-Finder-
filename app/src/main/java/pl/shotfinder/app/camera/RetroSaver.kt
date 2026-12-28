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
        if (long > 2000) decoder.setTargetSize(info.size.width * 2000 / long, info.size.height * 2000 / long)
    }
    val w = bitmap.width
    val h = bitmap.height
    val pixels = IntArray(w * h)
    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
    bitmap.setPixels(Retro(w, h).apply(pixels), 0, w, 0, 0, w, h)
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

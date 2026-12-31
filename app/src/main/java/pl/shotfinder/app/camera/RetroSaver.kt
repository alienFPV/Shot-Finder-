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
import pl.shotfinder.app.framing.Tune
import android.graphics.BitmapShader
import android.graphics.Color
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.random.Random
import pl.shotfinder.app.framing.Retro
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Saves a framed copy of [source] next to the original, with the chosen look and date. Call off the main thread. */
fun saveStyled(context: Context, source: Uri, look: Look, strength: Float, stamp: Boolean, frame: Frame, second: Uri?, tune: Tune): Uri {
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
            Canvas(it).drawBitmap(bitmap, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(look.matrix(strength, tune)) })
            bitmap.recycle()
        }
    decorate(styled, if (look == Look.CUSTOM) strength else 0f, tune)
    drawFrame(styled, frame)
    if (frame == Frame.POLAROID && tune.caption.isNotBlank()) drawCaption(context, styled, tune.caption, stamp)
    if (stamp) drawDate(styled)
    val polaroid = frame == Frame.POLAROID
    val tag = if (polaroid) (if (stamp) "PD_" else "P_") + look.name else look.name
    return store(context, styled, tag, if (polaroid) tune.caption else "")
}

private fun store(context: Context, bitmap: Bitmap, tag: String, caption: String = ""): Uri {
    val name = "RSX_" + tag + "_" + System.currentTimeMillis()
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
        put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/RetroShot")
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
    if (caption.isNotBlank()) captions(context).edit().putString(name, caption).apply()
    return target
}

fun captions(context: Context) = context.getSharedPreferences("captions", 0)

/** Writes a new caption on a saved Polaroid by repainting the plain bottom band. */
fun recaption(context: Context, uri: Uri, name: String, caption: String) {
    val tag = name.removePrefix("RSX_")
    val time = name.substringAfterLast('_').toLongOrNull()
    if (time == null || !(tag.startsWith("P_") || tag.startsWith("PD_"))) return
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, _, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.isMutableRequired = true
    }
    val h = bitmap.height.toFloat()
    val band = minOf(bitmap.width, bitmap.height) * (Frame.POLAROID.bottom - .01f)
    Canvas(bitmap).drawRect(0f, h - band, bitmap.width.toFloat(), h, Paint().apply { color = Frame.POLAROID.color })
    val dated = tag.startsWith("PD_")
    if (caption.isNotBlank()) drawCaption(context, bitmap, caption, dated)
    if (dated) drawDate(bitmap, time)
    // Encoded in memory first, so a failure cannot leave half a file behind.
    val bytes = java.io.ByteArrayOutputStream()
    check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, bytes))
    bitmap.recycle()
    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes.toByteArray()) }
}

/** Photo booth strip: square crops one under another on white paper, with the date below. */
fun saveStrip(context: Context, shots: List<Uri>, look: Look, strength: Float, tune: Tune): Uri {
    val tile = 1000
    val edge = 60
    val gap = 30
    val strip = Bitmap.createBitmap(tile + 2 * edge, edge + shots.size * (tile + gap) + 170, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(strip)
    canvas.drawColor(0xFFF4EFE4.toInt())
    val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(look.matrix(strength, tune)) }
    shots.forEachIndexed { index, uri ->
        val photo = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val short = minOf(info.size.width, info.size.height)
            if (short > tile) decoder.setTargetSize(info.size.width * tile / short, info.size.height * tile / short)
        }
        val side = minOf(photo.width, photo.height)
        val x = (photo.width - side) / 2
        val y = (photo.height - side) / 2
        val top = edge + index * (tile + gap)
        canvas.drawBitmap(photo, Rect(x, y, x + side, y + side), Rect(edge, top, edge + tile, top + tile), paint)
        photo.recycle()
    }
    drawDate(strip)
    return store(context, strip, "booth")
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
private fun drawDate(bitmap: Bitmap, time: Long = System.currentTimeMillis()) {
    val short = minOf(bitmap.width, bitmap.height)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFF9A2E.toInt()
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textSize = short * 0.04f
        textAlign = Paint.Align.RIGHT
        setShadowLayer(short * 0.006f, 0f, 0f, 0xCCFF5A00.toInt())
    }
    val text = SimpleDateFormat("''yy MM dd", Locale.US).format(Date(time))
    Canvas(bitmap).drawText(text, bitmap.width - short * 0.09f, bitmap.height - short * 0.08f, paint)
}

/** Vignette and grain of the custom look, then random light leaks and scratches. */
private fun decorate(bitmap: Bitmap, custom: Float, tune: Tune) {
    val canvas = Canvas(bitmap)
    val w = bitmap.width.toFloat()
    val h = bitmap.height.toFloat()
    fun glow(x: Float, y: Float, radius: Float, inner: Int, outer: Int, stop: Float, mode: PorterDuff.Mode) {
        canvas.drawRect(0f, 0f, w, h, Paint().apply {
            shader = RadialGradient(x, y, radius, intArrayOf(inner, inner, outer), floatArrayOf(0f, stop, 1f), Shader.TileMode.CLAMP)
            xfermode = PorterDuffXfermode(mode)
        })
    }
    val dark = (tune.vignette * custom * 220).toInt()
    if (dark > 0) glow(w / 2, h / 2, maxOf(w, h) * .72f, 0, Color.argb(dark, 0, 0, 0), .45f, PorterDuff.Mode.SRC_OVER)
    val grain = (tune.grain * custom * 90).toInt()
    if (grain > 0) {
        val noise = IntArray(256 * 256) { Random.nextInt(256).let { v -> Color.rgb(v, v, v) } }
        val tile = Bitmap.createBitmap(noise, 256, 256, Bitmap.Config.ARGB_8888)
        canvas.drawRect(0f, 0f, w, h, Paint().apply {
            shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            alpha = grain
        })
    }
    if (tune.leaks <= 0f) return
    repeat(Random.nextInt(1, 4)) {
        val color = intArrayOf(0xFF5A1E, 0xFF2A2A, 0xFFB000).random()
        glow(if (Random.nextBoolean()) 0f else w, Random.nextFloat() * h, minOf(w, h) * (.4f + Random.nextFloat() * .5f),
            color or ((tune.leaks * 210).toInt() shl 24), color, 0f, PorterDuff.Mode.SCREEN)
    }
    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb((tune.leaks * 150).toInt(), 255, 255, 255) }
    repeat((tune.leaks * 8).toInt() + 1) {
        val x = Random.nextFloat() * w
        line.strokeWidth = minOf(w, h) * (.0006f + Random.nextFloat() * .0012f)
        canvas.drawLine(x, Random.nextFloat() * h * .5f, x + (Random.nextFloat() - .5f) * w * .03f, h * (.5f + Random.nextFloat() * .5f), line)
    }
    repeat((tune.leaks * 60).toInt()) {
        canvas.drawCircle(Random.nextFloat() * w, Random.nextFloat() * h, minOf(w, h) * Random.nextFloat() * .0025f, line)
    }
}

/** Handwritten-style text in the bottom band of the Polaroid frame. */
private fun drawCaption(context: Context, bitmap: Bitmap, caption: String, dated: Boolean) {
    val short = minOf(bitmap.width, bitmap.height).toFloat()
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF2B2B33.toInt()
        typeface = Typeface.createFromAsset(context.assets, "fonts/caveat.ttf")
        textSize = short * .065f
    }
    val room = bitmap.width - short * (if (dated) .42f else .16f)
    val length = paint.measureText(caption)
    if (length > room) paint.textSize *= room / length
    Canvas(bitmap).drawText(caption, short * .08f, bitmap.height - short * .065f, paint)
}

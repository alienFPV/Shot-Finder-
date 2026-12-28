package pl.shotfinder.app.analysis

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.android.gms.tasks.Tasks
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector as Labeler
import java.util.concurrent.atomic.AtomicReference
import pl.shotfinder.app.camera.PoseTracker
import pl.shotfinder.app.framing.Area
import pl.shotfinder.app.framing.Composition
import pl.shotfinder.app.framing.Light
import pl.shotfinder.app.framing.ShotComposer
import pl.shotfinder.app.framing.measureLight
import pl.shotfinder.app.framing.Subject

/** Result of a shot search: image rotation and phone pose at the moment the frame was taken. */
class Scan(val composition: Composition, val rotation: Int, val pose: FloatArray?)

/** Box in 0..1 coordinates. */
data class DetectedBox(val id: Int?, val rect: RectF, val label: String?)

/** ML Kit tracks objects (at most every 100 ms), the EfficientDet-Lite0 model names them (every 500 ms). */
class ObjectAnalyzer(
    private val context: Context,
    private val poses: PoseTracker,
    private val onResult: (List<DetectedBox>, Int, Boolean) -> Unit,
    private val onScan: (Scan?) -> Unit,
    private val onLight: (Light) -> Unit
) : ImageAnalysis.Analyzer, AutoCloseable {
    private val tracker = ObjectDetection.getClient(
        ObjectDetectorOptions.Builder().setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableMultipleObjects().build()
    )
    private val labelerLazy = lazy {
        runCatching {
            Labeler.createFromOptions(
                context,
                Labeler.ObjectDetectorOptions.builder()
                    .setBaseOptions(BaseOptions.builder().setModelAssetPath("efficientdet_lite0.tflite").build())
                    .setScoreThreshold(0.45f).setMaxResults(6).build()
            )
        }.onFailure { Log.w("ShotFinder", "Model unavailable", it) }.getOrNull()
    }
    private val aestheticsLazy = lazy {
        runCatching { AestheticModel(context) }
            .onFailure { Log.w("ShotFinder", "Aesthetic model unavailable", it) }.getOrNull()
    }
    private val request = AtomicReference<Float?>(null)
    private var lastTrack = 0L
    private var lastLabel = 0L
    private var lastLight = 0L
    private var labeled = emptyList<DetectedBox>()
    private val names = HashMap<Int, String>()

    /** Requests a shot search on the next frame. [minScale] limits the zoom-in. */
    fun scan(minScale: Float) = request.set(minScale)

    override fun analyze(image: ImageProxy) {
        val pose = poses.pose
        val minScale = request.getAndSet(null)
        var scan: Scan? = null
        try {
            val now = SystemClock.elapsedRealtime()
            if (minScale == null && now - lastTrack < 100) return
            lastTrack = now
            val rotation = image.imageInfo.rotationDegrees
            val crop = image.cropRect
            val bitmap = Bitmap.createBitmap(
                image.toBitmap(), crop.left, crop.top, crop.width(), crop.height(),
                Matrix().apply { postRotate(rotation.toFloat()) }, true
            )
            val w = bitmap.width.toFloat()
            val h = bitmap.height.toFloat()
            val labeler = labelerLazy.value
            val fresh = minScale != null || now - lastLabel >= 500
            if (fresh && labeler != null) {
                lastLabel = now
                labeled = labeler.detect(BitmapImageBuilder(bitmap).build()).detections().map {
                    val b = it.boundingBox()
                    val name = it.categories().first().categoryName()
                    DetectedBox(null, RectF(b.left / w, b.top / h, b.right / w, b.bottom / h), POLISH[name] ?: name)
                }
            }
            if (names.size > 100) names.clear()
            val tracked = Tasks.await(tracker.process(InputImage.fromBitmap(bitmap, 0))).map { found ->
                val b = found.boundingBox
                val rect = RectF(b.left / w, b.top / h, b.right / w, b.bottom / h)
                val id = found.trackingId
                if (id != null && fresh) {
                    labeled.maxByOrNull { iou(it.rect, rect) }
                        ?.takeIf { iou(it.rect, rect) > 0.3f }?.label?.let { names[id] = it }
                }
                DetectedBox(id, rect, id?.let { names[it] })
            }
            val extra = labeled.filter { l -> tracked.none { iou(it.rect, l.rect) > 0.3f } }
            onResult(tracked + extra, rotation, labeler != null)
            if (now - lastLight >= 500) {
                lastLight = now
                onLight(light(bitmap, tracked + extra))
            }
            if (minScale != null) scan = Scan(compose(bitmap, tracked + extra, minScale), rotation, pose)
        } catch (e: Exception) {
            Log.w("ShotFinder", "Analysis error", e)
        } finally {
            image.close()
            if (minScale != null) onScan(scan)
        }
    }

    private fun subjects(boxes: List<DetectedBox>) = boxes.map {
        val r = it.rect
        Subject(Area(r.left.coerceIn(0f, 1f), r.top.coerceIn(0f, 1f), r.right.coerceIn(0f, 1f), r.bottom.coerceIn(0f, 1f)), it.label)
    }

    private fun light(bitmap: Bitmap, boxes: List<DetectedBox>): Light {
        val w = 64
        val h = 64
        val pixels = IntArray(w * h)
        Bitmap.createScaledBitmap(bitmap, w, h, false).getPixels(pixels, 0, w, 0, 0, w, h)
        return measureLight(pixels, w, h, ShotComposer.mainSubject(subjects(boxes))?.area)
    }

    private fun compose(bitmap: Bitmap, boxes: List<DetectedBox>, minScale: Float): Composition {
        val k = 160f / minOf(bitmap.width, bitmap.height)
        val w = (bitmap.width * k).toInt()
        val h = (bitmap.height * k).toInt()
        val pixels = IntArray(w * h)
        Bitmap.createScaledBitmap(bitmap, w, h, true).getPixels(pixels, 0, w, 0, 0, w, h)
        val subjects = subjects(boxes)
        val model = aestheticsLazy.value
        val rate: ((Area) -> Float)? = if (model == null) null else { area -> model.rate(bitmap, area) }
        return ShotComposer(rate).compose(pixels, w, h, subjects, minScale)
    }

    private fun iou(a: RectF, b: RectF): Float {
        val w = (minOf(a.right, b.right) - maxOf(a.left, b.left)).coerceAtLeast(0f)
        val h = (minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)).coerceAtLeast(0f)
        val common = w * h
        return common / (a.width() * a.height() + b.width() * b.height() - common)
    }

    override fun close() {
        tracker.close()
        if (labelerLazy.isInitialized()) labelerLazy.value?.close()
        if (aestheticsLazy.isInitialized()) aestheticsLazy.value?.close()
    }

    private companion object {
        val POLISH = mapOf(
            "person" to "person", "bicycle" to "bicycle", "car" to "car", "motorcycle" to "motorcycle",
            "airplane" to "airplane", "bus" to "bus", "train" to "train", "truck" to "truck",
            "boat" to "boat", "traffic light" to "traffic light", "bench" to "bench", "bird" to "bird",
            "cat" to "cat", "dog" to "dog", "horse" to "horse", "backpack" to "backpack", "umbrella" to "umbrella",
            "bottle" to "bottle", "cup" to "cup", "chair" to "chair", "couch" to "couch",
            "potted plant" to "potted plant", "bed" to "bed", "dining table" to "dining table", "tv" to "tv",
            "cell phone" to "cell phone", "book" to "book", "clock" to "clock", "vase" to "vase",
            "keyboard" to "keyboard", "mouse" to "mouse", "remote" to "remote"
        )
    }
}

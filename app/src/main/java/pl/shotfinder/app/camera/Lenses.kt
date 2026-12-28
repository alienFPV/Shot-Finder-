package pl.shotfinder.app.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.os.Build
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.core.CameraSelector
import java.util.Locale
import kotlin.math.abs
import pl.shotfinder.app.framing.Lens

private fun Context.cameras() = getSystemService(Context.CAMERA_SERVICE) as CameraManager

private fun CameraCharacteristics.isBack() = get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK

private fun CameraCharacteristics.minZoom(): Float =
    if (Build.VERSION.SDK_INT >= 30) get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.lower ?: 1f else 1f

private fun CameraCharacteristics.lens(): Lens {
    val size = get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)!!
    val focals = get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)!!
    check(size.width > 0f && size.height > 0f && focals.isNotEmpty() && focals.all { it > 0f })
    // When a camera reports several focal lengths, take the one closest to typical.
    return focals.map { Lens.of(it, size.width, size.height) }.minBy { abs(it.tanX - Lens.TYPICAL.tanX) }
}

/** Field of view of the main rear camera at 1x zoom. */
fun backLens(context: Context): Lens = runCatching {
    val manager = context.cameras()
    manager.cameraIdList.map { manager.getCameraCharacteristics(it) }.first { it.isBack() }.lens()
}.getOrDefault(Lens.TYPICAL)

/**
 * A route to the ultra-wide lens. [base] is the zoom relative to the main camera when this camera is at its own 1x,
 * and [widest] is the widest zoom it offers.
 */
class WideLens(val id: String, val physicalId: String?, val base: Float, val widest: Float) {
    fun selector(): CameraSelector {
        val builder = CameraSelector.Builder()
            .addCameraFilter { list -> list.filter { Camera2CameraInfo.from(it).cameraId == id } }
        if (physicalId != null) builder.setPhysicalCameraId(physicalId)
        return builder.build()
    }
}

/**
 * All routes to the wide lens other than the regular zoom of the main camera, most reliable first:
 * another camera with zoom below 1x, a separate wide camera, a lens hidden inside a multi-lens camera.
 */
fun wideLenses(context: Context): List<WideLens> = runCatching {
    val manager = context.cameras()
    val main = backLens(context)
    val backs = manager.cameraIdList.mapNotNull { id ->
        runCatching { id to manager.getCameraCharacteristics(id) }.getOrNull()?.takeIf { it.second.isBack() }
    }
    fun factor(info: CameraCharacteristics) =
        runCatching { main.tanX / info.lens().tanX }.getOrNull()?.takeIf { it in 0.3f..0.85f }

    val zooming = backs.drop(1).filter { it.second.minZoom() < 0.95f }
        .map { (id, info) -> WideLens(id, null, 1f, maxOf(info.minZoom(), 0.5f)) }
    val separate = backs.drop(1).filter { (_, info) ->
        info.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            ?.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE) == true
    }.mapNotNull { (id, info) -> factor(info)?.let { WideLens(id, null, it, it) } }
    val inside = backs.flatMap { (id, info) ->
        info.physicalCameraIds.mapNotNull { physical ->
            runCatching { factor(manager.getCameraCharacteristics(physical)) }.getOrNull()
                ?.let { WideLens(id, physical, it, it) }
        }
    }
    zooming + separate + inside
}.getOrDefault(emptyList())

/** Description of the cameras visible to the app; helps find where the phone hides its wide lens. */
fun cameraReport(context: Context): String = runCatching {
    val manager = context.cameras()
    val listed = manager.cameraIdList.toList()
    val physical = listed.flatMap { id ->
        runCatching { manager.getCameraCharacteristics(id).physicalCameraIds.toList() }.getOrDefault(emptyList())
    }
    // Some phones hide camera IDs but still answer when asked about them directly.
    val ids = (listed + physical + (0..9).map { "$it" } + listOf("20", "21", "22", "61", "100", "120")).distinct()
    val lines = ids.mapNotNull { id ->
        runCatching {
            val info = manager.getCameraCharacteristics(id)
            val kind = if (id in listed) "listed" else if (id in physical) "internal" else "hidden"
            val side = if (info.isBack()) "back" else "front/other"
            val angle = runCatching { String.format(Locale.US, "%.2f", backLens(context).tanX / info.lens().tanX) }.getOrDefault("?")
            "$id: $kind, $side, lens $angle×, zoom from ${info.minZoom()}" +
                info.physicalCameraIds.takeIf { it.isNotEmpty() }?.let { ", contains $it" }.orEmpty()
        }.getOrNull()
    }
    "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n" + lines.joinToString("\n")
}.getOrElse { "Could not read the camera list: ${it.message}" }

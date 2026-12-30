package pl.shotfinder.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Matrix
import android.graphics.RectF
import android.view.Surface
import java.util.concurrent.Executors
import pl.shotfinder.app.analysis.DetectedBox
import pl.shotfinder.app.analysis.ObjectAnalyzer
import android.net.Uri
import android.provider.Settings
import android.util.Size
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ZoomState
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.view.HapticFeedbackConstants
import androidx.compose.ui.platform.LocalView
import pl.shotfinder.app.camera.PoseTracker
import pl.shotfinder.app.camera.backLens
import pl.shotfinder.app.camera.cameraReport
import pl.shotfinder.app.camera.wideLenses
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material3.AlertDialog
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import pl.shotfinder.app.framing.Area
import pl.shotfinder.app.framing.nextExposure
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.Observer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.shotfinder.app.camera.savePhoto
import pl.shotfinder.app.camera.saveStyled
import pl.shotfinder.app.framing.Look
import pl.shotfinder.app.framing.FRAME_BORDER
import pl.shotfinder.app.framing.FRAME_COLOR
import pl.shotfinder.app.framing.FRAME_RADIUS
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.material3.Slider
import androidx.compose.ui.graphics.Brush
import java.util.Locale

private fun ComponentActivity.cameraGranted() =
    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

@Composable
fun CameraApp(activity: ComponentActivity) {
    var granted by remember { mutableStateOf(activity.cameraGranted()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) granted = activity.cameraGranted()
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }

    if (granted) CameraScreen(activity) else Column(
        Modifier.fillMaxSize().background(Color.Black).padding(32.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("ShotFinder needs the camera to show the preview.", color = Color.White, textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        Button(onClick = { ask.launch(Manifest.permission.CAMERA) }) { Text("Allow camera") }
        TextButton(onClick = {
            activity.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null))
            )
        }) { Text("Open settings") }
    }
}

@Composable
private fun CameraScreen(activity: ComponentActivity) {
    fun newCamera(selector: CameraSelector) = LifecycleCameraController(activity).apply {
        setEnabledUseCases(CameraController.IMAGE_CAPTURE or CameraController.IMAGE_ANALYSIS)
        cameraSelector = selector
        imageCaptureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
    }
    var camera by remember { mutableStateOf(newCamera(CameraSelector.DEFAULT_BACK_CAMERA)) }
    var front by remember { mutableStateOf(false) }
    var flash by remember { mutableIntStateOf(ImageCapture.FLASH_MODE_OFF) }
    var ratio by remember { mutableFloatStateOf(1f) }
    // Routes to the wide lens; those that gave no image are dropped from the list.
    var wides by remember { mutableStateOf(wideLenses(activity)) }
    var smart by remember { mutableStateOf(true) }
    var manualEv by remember { mutableFloatStateOf(0f) }
    var look by remember { mutableStateOf(Look.NONE) }
    val retro = look == Look.RETRO
    var timer by remember { mutableIntStateOf(0) }
    var countdown by remember { mutableIntStateOf(0) }
    var countJob by remember { mutableStateOf<Job?>(null) }
    var grid by remember { mutableIntStateOf(0) }
    var stamp by remember { mutableStateOf(false) }
    var strength by remember { mutableFloatStateOf(1f) }
    var preview by remember { mutableStateOf<PreviewView?>(null) }
    var focusMark by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    val frames = remember { intArrayOf(0) }
    var report by remember { mutableStateOf<String?>(null) }
    var onWide by remember { mutableStateOf(false) }
    var zoomJob by remember { mutableStateOf<Job?>(null) }
    var busy by remember { mutableStateOf(false) }
    var lastPhoto by remember { mutableStateOf<Uri?>(null) }
    val shutterFlash = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val shutterScale by animateFloatAsState(if (busy) 0.82f else 1f, label = "shutter")
    var boxes by remember { mutableStateOf(emptyList<DetectedBox>()) }
    var labels by remember { mutableStateOf(true) }
    var showObjects by remember { mutableStateOf(false) }
    val view = LocalView.current
    val poses = remember { PoseTracker(activity) }
    val framing = remember { FramingState(backLens(activity)) }

    DisposableEffect(camera) {
        val current = camera
        val observer = Observer<ZoomState> { ratio = it.zoomRatio }
        runCatching { current.bindToLifecycle(activity) }
        current.zoomState.observe(activity, observer)
        onDispose {
            current.zoomState.removeObserver(observer)
            current.unbind()
        }
    }
    LaunchedEffect(flash, camera) { camera.imageCaptureFlashMode = flash }

    // from the "up = world up" frame to the portrait preview
    fun toPreview(rotation: Int): Matrix {
        val portrait = camera.cameraInfo?.getSensorRotationDegrees(Surface.ROTATION_0) ?: 90
        return Matrix().apply {
            postRotate(((portrait - rotation + 360) % 360).toFloat(), 0.5f, 0.5f)
            if (front) postScale(-1f, 1f, 0.5f, 0.5f)
        }
    }

    /** Focus, exposure and white balance metered at a preview point (0..1). Continuous mode returns after a few seconds. */
    fun focusOn(point: Pair<Float, Float>) {
        val on = preview ?: return
        if (on.width == 0) return
        val spot = on.meteringPointFactory.createPoint(point.first * on.width, point.second * on.height)
        val action = FocusMeteringAction.Builder(spot).setAutoCancelDuration(8, TimeUnit.SECONDS).build()
        runCatching { camera.cameraControl?.startFocusAndMetering(action) }
        focusMark = point
    }

    fun setExposure(ev: Float) {
        val state = camera.cameraInfo?.exposureState ?: return
        val step = state.exposureCompensationStep.toFloat()
        if (!state.isExposureCompensationSupported || step <= 0f) return
        val index = Math.round(ev / step).coerceIn(state.exposureCompensationRange.lower, state.exposureCompensationRange.upper)
        if (index != state.exposureCompensationIndex) runCatching { camera.cameraControl?.setExposureCompensationIndex(index) }
    }

    val analyzer = remember {
        ObjectAnalyzer(activity.applicationContext, poses, onResult = { found, rotation, hasLabels ->
            activity.runOnUiThread {
                frames[0]++
                val matrix = toPreview(rotation)
                boxes = found.map { box -> box.copy(rect = RectF(box.rect).also { matrix.mapRect(it) }) }
                labels = hasLabels
            }
        }, onScan = { scan ->
            activity.runOnUiThread {
                val matrix = scan?.let { toPreview(it.rotation) }
                framing.onScan(scan?.composition?.shots?.map { shot ->
                    val r = RectF(shot.area.left, shot.area.top, shot.area.right, shot.area.bottom)
                    matrix?.mapRect(r)
                    shot.copy(area = Area(r.left, r.top, r.right, r.bottom))
                }, scan?.composition?.tip, scan?.pose, scan?.composition?.focus?.let { (x, y) ->
                    val r = RectF(x, y, x, y)
                    matrix?.mapRect(r)
                    (r.left to r.top).also { focusOn(it) }
                })
            }
        }, onLight = { light ->
            activity.runOnUiThread {
                val state = camera.cameraInfo?.exposureState
                if (!smart) setExposure(manualEv)
                else if (!busy && state != null) {
                    val ev = state.exposureCompensationIndex * state.exposureCompensationStep.toFloat()
                    val next = nextExposure(ev, light)
                    if (next != ev) setExposure(next)
                }
            }
        })
    }

    // Zoom is relative to the main camera, even when another lens is active.
    fun base() = if (onWide) wides.firstOrNull()?.base ?: 1f else 1f
    fun zoomNow() = (camera.zoomState.value?.zoomRatio ?: 1f) * base()
    fun mainZoomsOut() = !onWide && (camera.zoomState.value?.minZoomRatio ?: 1f) < 0.95f

    /** Widest available zoom below 1x, or null when the phone does not offer it. */
    fun widest(): Float? = when {
        front -> null
        mainZoomsOut() -> maxOf(camera.zoomState.value?.minZoomRatio ?: 1f, 0.5f)
        else -> wides.firstOrNull()?.widest
    }

    fun needsWide(goal: Float) = !front && goal < 0.99f && !mainZoomsOut() && wides.isNotEmpty()

    /** Changing lens always creates a new controller: CameraX cannot drop an internal lens once selected. */
    fun open(selector: CameraSelector, wide: Boolean) {
        boxes = emptyList()
        ratio = 1f
        onWide = wide
        camera = newCamera(selector)
    }

    fun setZoom(goal: Float) {
        zoomJob?.cancel()
        val useWide = needsWide(goal)
        if (useWide == onWide) {
            camera.setZoomRatio(goal / base())
            return
        }
        open(if (useWide) wides.first().selector() else CameraSelector.DEFAULT_BACK_CAMERA, useWide)
        zoomJob = scope.launch {
            var wanted = goal
            while (true) {
                // The camera takes a moment to start, so retry setting the zoom.
                repeat(8) {
                    delay(150)
                    val state = camera.zoomState.value
                    if (state != null) camera.setZoomRatio((wanted / base()).coerceIn(state.minZoomRatio, state.maxZoomRatio))
                }
                if (!onWide) return@launch
                val before = frames[0]
                delay(3500)
                if (frames[0] != before || !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
                // No image from this lens: try the next route, and when none are left go back to 1x.
                framing.clear()
                wides = wides.drop(1)
                val next = wides.firstOrNull()
                if (next == null) {
                    wanted = 1f
                    open(CameraSelector.DEFAULT_BACK_CAMERA, false)
                    report = cameraReport(activity)
                } else {
                    wanted = next.widest
                    open(next.selector(), true)
                }
            }
        }
    }

    fun switchSide() {
        zoomJob?.cancel()
        framing.clear()
        front = !front
        open(if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA, false)
    }

    fun findShot(asked: Boolean) {
        if (front || busy || framing.phase == Phase.SCANNING) return
        val now = zoomNow()
        // Above 6x digital zoom usually hurts the photo more than the framing helps.
        val limit = minOf((camera.zoomState.value?.maxZoomRatio ?: 1f) * base(), 6f)
        framing.scanning(now, asked)
        analyzer.scan((now / limit).coerceIn(0.35f, 1f))
    }

    fun stopGuiding() {
        val zoomed = framing.target != null
        framing.clear()
        if (zoomed) setZoom(framing.startZoom)
    }

    DisposableEffect(poses) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) poses.start { pose ->
                val now = zoomNow()
                if (framing.onPose(pose, now) && !busy) findShot(false)
            }
            if (event == Lifecycle.Event.ON_PAUSE) poses.stop()
        }
        activity.lifecycle.addObserver(observer)
        onDispose {
            activity.lifecycle.removeObserver(observer)
            poses.stop()
        }
    }

    // When the target is centered, the camera smoothly zooms to the right level.
    val centered by remember { derivedStateOf { framing.guidance?.centered == true } }
    val aligned by remember { derivedStateOf { framing.guidance?.aligned == true } }
    LaunchedEffect(centered, framing.target) {
        val goal = framing.target?.zoom
        if (!centered || goal == null) return@LaunchedEffect
        val from = zoomNow()
        if (abs(from / goal - 1) <= 0.02f) return@LaunchedEffect
        // A lens change cannot be animated smoothly.
        if (needsWide(goal) != onWide) setZoom(goal)
        else Animatable(from).animateTo(goal, tween(600)) { camera.setZoomRatio(value / base()) }
    }
    LaunchedEffect(aligned) {
        if (!aligned) return@LaunchedEffect
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        framing.focusPoint(zoomNow())?.let { focusOn(it) }
    }
    LaunchedEffect(focusMark) {
        if (focusMark != null) {
            delay(1200)
            focusMark = null
        }
    }

    val executor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) {
        onDispose {
            executor.execute { analyzer.close() }
            executor.shutdown()
        }
    }
    DisposableEffect(camera) {
        val current = camera
        current.setImageAnalysisAnalyzer(executor, analyzer)
        onDispose { current.clearImageAnalysisAnalyzer() }
    }

    val thumbnail by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, lastPhoto) {
        value = lastPhoto?.let { uri ->
            withContext(Dispatchers.IO) {
                runCatching { activity.contentResolver.loadThumbnail(uri, Size(200, 200), null).asImageBitmap() }.getOrNull()
            }
        }
    }

    report?.let { text ->
        AlertDialog(
            onDismissRequest = { report = null },
            title = { Text("Could not switch to 0.5×") },
            text = { Text("The app sees these cameras:\n\n$text", fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    (activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText("ShotFinder", text))
                    report = null
                }) { Text("Copy") }
            },
            dismissButton = { TextButton(onClick = { report = null }) { Text("Close") } }
        )
    }

    Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Chip(if (smart) "☀ Auto" else "☀ Manual", !smart) {
                smart = !smart
                if (!smart) {
                    val state = camera.cameraInfo?.exposureState
                    manualEv = if (state == null) 0f
                        else state.exposureCompensationIndex * state.exposureCompensationStep.toFloat()
                }
            }
            Chip(when (flash) {
                ImageCapture.FLASH_MODE_ON -> "⚡ On"
                ImageCapture.FLASH_MODE_AUTO -> "⚡ Auto"
                else -> "⚡ Off"
            }, flash != ImageCapture.FLASH_MODE_OFF, !front) { flash = (flash + 1) % 3 }
            Chip(if (timer == 0) "⏱ Off" else "⏱ ${timer}s", timer != 0) { timer = when (timer) { 0 -> 3; 3 -> 10; else -> 0 } }
            Chip(listOf("Grid", "Thirds", "Golden")[grid], grid != 0) { grid = (grid + 1) % 3 }
            Chip("Date", stamp) { stamp = !stamp }
        }
        Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f)) {
            AndroidView(
                factory = { context ->
                    PreviewView(context).also {
                        // TextureView, so the retro color filter can be applied to the preview.
                        it.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                        preview = it
                    }
                },
                update = {
                    if (it.controller !== camera) it.controller = camera
                    val paint = if (look == Look.NONE) null else android.graphics.Paint().apply {
                        colorFilter = android.graphics.ColorMatrixColorFilter(look.matrix(strength))
                    }
                    it.setLayerType(if (paint != null) android.view.View.LAYER_TYPE_HARDWARE else android.view.View.LAYER_TYPE_NONE, paint)
                },
                modifier = Modifier.fillMaxSize()
            )
            if (retro) Canvas(Modifier.fillMaxSize()) {
                drawRect(Brush.radialGradient(0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.7f * strength),
                    center = center, radius = size.height * 0.65f))
                drawRect(Brush.horizontalGradient(0f to Color(0xFFFF5A1E).copy(alpha = 0.4f * strength), 0.3f to Color.Transparent))
            }
            Canvas(Modifier.fillMaxSize()) {
                val border = size.minDimension * FRAME_BORDER
                val path = Path().apply {
                    fillType = PathFillType.EvenOdd
                    addRect(Rect(Offset.Zero, size))
                    addRoundRect(RoundRect(Rect(border, border, size.width - border, size.height - border),
                        CornerRadius(size.minDimension * FRAME_RADIUS)))
                }
                drawPath(path, Color(FRAME_COLOR))
            }
            if (grid != 0) GridOverlay(grid, Modifier.fillMaxSize())
            if (countdown > 0) Text("$countdown", color = Color.White, fontSize = 120.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.Center))
            if (showObjects && framing.phase != Phase.GUIDING) DetectionOverlay(boxes, Modifier.fillMaxSize())
            if (!front) {
                FramingOverlay(framing, Modifier.fillMaxSize())
                Hint(framing, poses.available, Modifier.align(when (framing.turn) {
                    90 -> Alignment.CenterEnd
                    -90 -> Alignment.CenterStart
                    180 -> Alignment.BottomCenter
                    else -> Alignment.TopCenter
                }))
            }
            focusMark?.let { (x, y) ->
                Canvas(Modifier.fillMaxSize()) {
                    drawCircle(Color.White, 30.dp.toPx(), Offset(x * size.width, y * size.height), style = Stroke(1.5.dp.toPx()))
                }
            }
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = shutterFlash.value)))
            val exposure = camera.cameraInfo?.exposureState?.takeIf { !smart && it.isExposureCompensationSupported }
            if (exposure != null || look != Look.NONE) Column(
                Modifier.align(Alignment.BottomCenter).padding(start = 20.dp, end = 20.dp, bottom = 62.dp)
                    .clip(RoundedCornerShape(18.dp)).background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 14.dp)
            ) {
                if (exposure != null) {
                    val step = exposure.exposureCompensationStep.toFloat()
                    val low = maxOf(exposure.exposureCompensationRange.lower * step, -3f)
                    val high = minOf(exposure.exposureCompensationRange.upper * step, 3f)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(String.format(Locale.US, "%+.1f EV", manualEv), color = Accent, fontSize = 12.sp, modifier = Modifier.width(62.dp))
                        Slider(value = manualEv.coerceIn(low, high), valueRange = low..high,
                            onValueChange = { manualEv = it; setExposure(it) }, modifier = Modifier.weight(1f).height(36.dp))
                    }
                }
                if (look != Look.NONE) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${Math.round(strength * 100)}%", color = Accent, fontSize = 12.sp, modifier = Modifier.width(62.dp))
                    Slider(value = strength, onValueChange = { strength = it }, modifier = Modifier.weight(1f).height(36.dp))
                }
            }
            Row(
                Modifier.align(Alignment.BottomCenter).padding(12.dp)
                    .clip(CircleShape).background(Color.Black.copy(alpha = 0.55f))
            ) {
                val zoom = ratio * base()
                val presets = if (front) listOf(1f, 2f) else listOf(widest() ?: 0.5f, 1f, 2f)
                val active = presets.lastOrNull { zoom >= it - 0.05f } ?: presets.first()
                for (preset in presets) {
                    val selected = preset == active
                    Text(
                        zoomLabel(if (selected) zoom else preset),
                        color = if (selected) Accent else Color.White, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable(enabled = framing.phase != Phase.SCANNING) {
                            if (preset < 1f && widest() == null) {
                                report = cameraReport(activity)
                            } else {
                                setZoom(preset)
                                framing.rescan()
                            }
                        }.padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(enabled = !front && poses.available, onClick = { framing.auto = !framing.auto }) {
                Text(if (framing.auto) "Auto: on" else "Auto: off")
            }
            if (framing.phase == Phase.GUIDING) {
                if (framing.hasMore) TextButton(onClick = {
                    setZoom(framing.startZoom)
                    framing.next()
                }) { Text("Next shot") }
                TextButton(onClick = { stopGuiding() }) { Text("✕ Stop") }
            } else {
                Button(enabled = !front && framing.phase != Phase.SCANNING, onClick = { findShot(true) }) {
                    Text("✦ Find shot", fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = { showObjects = !showObjects }) {
                    Text(if (!showObjects) "Objects" else if (labels) "Objects: ${boxes.size}" else "No names")
                }
            }
        }
        LookStrip(look) { look = it }
        Row(
            Modifier.fillMaxWidth().weight(1f),
            horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(56.dp).clip(CircleShape).border(1.dp, Color.DarkGray, CircleShape)
                    .clickable(enabled = lastPhoto != null) {
                        runCatching {
                            activity.startActivity(
                                Intent(Intent.ACTION_VIEW).setDataAndType(lastPhoto, "image/jpeg")
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            )
                        }
                    }
            ) {
                thumbnail?.let { Image(it, "Last photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            }
            Box(
                Modifier.size(78.dp).scale(shutterScale).border(3.dp, Accent, CircleShape).padding(8.dp)
                    .clip(CircleShape).background(Color.White)
                    .clickable(enabled = !busy, onClickLabel = "Take photo") {
                        if (countdown > 0) {
                            countJob?.cancel()
                            countdown = 0
                        } else countJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                            countdown = timer
                            while (countdown > 0) {
                                delay(1000)
                                countdown--
                            }
                            busy = true
                            val used = look
                            val amount = strength
                            val dated = stamp
                            scope.launch {
                                shutterFlash.snapTo(0.8f)
                                shutterFlash.animateTo(0f, tween(250))
                            }
                            camera.savePhoto(activity,
                                done = { original ->
                                    stopGuiding()
                                    scope.launch {
                                        val copy = withContext(Dispatchers.Default) {
                                            runCatching { saveStyled(activity.applicationContext, original, used, amount, dated) }.getOrNull()
                                        }
                                        lastPhoto = copy ?: original
                                        busy = false
                                        if (copy == null) Toast.makeText(activity, "Frame failed, original saved", Toast.LENGTH_LONG).show()
                                    }
                                },
                                failed = {
                                    busy = false
                                    Toast.makeText(activity, "Not saved: $it", Toast.LENGTH_LONG).show()
                                })
                        }
                    }
            )
            Box(
                Modifier.size(56.dp).clip(CircleShape).border(1.dp, Color.DarkGray, CircleShape)
                    .clickable(onClickLabel = "Switch camera") { switchSide() },
                contentAlignment = Alignment.Center
            ) { Text("⟲", color = Color.White, fontSize = 26.sp) }
        }
    }
}

@Composable
private fun Hint(state: FramingState, gyroscope: Boolean, modifier: Modifier) {
    val aligned = state.guidance?.aligned == true
    val text = when (state.phase) {
        Phase.SCANNING -> "✦ Looking for a shot…"
        Phase.GOOD -> state.tip ?: "This shot is already good. ✦ shows variants"
        Phase.GUIDING -> if (gyroscope) state.guidance?.hint.orEmpty() else "Aim at the frame and zoom in"
        Phase.IDLE -> if (state.auto && gyroscope) "Point at the scene and hold still" else "Tap ✦ to find a shot"
    }
    Column(
        modifier.padding(12.dp).turned(state.turn).clip(RoundedCornerShape(18.dp))
            .background(if (aligned) Aligned else Color.Black.copy(alpha = 0.6f))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text, color = if (aligned) Color.Black else Color.White, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        val target = state.target
        if (target != null && !aligned) Text(
            target.reason + String.format(Locale.US, " · %.1f×", target.zoom), color = Accent, fontSize = 13.sp, textAlign = TextAlign.Center
        )
    }
}

private fun zoomLabel(zoom: Float): String {
    val text = String.format(Locale.US, "%.1f", zoom)
    return text.removeSuffix(".0") + "×"
}

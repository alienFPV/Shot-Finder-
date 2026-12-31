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
import pl.shotfinder.app.camera.saveStrip
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import pl.shotfinder.app.framing.Look
import pl.shotfinder.app.framing.Tune
import pl.shotfinder.app.framing.Frame
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
    val prefs = remember { activity.getSharedPreferences("settings", 0) }
    var look by remember { mutableStateOf(Look.entries.getOrElse(prefs.getInt("look", 0)) { Look.NONE }) }
    var frame by remember { mutableStateOf(Frame.entries.getOrElse(prefs.getInt("frame", 0)) { Frame.ROUNDED }) }
    var twice by remember { mutableStateOf(false) }
    var first by remember { mutableStateOf<Uri?>(null) }
    val retro = look == Look.RETRO
    var timer by remember { mutableIntStateOf(prefs.getInt("timer", 0)) }
    var countdown by remember { mutableIntStateOf(0) }
    var countJob by remember { mutableStateOf<Job?>(null) }
    var grid by remember { mutableIntStateOf(prefs.getInt("grid", 0)) }
    var stamp by remember { mutableStateOf(prefs.getBoolean("stamp", false)) }
    var strength by remember { mutableFloatStateOf(prefs.getFloat("strength", 1f)) }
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

    LaunchedEffect(look, frame, strength, timer, grid, stamp) {
        prefs.edit().putInt("look", look.ordinal).putInt("frame", frame.ordinal).putFloat("strength", strength)
            .putInt("timer", timer).putInt("grid", grid).putBoolean("stamp", stamp).apply()
    }

    var gallery by remember { mutableStateOf(false) }
    var tuning by remember { mutableStateOf(false) }
    var tune by remember {
        fun f(key: String) = prefs.getFloat(key, 0f)
        mutableStateOf(Tune(prefs.getString("name", null) ?: "My look", f("warmth"), f("contrast"), f("grain"),
            f("vignette"), f("leaks"), prefs.getString("caption", null) ?: ""))
    }
    LaunchedEffect(tune) {
        prefs.edit().putString("name", tune.name).putFloat("warmth", tune.warmth).putFloat("contrast", tune.contrast)
            .putFloat("grain", tune.grain).putFloat("vignette", tune.vignette).putFloat("leaks", tune.leaks)
            .putString("caption", tune.caption).apply()
    }
    fun develop(source: Uri, second: Uri?) {
        busy = true
        val used = look
        val amount = strength
        val dated = stamp || used == Look.RETRO
        val framed = frame
        scope.launch {
            val copy = withContext(Dispatchers.Default) {
                runCatching { saveStyled(activity.applicationContext, source, used, amount, dated, framed, second, tune) }.getOrNull()
            }
            lastPhoto = copy ?: source
            busy = false
            if (copy == null) Toast.makeText(activity, "Could not apply the effects", Toast.LENGTH_LONG).show()
        }
    }

    var showLooks by remember { mutableStateOf(false) }
    var booth by remember { mutableStateOf(false) }
    val beeper = remember { runCatching { android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 70) }.getOrNull() }
    DisposableEffect(Unit) { onDispose { beeper?.release(); ShutterKey.press = null } }

    suspend fun shoot(): Uri? = suspendCancellableCoroutine { waiting ->
        camera.savePhoto(activity,
            done = { waiting.resume(it) },
            failed = {
                Toast.makeText(activity, "Not saved: $it", Toast.LENGTH_LONG).show()
                waiting.resume(null)
            })
    }

    fun press() {
        if (countdown > 0) {
            countJob?.cancel()
            countdown = 0
            busy = false
            return
        }
        if (busy || gallery || tuning) return
        val total = if (booth) 4 else 1
        countJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            val shots = mutableListOf<Uri>()
            while (shots.size < total) {
                countdown = if (total > 1) maxOf(timer, 3) else timer
                busy = countdown == 0
                while (countdown > 0) {
                    beeper?.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 100)
                    delay(1000)
                    countdown--
                }
                busy = true
                scope.launch {
                    shutterFlash.snapTo(0.8f)
                    shutterFlash.animateTo(0f, tween(250))
                }
                shots += shoot() ?: break
            }
            val shot = shots.lastOrNull()
            val earlier = first
            if (shot == null || shots.size < total) {
                busy = false
            } else if (total > 1) {
                val used = look
                val amount = strength
                val strip = withContext(Dispatchers.Default) {
                    runCatching { saveStrip(activity.applicationContext, shots, used, amount, tune) }.getOrNull()
                }
                lastPhoto = strip ?: shot
                busy = false
                if (strip == null) Toast.makeText(activity, "Could not make the strip", Toast.LENGTH_LONG).show()
            } else if (twice && earlier == null) {
                first = shot
                lastPhoto = shot
                busy = false
                Toast.makeText(activity, "Now take the second shot", Toast.LENGTH_SHORT).show()
            } else {
                first = null
                develop(shot, earlier)
            }
        }
    }
    SideEffect { ShutterKey.press = ::press }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { picked ->
        if (picked != null) develop(picked, null)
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

    Box(Modifier.fillMaxSize()) {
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
            Chip("Date", stamp || retro, !retro) { stamp = !stamp }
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
                        colorFilter = android.graphics.ColorMatrixColorFilter(look.matrix(strength, tune))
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
            if (frame != Frame.NONE) Canvas(Modifier.fillMaxSize()) {
                val side = size.minDimension * frame.side
                val path = Path().apply {
                    fillType = PathFillType.EvenOdd
                    addRect(Rect(Offset.Zero, size))
                    addRoundRect(RoundRect(Rect(side, side, size.width - side, size.height - size.minDimension * frame.bottom),
                        CornerRadius(size.minDimension * frame.radius)))
                }
                drawPath(path, Color(frame.color))
            }
            if (look == Look.CUSTOM && tune.vignette > 0f) Box(Modifier.fillMaxSize().background(
                androidx.compose.ui.graphics.Brush.radialGradient(listOf(Color.Transparent, Color.Black.copy(alpha = tune.vignette * strength * 0.8f)))))
            if (grid != 0) GridOverlay(grid, Modifier.fillMaxSize())
            if (countdown > 0) Text("$countdown", color = Color.White, fontSize = 120.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.Center))
            if (showObjects) DetectionOverlay(boxes, Modifier.fillMaxSize())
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
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Chip("＋ Import", false, !busy) {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            Chip(frame.label, frame != Frame.NONE) { frame = Frame.entries[(frame.ordinal + 1) % Frame.entries.size] }
            Chip(if (!twice) "Double" else if (first == null) "Double 1/2" else "Double 2/2", twice) {
                twice = !twice
                first = null
            }
            Chip("Tune", tune.leaks > 0f || tune.caption.isNotBlank()) { tuning = true }
            Chip("Booth", booth) {
                booth = !booth
                twice = false
                first = null
            }
            Chip("Share", false, lastPhoto != null) {
                val send = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, lastPhoto)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                send.clipData = android.content.ClipData.newRawUri("", lastPhoto)
                activity.startActivity(Intent.createChooser(send, "Share photo"))
            }
            Chip(if (!showObjects) "Objects" else if (labels) "Objects: ${boxes.size}" else "No names", showObjects, !front) {
                showObjects = !showObjects
            }
        }
        if (showLooks) LookStrip(look, tune) {
            look = it
            showLooks = false
        } else Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.Center) {
            Chip("Filter: ${if (look == Look.CUSTOM) tune.name else look.label}  ▾", false) { showLooks = true }
        }
        Row(
            Modifier.fillMaxWidth().weight(1f),
            horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(56.dp).clip(CircleShape).border(1.dp, Color.DarkGray, CircleShape)
                    .clickable(onClickLabel = "Gallery") { gallery = true }
            ) {
                thumbnail?.let { Image(it, "Last photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            }
            Box(
                Modifier.size(78.dp).scale(shutterScale).border(3.dp, Accent, CircleShape).padding(8.dp)
                    .clip(CircleShape).background(Color.White)
                    .clickable(enabled = !busy, onClickLabel = "Take photo") {
                        press()
                    }
            )
            Box(
                Modifier.size(56.dp).clip(CircleShape).border(1.dp, Color.DarkGray, CircleShape)
                    .clickable(onClickLabel = "Switch camera") { switchSide() },
                contentAlignment = Alignment.Center
            ) { Text("⟲", color = Color.White, fontSize = 26.sp) }
        }
    }
    if (gallery) Gallery(onDeleted = { if (it == lastPhoto) lastPhoto = null }, onClose = { gallery = false })
    if (tuning) TunePanel(tune,
        onLook = { tune = it; look = Look.CUSTOM },
        onChange = { tune = it },
        onClose = { tuning = false },
        modifier = Modifier.align(Alignment.BottomCenter))
    }
}

private fun zoomLabel(zoom: Float): String {
    val text = String.format(Locale.US, "%.1f", zoom)
    return text.removeSuffix(".0") + "×"
}

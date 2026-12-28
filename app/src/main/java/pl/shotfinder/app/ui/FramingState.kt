package pl.shotfinder.app.ui

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import pl.shotfinder.app.framing.Guidance
import pl.shotfinder.app.framing.Lens
import pl.shotfinder.app.framing.Shot
import pl.shotfinder.app.framing.Target
import pl.shotfinder.app.framing.anchor
import pl.shotfinder.app.framing.guide
import pl.shotfinder.app.framing.quadrant
import pl.shotfinder.app.framing.roll
import pl.shotfinder.app.framing.viewAngle

enum class Phase { IDLE, SCANNING, GUIDING, GOOD }

/** Flow: phone held still -> shot search -> guidance -> photo. Everything runs on the main thread. */
class FramingState(private val lens: Lens) {
    var phase by mutableStateOf(Phase.IDLE)
        private set
    var guidance by mutableStateOf<Guidance?>(null)
        private set
    var target by mutableStateOf<Target?>(null)
        private set
    var tip by mutableStateOf<String?>(null)
        private set
    var auto by mutableStateOf(true)
    /** Label rotation: 0, 90, 180 or -90 degrees. */
    var turn by mutableStateOf(0)
        private set
    var roll by mutableStateOf<Float?>(null)
        private set
    /** Zoom from before guidance; restored after the photo. */
    var startZoom = 1f
        private set

    private var shots = emptyList<Shot>()
    private var index = 0
    private var focus: Pair<Float, Float>? = null
    private var scanPose = LEVEL
    private var scanned = false
    /** Whether the user asked for a shot. On our own we only show clearly better shots. */
    private var asked = false
    private var pose: FloatArray? = null
    private var stillPose: FloatArray? = null
    private var stillSince = 0L
    private var lostSince = 0L
    val hasMore get() = phase == Phase.GUIDING && shots.size > 1

    /** Returns true when it is time to search for a shot automatically. */
    fun onPose(now: FloatArray, zoom: Float): Boolean {
        val time = SystemClock.elapsedRealtime()
        pose = now
        roll = roll(now)
        if (roll != null) turn = quadrant(now)
        val still = stillPose
        if (still == null || viewAngle(still, now) > 0.03f) {
            stillPose = now
            stillSince = time
        }
        val current = target
        if (phase == Phase.GUIDING && current != null) {
            val g = guide(current, lens, zoom, now, guidance?.aligned == true)
            guidance = g
            if (viewAngle(scanPose, now) < 0.9f) lostSince = time
            else if (time - lostSince > 2500) clear()
            return false
        }
        return auto && time - stillSince > 700 &&
            (phase == Phase.IDLE || phase == Phase.GOOD) && (!scanned || viewAngle(scanPose, now) > 0.12f)
    }

    fun scanning(zoom: Float, asked: Boolean) {
        this.asked = asked
        phase = Phase.SCANNING
        startZoom = zoom
        target = null
        guidance = null
        tip = null
    }

    /** [found] is in preview coordinates; null means the analysis failed. */
    fun onScan(found: List<Shot>?, newTip: String?, at: FloatArray?, focusAt: Pair<Float, Float>?) {
        if (phase != Phase.SCANNING) return
        scanPose = at ?: LEVEL
        scanned = true
        lostSince = SystemClock.elapsedRealtime()
        tip = newTip
        focus = focusAt
        shots = found.orEmpty().filter { asked || !it.variant }
        index = 0
        when {
            found == null -> phase = Phase.IDLE
            shots.isEmpty() -> phase = Phase.GOOD
            else -> show()
        }
    }

    /** Where the subject to focus on currently is in the preview; null when it is out of view. */
    fun focusPoint(zoom: Float): Pair<Float, Float>? {
        val direction = target?.focus ?: return null
        return lens.toScreen(direction, zoom, pose ?: scanPose)?.takeIf { it.first in 0.03f..0.97f && it.second in 0.03f..0.97f }
    }

    fun next() {
        if (shots.isEmpty()) return
        index = (index + 1) % shots.size
        show()
    }

    private fun show() {
        val shot = shots[index]
        val t = anchor(shot.area, shot.scale, shot.reason, lens, startZoom, scanPose, focus)
        target = t
        // Without a gyroscope the frame stays put but still shows what to frame.
        guidance = guide(t, lens, startZoom, pose ?: scanPose, false)
        phase = Phase.GUIDING
    }

    /** After a manual zoom change: drop the frame and search again shortly. */
    fun rescan() {
        if (phase == Phase.SCANNING) return
        clear()
        scanned = false
        stillPose = pose
        stillSince = SystemClock.elapsedRealtime() + 500
    }

    /** Ends guidance. Automatic search resumes only after the direction changes. */
    fun clear() {
        pose?.let { scanPose = it }
        shots = emptyList()
        target = null
        guidance = null
        tip = null
        phase = Phase.IDLE
    }

    private companion object {
        /** Phone upright; used when there is no sensor. */
        val LEVEL = floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 1f, 0f)
    }
}

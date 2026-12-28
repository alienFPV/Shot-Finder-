package pl.shotfinder.app.camera

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

/** Phone pose from the gyroscope. It keeps the frame attached to the scene while you move the camera. */
class PoseTracker(context: Context) : SensorEventListener {
    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor = manager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        ?: manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    val available get() = sensor != null

    /** "Phone -> world" matrix, or null before the first reading. */
    @Volatile
    var pose: FloatArray? = null
        private set
    private var listener: ((FloatArray) -> Unit)? = null

    fun start(onPose: (FloatArray) -> Unit) {
        listener = onPose
        sensor?.let { manager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() {
        manager.unregisterListener(this)
        listener = null
    }

    override fun onSensorChanged(event: SensorEvent) {
        val matrix = FloatArray(9)
        SensorManager.getRotationMatrixFromVector(matrix, event.values)
        pose = matrix
        listener?.invoke(matrix)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

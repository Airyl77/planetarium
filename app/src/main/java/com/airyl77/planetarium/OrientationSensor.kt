package com.airyl77.planetarium

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import kotlin.math.cos
import kotlin.math.sin

/** Turns the fused motion sensors into the direction the back of the phone points at. */
class OrientationSensor(
    context: Context,
    private val displayRotation: () -> Int,
    private val onOrientation: (right: Vec3, forward: Vec3) -> Unit,
    private val onAccuracy: (reliable: Boolean) -> Unit,
) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val sensor = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        ?: manager.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
    private val matrix = FloatArray(9)
    private var declinationDeg = 0.0

    val available get() = sensor != null

    /** The sensors know magnetic north; the sky needs true north. */
    fun setPlace(latitude: Double, longitude: Double) {
        declinationDeg = GeomagneticField(latitude.toFloat(), longitude.toFloat(), 0f, System.currentTimeMillis())
            .declination.toDouble()
    }

    fun start() {
        sensor?.let { manager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() = manager.unregisterListener(this)

    override fun onSensorChanged(event: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(matrix, event.values)
        val (right, forward) = screenAxes(matrix, displayRotation(), declinationDeg)
        onOrientation(right, forward)
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
        onAccuracy(accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM)
    }

    companion object {
        /**
         * @param m row-major device-to-(east, magnetic north, up) rotation
         * @return the screen's right-hand direction and the viewing direction, relative to true north
         */
        fun screenAxes(m: FloatArray, rotation: Int, declinationDeg: Double): Pair<Vec3, Vec3> {
            val c = cos(declinationDeg * DEG)
            val s = sin(declinationDeg * DEG)
            fun axis(i: Int): Vec3 {
                val x = m[i].toDouble()
                val y = m[i + 3].toDouble()
                return Vec3(x * c + y * s, -x * s + y * c, m[i + 6].toDouble())
            }

            val right = when (rotation) {
                Surface.ROTATION_90 -> axis(1) * -1.0
                Surface.ROTATION_180 -> axis(0) * -1.0
                Surface.ROTATION_270 -> axis(1)
                else -> axis(0)
            }
            return Pair(right, axis(2) * -1.0)
        }
    }
}

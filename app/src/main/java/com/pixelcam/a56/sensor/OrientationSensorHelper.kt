package com.pixelcam.a56.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

class OrientationSensorHelper(
    context: Context,
    private val onUpdate: (rollDeg: Float, pitchDeg: Float, isSteady: Boolean) -> Unit
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private var lastMag = 9.81f
    private var steadyCounter = 0
    private var smoothRoll = 0f
    private var smoothPitch = 0f

    fun start() {
        accelSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ACCELEROMETER) return
        val ax = event.values[0]
        val ay = event.values[1]
        val az = event.values[2]

        // Roll (horizon tilt in portrait) & pitch (flat-lay detection)
        val roll = Math.toDegrees(atan2(ax.toDouble(), ay.toDouble())).toFloat()
        val pitch = Math.toDegrees(
            atan2(az.toDouble(), sqrt((ax * ax + ay * ay).toDouble()))
        ).toFloat()

        smoothRoll = smoothRoll * 0.8f + roll * 0.2f
        smoothPitch = smoothPitch * 0.8f + pitch * 0.2f

        val mag = sqrt(ax * ax + ay * ay + az * az)
        val delta = abs(mag - lastMag)
        lastMag = mag

        if (delta < 0.08f) {
            steadyCounter = (steadyCounter + 1).coerceAtMost(25)
        } else {
            steadyCounter = (steadyCounter - 3).coerceAtLeast(0)
        }

        onUpdate(smoothRoll, smoothPitch, steadyCounter >= 12)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

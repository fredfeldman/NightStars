// SPDX-FileCopyrightText: 2027 fredfeldman
// SPDX-License-Identifier: GPL-3.0-or-later

package com.nightstars.app

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.sqrt

/** Smoothed device orientation from the fused gyroscope/accelerometer/compass sensor. */
class Orientation(context: Context, private val onChange: (Mat3) -> Unit) : SensorEventListener {
    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val compass = manager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
    private val quaternion = FloatArray(4)
    private val sample = FloatArray(4)
    private val matrix = FloatArray(9)
    private var primed = false

    val available get() = sensor != null

    /** True when Android reports that the compass should be recalibrated. */
    var needsCalibration = false
        private set

    fun start() {
        primed = false
        manager.registerListener(this, sensor ?: return, SensorManager.SENSOR_DELAY_GAME)
        compass?.let { manager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }

    fun stop() = manager.unregisterListener(this)

    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type != Sensor.TYPE_ROTATION_VECTOR) return
        SensorManager.getQuaternionFromVector(sample, e.values)
        if (!primed) {
            sample.copyInto(quaternion)
            primed = true
        }
        // q and -q are the same rotation; blend along the shorter way round.
        var dot = 0f
        for (i in 0..3) dot += quaternion[i] * sample[i]
        val sign = if (dot < 0) -1 else 1
        var norm = 0f
        for (i in 0..3) {
            quaternion[i] += SMOOTHING * (sign * sample[i] - quaternion[i])
            norm += quaternion[i] * quaternion[i]
        }
        norm = sqrt(norm)
        for (i in 0..3) quaternion[i] /= norm
        // getRotationMatrixFromVector wants x, y, z, w; the quaternion is stored w first.
        SensorManager.getRotationMatrixFromVector(matrix,
            floatArrayOf(quaternion[1], quaternion[2], quaternion[3], quaternion[0]))
        onChange(Mat3(DoubleArray(9) { matrix[it].toDouble() }))
    }

    override fun onAccuracyChanged(s: Sensor, accuracy: Int) {
        if (s.type == Sensor.TYPE_MAGNETIC_FIELD) {
            needsCalibration = accuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW
        }
    }

    private companion object {
        const val SMOOTHING = 0.25f
    }
}

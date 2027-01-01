// SPDX-FileCopyrightText: 2027 fredfeldman
// SPDX-License-Identifier: GPL-3.0-or-later

package com.nightstars.app

import kotlin.math.cos
import kotlin.math.hypot

/**
 * Maps true East/North/Up directions to screen pixels for a portrait phone whose back camera
 * looks along the device's -Z axis. Device axes follow Android: +X right, +Y up, +Z out of the screen.
 */
class Projector {
    /** Camera centre and focal length, all in view pixels. */
    var centerX = 0f
    var centerY = 0f
    var focal = 1000f

    /** Degrees to add to a magnetic azimuth to get a true one. */
    var declination = 0.0

    /** User alignment: degrees the overlay is shifted clockwise in azimuth, and downwards. */
    var azimuthOffset = 0.0
    var altitudeOffset = 0.0

    /** Device to magnetic East/North/Up, as SensorManager.getRotationMatrixFromVector returns it. */
    var deviceToMagnetic = Mat3(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0))

    /** True East/North/Up to device axes, including all corrections. */
    var enuToDevice = deviceToMagnetic
        private set

    fun update() {
        // A positive rotation about Up lowers azimuth, hence the sign.
        val turn = Mat3.rotation(Z_AXIS, (declination - azimuthOffset) * RAD)
        val base = deviceToMagnetic.transposed() * turn
        val up = base * Z_AXIS
        val right = FORWARD.cross(up).let { if (it.length() < 0.05) X_AXIS else it.normalized() }
        enuToDevice = Mat3.rotation(right, -altitudeOffset * RAD) * base
    }

    /** Direction the centre of the camera is looking, in true East/North/Up. */
    fun lookDirection() = enuToDevice.transposed() * FORWARD

    /** Moves the alignment so the sky follows a finger dragged by ([dx], [dy]) pixels. */
    fun drag(dx: Float, dy: Float) {
        val up = enuToDevice * Z_AXIS
        val n = hypot(up.x, up.y)
        // Screen-space "up" in the sky; y is flipped because pixels grow downwards.
        val ux = if (n < 0.05) 0.0 else up.x / n
        val uy = if (n < 0.05) -1.0 else -up.y / n
        val along = dx * ux + dy * uy
        val across = dx * -uy + dy * ux
        val scale = cos(altitude(lookDirection()) * RAD).coerceAtLeast(0.2)
        azimuthOffset = (azimuthOffset + across / focal / RAD / scale).let { norm360(it + 180) - 180 }
        altitudeOffset = (altitudeOffset - along / focal / RAD).coerceIn(-30.0, 30.0)
        update()
    }

    fun screenX(device: Vec3) = (centerX + focal * device.x / -device.z).toFloat()
    fun screenY(device: Vec3) = (centerY - focal * device.y / -device.z).toFloat()

    companion object {
        val FORWARD = Vec3(0.0, 0.0, -1.0)

        /** Directions closer than this to the camera plane are treated as behind the viewer. */
        const val NEAR = 0.05
    }
}

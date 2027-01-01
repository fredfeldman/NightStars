// SPDX-FileCopyrightText: 2027 fredfeldman
// SPDX-License-Identifier: GPL-3.0-or-later

package com.nightstars.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import kotlin.math.acos
import kotlin.math.atan2

/** Reference values are worked examples from Meeus, "Astronomical Algorithms" (2nd ed.). */
class SkyMathTest {
    private fun jd(iso: String) = Astro.julianDay(Instant.parse(iso).toEpochMilli())
    private fun ra(v: Vec3) = norm360(atan2(v.y, v.x) / RAD)
    private fun separation(a: Vec3, b: Vec3) = acos(a.dot(b).coerceIn(-1.0, 1.0)) / RAD
    private fun enu(az: Double, alt: Double) = Vec3.fromDegrees(90 - az, alt)

    private val catalog = Catalog.load(
        File("src/main/assets/stars.tsv").inputStream(),
        File("src/main/assets/constellations.tsv").inputStream())

    private fun star(name: String) = catalog.stars.first { it.name == name }

    /** Upright phone, back camera facing magnetic north. */
    private fun northFacing() = Projector().apply {
        centerX = 500f; centerY = 1000f; focal = 1000f
        deviceToMagnetic = Mat3(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0, -1.0, 0.0, 1.0, 0.0))
        update()
    }

    @Test fun siderealTime() {
        assertEquals(197.693195, Astro.gmst(jd("1987-04-10T00:00:00Z")), 1e-4)
    }

    @Test fun horizontalCoordinates() {
        val v = Astro.equatorialToEnu(jd("1987-04-10T19:21:00Z"), 38.9213889, -77.0655556) *
            Vec3.fromDegrees(347.3193375, -6.719892)
        assertEquals(248.0337, azimuth(v), 0.01)
        assertEquals(15.1249, altitude(v), 0.01)
    }

    @Test fun precession() {
        val v = Astro.precession(2462088.69) * Vec3.fromDegrees(41.054063, 49.227750)
        assertEquals(41.547214, ra(v), 1e-3)
        assertEquals(49.348483, altitude(v), 1e-3)
    }

    @Test fun solarSystemPositions() {
        fun check(body: Body, time: String, ra: Double, dec: Double, tolerance: Double) {
            val error = separation(Astro.bodyEquatorial(body, jd(time)), Vec3.fromDegrees(ra, dec))
            assertTrue("$body is off by $error deg", error < tolerance)
        }
        check(Body.SUN, "1992-10-13T00:00:00Z", 198.38083, -7.78507, 0.05)
        check(Body.VENUS, "1992-12-20T00:00:00Z", 316.17291, -18.88801, 0.05)
        check(Body.MOON, "1992-04-12T00:00:00Z", 134.688470, 13.768368, 0.4)
    }

    @Test fun greatConjunctionOf2020() {
        val t = jd("2020-12-21T18:20:00Z")
        val gap = separation(Astro.bodyEquatorial(Body.JUPITER, t), Astro.bodyEquatorial(Body.SATURN, t))
        assertTrue("gap $gap", gap < 0.3)
    }

    @Test fun catalogIsComplete() {
        assertTrue(catalog.stars.size > 4500)
        assertTrue(catalog.constellations.size >= 88)
        assertEquals("Sirius", catalog.stars.first().name)
        assertEquals("Canis Major", catalog.stars.first().constellation)
        assertTrue(separation(star("Vega").j2000, Vec3.fromDegrees(279.2347, 38.7837)) < 0.01)
    }

    @Test fun polarisStaysAboveNorth() {
        for (hour in 0..23 step 6) {
            val t = jd("2027-01-01T%02d:00:00Z".format(hour))
            val v = Astro.equatorialToEnu(t, 47.6, -122.3) * (Astro.precession(t) * star("Polaris").j2000)
            assertTrue(separation(v, enu(0.0, 47.6)) < 1.0)
        }
    }

    @Test fun projectionPutsEastRightAndSkyUp() {
        val p = northFacing()
        val north = p.enuToDevice * enu(0.0, 0.0)
        assertEquals(500f, p.screenX(north), 0.1f)
        assertEquals(1000f, p.screenY(north), 0.1f)
        val northEastHigh = p.enuToDevice * enu(10.0, 10.0)
        assertTrue(p.screenX(northEastHigh) > 600)
        assertTrue(p.screenY(northEastHigh) < 900)
        assertTrue((p.enuToDevice * enu(180.0, 0.0)).z > 0)
    }

    @Test fun declinationTurnsMagneticIntoTrue() {
        val p = northFacing().apply { declination = 15.0; update() }
        assertEquals(15.0, azimuth(p.lookDirection()), 1e-6)
    }

    @Test fun draggingMovesSkyWithFinger() {
        // Upright, and rolled a quarter turn so the sky's "up" is along the screen's X axis.
        val upright = northFacing()
        val rolled = northFacing().apply {
            deviceToMagnetic = deviceToMagnetic * Mat3.rotation(Z_AXIS, 90 * RAD)
            update()
        }
        for (p in listOf(upright, rolled)) {
            val target = p.lookDirection()
            p.drag(40f, 25f)
            val v = p.enuToDevice * target
            assertEquals(540f, p.screenX(v), 1f)
            assertEquals(1025f, p.screenY(v), 1f)
        }
    }
}

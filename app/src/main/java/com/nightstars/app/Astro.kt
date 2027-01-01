// SPDX-FileCopyrightText: 2027 fredfeldman
// SPDX-License-Identifier: GPL-3.0-or-later

package com.nightstars.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** 3-vector. Sky directions are unit length. */
class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    fun length() = sqrt(x * x + y * y + z * z)
    fun normalized() = length().let { Vec3(x / it, y / it, z / it) }
    fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)

    companion object {
        /** From right ascension/declination (or any longitude/latitude pair) in degrees. */
        fun fromDegrees(lon: Double, lat: Double): Vec3 {
            val l = lon * RAD
            val b = lat * RAD
            return Vec3(cos(b) * cos(l), cos(b) * sin(l), sin(b))
        }
    }
}

/** Row-major 3x3 matrix. */
class Mat3(val m: DoubleArray) {
    operator fun times(v: Vec3) = Vec3(
        m[0] * v.x + m[1] * v.y + m[2] * v.z,
        m[3] * v.x + m[4] * v.y + m[5] * v.z,
        m[6] * v.x + m[7] * v.y + m[8] * v.z,
    )

    operator fun times(o: Mat3) = Mat3(DoubleArray(9) { i ->
        val r = i / 3 * 3
        val c = i % 3
        m[r] * o.m[c] + m[r + 1] * o.m[c + 3] + m[r + 2] * o.m[c + 6]
    })

    fun transposed() = Mat3(doubleArrayOf(m[0], m[3], m[6], m[1], m[4], m[7], m[2], m[5], m[8]))

    companion object {
        /** Right-handed rotation by [angle] radians about the unit vector [a]. */
        fun rotation(a: Vec3, angle: Double): Mat3 {
            val c = cos(angle)
            val s = sin(angle)
            val t = 1 - c
            return Mat3(doubleArrayOf(
                t * a.x * a.x + c, t * a.x * a.y - s * a.z, t * a.x * a.z + s * a.y,
                t * a.x * a.y + s * a.z, t * a.y * a.y + c, t * a.y * a.z - s * a.x,
                t * a.x * a.z - s * a.y, t * a.y * a.z + s * a.x, t * a.z * a.z + c,
            ))
        }
    }
}

const val RAD = PI / 180
val X_AXIS = Vec3(1.0, 0.0, 0.0)
val Y_AXIS = Vec3(0.0, 1.0, 0.0)
val Z_AXIS = Vec3(0.0, 0.0, 1.0)

fun norm360(d: Double) = ((d % 360) + 360) % 360

/** Azimuth (degrees clockwise from true north) of an East/North/Up vector. */
fun azimuth(enu: Vec3) = norm360(atan2(enu.x, enu.y) / RAD)

fun altitude(enu: Vec3) = asin(enu.z.coerceIn(-1.0, 1.0)) / RAD

enum class Body(val label: String, val magnitude: Double) {
    SUN("Sun", -26.7), MOON("Moon", -12.0), MERCURY("Mercury", 0.0), VENUS("Venus", -4.1),
    MARS("Mars", 0.7), JUPITER("Jupiter", -2.2), SATURN("Saturn", 0.7),
}

/**
 * Low-precision positional astronomy. Everything here is good to well under half a degree,
 * which is far tighter than a phone compass.
 */
object Astro {
    private const val OBLIQUITY_J2000 = 23.43928

    fun julianDay(epochMillis: Long) = epochMillis / 86_400_000.0 + 2_440_587.5

    private fun centuries(jd: Double) = (jd - 2_451_545.0) / 36_525

    /** Greenwich mean sidereal time in degrees. */
    fun gmst(jd: Double) = norm360(280.46061837 + 360.98564736629 * (jd - 2_451_545.0))

    /** Rotates J2000 equatorial vectors to the equator and equinox of date. */
    fun precession(jd: Double): Mat3 {
        val t = centuries(jd)
        val zeta = (2306.2181 * t + 0.30188 * t * t) / 3600 * RAD
        val z = (2306.2181 * t + 1.09468 * t * t) / 3600 * RAD
        val theta = (2004.3109 * t - 0.42665 * t * t) / 3600 * RAD
        return Mat3.rotation(Z_AXIS, z) * Mat3.rotation(Y_AXIS, -theta) * Mat3.rotation(Z_AXIS, zeta)
    }

    /** Rotates equatorial-of-date vectors into local East/North/Up. */
    fun equatorialToEnu(jd: Double, latDeg: Double, lonDeg: Double): Mat3 {
        val lst = (gmst(jd) + lonDeg) * RAD
        val lat = latDeg * RAD
        return Mat3(doubleArrayOf(
            -sin(lst), cos(lst), 0.0,
            -sin(lat) * cos(lst), -sin(lat) * sin(lst), cos(lat),
            cos(lat) * cos(lst), cos(lat) * sin(lst), sin(lat),
        ))
    }

    /** Direction of a solar-system body in local East/North/Up. */
    fun bodyEnu(body: Body, jd: Double, latDeg: Double, lonDeg: Double): Vec3 {
        val enu = equatorialToEnu(jd, latDeg, lonDeg) * bodyEquatorial(body, jd)
        if (body != Body.MOON) return enu
        // The Moon is close enough that standing on the surface shifts it by up to a degree.
        val distance = 1 / sin(moonParallax(jd) * RAD)
        return Vec3(enu.x * distance, enu.y * distance, enu.z * distance - 1).normalized()
    }

    /** Geocentric unit vector, equator of date. */
    fun bodyEquatorial(body: Body, jd: Double): Vec3 {
        if (body == Body.MOON) {
            return Mat3.rotation(X_AXIS, OBLIQUITY_J2000 * RAD) * moonEcliptic(jd)
        }
        val earth = heliocentric(EARTH, jd)
        val ecliptic = when (body) {
            Body.SUN -> Vec3(0.0, 0.0, 0.0) - earth
            else -> heliocentric(PLANETS.getValue(body), jd) - earth
        }
        return precession(jd) * (Mat3.rotation(X_AXIS, OBLIQUITY_J2000 * RAD) * ecliptic.normalized())
    }

    private fun sinD(d: Double) = sin(d * RAD)
    private fun cosD(d: Double) = cos(d * RAD)

    /** Astronomical Almanac low-precision series, ecliptic of date. */
    private fun moonEcliptic(jd: Double): Vec3 {
        val t = centuries(jd)
        val lon = 218.32 + 481267.881 * t +
            6.29 * sinD(135.0 + 477198.87 * t) - 1.27 * sinD(259.3 - 413335.36 * t) +
            0.66 * sinD(235.7 + 890534.22 * t) + 0.21 * sinD(269.9 + 954397.74 * t) -
            0.19 * sinD(357.5 + 35999.05 * t) - 0.11 * sinD(186.5 + 966404.03 * t)
        val lat = 5.13 * sinD(93.3 + 483202.02 * t) + 0.28 * sinD(228.2 + 960400.89 * t) -
            0.28 * sinD(318.3 + 6003.15 * t) - 0.17 * sinD(217.6 - 407332.21 * t)
        return Vec3.fromDegrees(lon, lat)
    }

    private fun moonParallax(jd: Double): Double {
        val t = centuries(jd)
        return 0.9508 + 0.0518 * cosD(135.0 + 477198.87 * t) + 0.0095 * cosD(259.3 - 413335.36 * t) +
            0.0078 * cosD(235.7 + 890534.22 * t) + 0.0028 * cosD(269.9 + 954397.74 * t)
    }

    /**
     * JPL approximate Keplerian elements (Standish, valid 1800-2050): value and rate per century
     * for semi-major axis, eccentricity, inclination, mean longitude, perihelion longitude, node.
     */
    private val EARTH = doubleArrayOf(
        1.00000261, 0.00000562, 0.01671123, -0.00004392, -0.00001531, -0.01294668,
        100.46457166, 35999.37244981, 102.93768193, 0.32327364, 0.0, 0.0)
    private val PLANETS = mapOf(
        Body.MERCURY to doubleArrayOf(
            0.38709927, 0.00000037, 0.20563593, 0.00001906, 7.00497902, -0.00594749,
            252.25032350, 149472.67411175, 77.45779628, 0.16047689, 48.33076593, -0.12534081),
        Body.VENUS to doubleArrayOf(
            0.72333566, 0.00000390, 0.00677672, -0.00004107, 3.39467605, -0.00078890,
            181.97909950, 58517.81538729, 131.60246718, 0.00268329, 76.67984255, -0.27769418),
        Body.MARS to doubleArrayOf(
            1.52371034, 0.00001847, 0.09339410, 0.00007882, 1.84969142, -0.00813131,
            -4.55343205, 19140.30268499, -23.94362959, 0.44441088, 49.55953891, -0.29257343),
        Body.JUPITER to doubleArrayOf(
            5.20288700, -0.00011607, 0.04838624, -0.00013253, 1.30439695, -0.00183714,
            34.39644051, 3034.74612775, 14.72847983, 0.21252668, 100.47390909, 0.20469106),
        Body.SATURN to doubleArrayOf(
            9.53667594, -0.00125060, 0.05386179, -0.00050991, 2.48599187, 0.00193609,
            49.95424423, 1222.49362201, 92.59887831, -0.41897216, 113.66242448, -0.28867794),
    )

    /** Heliocentric position in AU, J2000 ecliptic. */
    private fun heliocentric(el: DoubleArray, jd: Double): Vec3 {
        val t = centuries(jd)
        fun at(i: Int) = el[2 * i] + el[2 * i + 1] * t
        val a = at(0)
        val e = at(1)
        val perihelion = at(4)
        val node = at(5)
        val meanAnomaly = norm360(at(3) - perihelion) * RAD
        var ecc = meanAnomaly + e * sin(meanAnomaly)
        do {
            val step = (ecc - e * sin(ecc) - meanAnomaly) / (1 - e * cos(ecc))
            ecc -= step
        } while (abs(step) > 1e-9)
        val inPlane = Vec3(a * (cos(ecc) - e), a * sqrt(1 - e * e) * sin(ecc), 0.0)
        return Mat3.rotation(Z_AXIS, node * RAD) * (Mat3.rotation(X_AXIS, at(2) * RAD) *
            (Mat3.rotation(Z_AXIS, (perihelion - node) * RAD) * inPlane))
    }
}

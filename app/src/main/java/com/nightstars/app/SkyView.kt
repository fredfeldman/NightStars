// SPDX-FileCopyrightText: 2027 fredfeldman
// SPDX-License-Identifier: GPL-3.0-or-later

package com.nightstars.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/** Draws the sky over the camera picture and handles tapping, pinching and aligning. */
class SkyView(context: Context) : View(context) {
    val projector = Projector()
    var catalog: Catalog? = null
    var onSelect: (SkyObject?) -> Unit = {}
    var onZoom: (Float) -> Unit = {}
    var aligning = false
    var selected: SkyObject? = null
        set(value) {
            field = value
            invalidate()
        }

    /** Focal length of the camera picture, or null when drawing a plain sky. */
    var cameraFocal: Float? = null
        set(value) {
            field = value
            setZoom(zoom)
        }
    var maxCameraZoom = 1f
    var zoom = 1f
        private set

    private var skyToEnu: Mat3? = null
    private var bodyPositions = emptyMap<Body, Vec3>()

    private val dp = resources.displayMetrics.density
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = stroke(0xFF9DB4F0.toInt(), 1.2f)
    private val horizonPaint = stroke(0xB06FCF97.toInt(), 1.5f)
    private val markPaint = stroke(GOLD, 2f)
    private val starText = text(0xFFE8EEFF.toInt(), 12f)
    private val bodyText = text(GOLD, 13f)
    private val constellationText = text(0xFF9DB4F0.toInt(), 12f).apply { letterSpacing = 0.12f }
    private val compassText = text(0xFF8FE3B0.toInt(), 14f)
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GOLD }
    private val arrow = Path()
    private val usedLabels = ArrayList<RectF>()

    private fun stroke(c: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = c
        style = Paint.Style.STROKE
        strokeWidth = width * dp
    }

    private fun text(c: Int, size: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = c
        textSize = size * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
        setShadowLayer(3 * dp, 0f, 0f, Color.BLACK)
    }

    /** Recomputes where everything is; call about once a second. */
    fun updateSky(jd: Double, lat: Double, lon: Double) {
        skyToEnu = Astro.equatorialToEnu(jd, lat, lon) * Astro.precession(jd)
        bodyPositions = Body.entries.associateWith { Astro.bodyEnu(it, jd, lat, lon) }
        invalidate()
    }

    /** Current true East/North/Up direction, or null while the location is unknown. */
    fun positionOf(o: SkyObject): Vec3? = when (o) {
        is Star -> skyToEnu?.times(o.j2000)
        is Constellation -> skyToEnu?.times(o.labelAt)
        is SolarBody -> bodyPositions[o.body]
    }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) = setZoom(zoom)

    private fun setZoom(z: Float) {
        val camera = cameraFocal
        zoom = if (camera != null) z.coerceIn(1f, maxCameraZoom.coerceAtLeast(1f)) else z.coerceIn(0.6f, 10f)
        projector.centerX = width / 2f
        projector.centerY = height / 2f
        val plain = height / 2f / tan(DEFAULT_FOV / 2 * RAD).toFloat()
        projector.focal = (camera ?: plain) * zoom
        onZoom(zoom)
        invalidate()
    }

    private val scaleDetector = ScaleGestureDetector(context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                setZoom(zoom * d.scaleFactor)
                return true
            }
        })

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            onSelect(nearest(e.x, e.y))
            performClick()
            return true
        }

        override fun onScroll(a: MotionEvent?, e: MotionEvent, dx: Float, dy: Float): Boolean {
            if (aligning && e.pointerCount == 1 && !scaleDetector.isInProgress) {
                projector.drag(-dx, -dy)
                invalidate()
            }
            return true
        }
    })

    @Suppress("ClickableViewAccessibility") // performClick is called from onSingleTapUp.
    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(e)
        gestures.onTouchEvent(e)
        return true
    }

    private fun nearest(x: Float, y: Float): SkyObject? {
        val c = catalog ?: return null
        var best: SkyObject? = null
        var bestScore = 32 * dp
        fun consider(o: SkyObject, magnitude: Double) {
            val enu = positionOf(o) ?: return
            if (enu.z < 0) return
            val v = projector.enuToDevice * enu
            if (v.z > -Projector.NEAR) return
            // Among close neighbours prefer the brighter one: that is what the user sees.
            val score = hypot(projector.screenX(v) - x, projector.screenY(v) - y) +
                magnitude.coerceIn(-2.0, 6.0).toFloat() * 3 * dp
            if (score < bestScore) {
                best = o
                bestScore = score
            }
        }
        c.stars.forEach { consider(it, it.magnitude) }
        c.bodies.forEach { consider(it, it.body.magnitude) }
        return best
    }

    override fun onDraw(canvas: Canvas) {
        val c = catalog ?: return
        val enuFromSky = skyToEnu ?: return
        val toDevice = projector.enuToDevice
        val skyToDevice = toDevice * enuFromSky
        usedLabels.clear()

        drawHorizon(canvas, toDevice)
        for (con in c.constellations) {
            linePaint.color = if (con === selected) GOLD else 0xFF9DB4F0.toInt()
            for (line in con.lines) {
                for (i in 1 until line.size) {
                    val up = (enuFromSky * line[i - 1]).z >= 0 || (enuFromSky * line[i]).z >= 0
                    linePaint.alpha = if (up) 140 else 40
                    segment(canvas, skyToDevice * line[i - 1], skyToDevice * line[i], linePaint)
                }
            }
        }
        // Brightest things claim their label space first.
        for (b in c.bodies) drawBody(canvas, b.body, toDevice)
        drawStars(canvas, c, enuFromSky, skyToDevice)
        for (con in c.constellations) {
            if ((enuFromSky * con.labelAt).z < 0) continue
            onScreen(skyToDevice * con.labelAt) { x, y -> label(canvas, con.name.uppercase(), x, y, constellationText) }
        }
        selected?.let { o -> positionOf(o)?.let { drawMarker(canvas, toDevice * it) } }
    }

    private fun drawStars(canvas: Canvas, c: Catalog, enuFromSky: Mat3, skyToDevice: Mat3) {
        val labelLimit = 2.6 + 1.5 * ln(zoom.toDouble()).coerceAtLeast(0.0)
        for (s in c.stars) onScreen(skyToDevice * s.j2000) { x, y ->
            val up = (enuFromSky * s.j2000).z >= 0
            starPaint.color = starColor(s.colorIndex)
            starPaint.alpha = if (up) (255 - s.magnitude * 22).toInt().coerceIn(110, 255) else 50
            val r = (4.6 - 0.68 * s.magnitude).coerceIn(0.9, 6.0).toFloat() * dp
            canvas.drawCircle(x, y, r, starPaint)
            if (up && s.name.isNotEmpty() && (s.magnitude < labelLimit || s === selected)) {
                label(canvas, s.name, x, y + r + 14 * dp, starText)
            }
        }
    }

    private fun drawBody(canvas: Canvas, body: Body, toDevice: Mat3) {
        val enu = bodyPositions[body] ?: return
        onScreen(toDevice * enu) { x, y ->
            val r = when (body) {
                // The real discs are half a degree wide; never draw them smaller than a bright planet.
                Body.SUN, Body.MOON -> (projector.focal * tan(0.26 * RAD)).toFloat().coerceAtLeast(9 * dp)
                else -> 5.5f * dp
            }
            starPaint.color = when (body) {
                Body.SUN -> 0xFFFFD84A.toInt()
                Body.MOON -> 0xFFE6E6DC.toInt()
                Body.MARS -> 0xFFFF9166.toInt()
                else -> 0xFFFFE9BD.toInt()
            }
            starPaint.alpha = if (enu.z >= 0) 230 else 60
            canvas.drawCircle(x, y, r, starPaint)
            if (enu.z >= 0) label(canvas, body.label, x, y + r + 15 * dp, bodyText)
        }
    }

    private fun drawHorizon(canvas: Canvas, toDevice: Mat3) {
        var previous = toDevice * horizon(0)
        for (az in 5..360 step 5) {
            val next = toDevice * horizon(az)
            segment(canvas, previous, next, horizonPaint)
            previous = next
        }
        COMPASS_POINTS.forEachIndexed { i, name ->
            onScreen(toDevice * horizon(i * 45)) { x, y -> label(canvas, name, x, y - 6 * dp, compassText) }
        }
    }

    private fun horizon(az: Int) = Vec3(sin(az * RAD), cos(az * RAD), 0.0)

    /** Circles the selected object, or points towards it when it is out of view. */
    private fun drawMarker(canvas: Canvas, v: Vec3) {
        val x = projector.screenX(v)
        val y = projector.screenY(v)
        if (v.z < -Projector.NEAR && x in 0f..width.toFloat() && y in 0f..height.toFloat()) {
            canvas.drawCircle(x, y, 20 * dp, markPaint)
            return
        }
        val angle = atan2(-v.y, v.x)
        val radius = min(width, height) * 0.3f
        canvas.save()
        canvas.translate(projector.centerX, projector.centerY)
        canvas.rotate((angle / RAD).toFloat())
        arrow.rewind()
        arrow.moveTo(radius + 24 * dp, 0f)
        arrow.lineTo(radius, -14 * dp)
        arrow.lineTo(radius + 7 * dp, 0f)
        arrow.lineTo(radius, 14 * dp)
        arrow.close()
        canvas.drawPath(arrow, arrowPaint)
        canvas.restore()
        val away = acos((-v.z).coerceIn(-1.0, 1.0)) / RAD
        val inner = radius - 24 * dp
        canvas.drawText("%.0f°".format(away), projector.centerX + inner * cos(angle).toFloat(),
            projector.centerY + inner * sin(angle).toFloat() + 5 * dp, bodyText)
    }

    private inline fun onScreen(v: Vec3, draw: (Float, Float) -> Unit) {
        if (v.z > -Projector.NEAR) return
        val x = projector.screenX(v)
        val y = projector.screenY(v)
        val margin = 20 * dp
        if (x > -margin && y > -margin && x < width + margin && y < height + margin) draw(x, y)
    }

    /** Great circles project to straight lines, so only the part behind the viewer needs cutting. */
    private fun segment(canvas: Canvas, a: Vec3, b: Vec3, paint: Paint) {
        val near = -Projector.NEAR
        if (a.z > near && b.z > near) return
        fun clip(v: Vec3, other: Vec3): Vec3 {
            if (v.z <= near) return v
            val t = (near - v.z) / (other.z - v.z)
            return Vec3(v.x + t * (other.x - v.x), v.y + t * (other.y - v.y), near)
        }
        val p = clip(a, b)
        val q = clip(b, a)
        canvas.drawLine(projector.screenX(p), projector.screenY(p), projector.screenX(q), projector.screenY(q), paint)
    }

    private fun label(canvas: Canvas, text: String, x: Float, baseline: Float, paint: Paint) {
        val half = paint.measureText(text) / 2
        val box = RectF(x - half, baseline - paint.textSize, x + half, baseline + 3 * dp)
        if (usedLabels.any { RectF.intersects(it, box) }) return
        usedLabels += box
        canvas.drawText(text, x, baseline, paint)
    }

    /** Approximate visible tint for a B-V colour index. */
    private fun starColor(bv: Double) = when {
        bv < 0.0 -> 0xFFB4CCFF.toInt()
        bv < 0.3 -> 0xFFDCE6FF.toInt()
        bv < 0.6 -> 0xFFFFFFFF.toInt()
        bv < 1.0 -> 0xFFFFF1D6.toInt()
        bv < 1.4 -> 0xFFFFDBAA.toInt()
        else -> 0xFFFFBE8C.toInt()
    }

    companion object {
        const val GOLD = 0xFFFFD27A.toInt()
        private const val DEFAULT_FOV = 65.0
        private val COMPASS_POINTS = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")

        fun compassPoint(azimuth: Double) = COMPASS_POINTS[((azimuth + 22.5) / 45).toInt() % 8]
    }
}

// SPDX-FileCopyrightText: 2027 fredfeldman
// SPDX-License-Identifier: GPL-3.0-or-later

package com.nightstars.app

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.CAMERA
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.hardware.GeomagneticField
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.view.View.GONE
import android.view.View.VISIBLE
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var sky: SkyView
    private lateinit var cameraView: TextureView
    private lateinit var camera: CameraPreview
    private lateinit var orientation: Orientation
    private lateinit var catalog: Catalog

    private lateinit var heading: TextView
    private lateinit var notice: TextView
    private lateinit var card: TextView
    private lateinit var alignButton: TextView
    private lateinit var cameraButton: TextView
    private lateinit var redButton: TextView

    private val prefs by lazy { getSharedPreferences("nightstars", MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())
    private var latitude: Double? = null
    private var longitude = 0.0
    private var manualLocation = false
    private var cameraOn = true
    private var redMode = false

    private val tick = object : Runnable {
        override fun run() {
            refreshSky()
            handler.postDelayed(this, 1000)
        }
    }

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(l: Location) = useLocation(l.latitude, l.longitude)
        override fun onProviderDisabled(provider: String) = Unit
        override fun onProviderEnabled(provider: String) = Unit
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setDecorFitsSystemWindows(false)
        catalog = Catalog.load(assets.open("stars.tsv"), assets.open("constellations.tsv"))
        buildUi()
        orientation = Orientation(this) {
            sky.projector.deviceToMagnetic = it
            sky.projector.update()
            sky.invalidate()
        }
        camera = CameraPreview(cameraView).apply {
            onFocalLength = { focal ->
                // Slightly dimmed so the overlay stays readable against a bright scene.
                cameraView.alpha = if (focal == null) 0f else 0.7f
                sky.maxCameraZoom = maxZoom
                sky.cameraFocal = focal
            }
        }
        sky.onZoom = { camera.setZoom(it) }
        sky.onSelect = ::select

        manualLocation = prefs.getBoolean("manual", false)
        if (prefs.contains("lat")) {
            setPosition(prefs.getFloat("lat", 0f).toDouble(), prefs.getFloat("lon", 0f).toDouble())
        }
        val missing = listOf(CAMERA, ACCESS_COARSE_LOCATION).filterNot(::granted)
        if (state == null && missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)
    }

    override fun onResume() {
        super.onResume()
        orientation.start()
        if (cameraOn && granted(CAMERA)) camera.start()
        startLocation()
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        orientation.stop()
        camera.stop()
        getSystemService(LocationManager::class.java).removeUpdates(locationListener)
        super.onPause()
    }

    // Permission results are followed by onResume, which starts whatever was just allowed.

    private fun granted(permission: String) = checkSelfPermission(permission) == PERMISSION_GRANTED

    // ---- Location ----

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (manualLocation || !granted(ACCESS_COARSE_LOCATION)) return
        val manager = getSystemService(LocationManager::class.java)
        for (provider in manager.getProviders(true)) {
            try {
                manager.getLastKnownLocation(provider)?.let { if (latitude == null) useLocation(it.latitude, it.longitude) }
                manager.requestLocationUpdates(provider, 60_000L, 1000f, locationListener, mainLooper)
            } catch (_: SecurityException) {
                // This provider needs precise location, which the app does not ask for.
            }
        }
    }

    private fun useLocation(lat: Double, lon: Double) {
        setPosition(lat, lon)
        prefs.edit().putFloat("lat", lat.toFloat()).putFloat("lon", lon.toFloat())
            .putBoolean("manual", manualLocation).apply()
        refreshSky()
    }

    private fun setPosition(lat: Double, lon: Double) {
        latitude = lat
        longitude = lon
        sky.projector.declination = GeomagneticField(
            lat.toFloat(), lon.toFloat(), 0f, System.currentTimeMillis()).declination.toDouble()
        sky.projector.update()
    }

    private fun askLocation() {
        fun field(hintText: String, value: Double?) = EditText(this).apply {
            hint = hintText
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or
                InputType.TYPE_NUMBER_FLAG_SIGNED
            value?.let { setText("%.3f".format(java.util.Locale.ROOT, it)) }
        }
        val lat = field("Latitude, south is negative", latitude)
        val lon = field("Longitude, west is negative", latitude?.let { longitude })
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(lat)
            addView(lon)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Your location")
            .setView(box)
            .setPositiveButton("Save", null)
            .setNeutralButton("Use phone location") { _, _ ->
                manualLocation = false
                prefs.edit().putBoolean("manual", false).apply()
                latitude = null
                when {
                    granted(ACCESS_COARSE_LOCATION) -> startLocation()
                    shouldShowRequestPermissionRationale(ACCESS_COARSE_LOCATION) ->
                        requestPermissions(arrayOf(ACCESS_COARSE_LOCATION), 1)
                    else -> openAppSettings()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val a = lat.text.toString().toDoubleOrNull()?.takeIf { it in -90.0..90.0 }
            val b = lon.text.toString().toDoubleOrNull()?.takeIf { it in -180.0..180.0 }
            if (a == null) lat.error = "Enter a number from -90 to 90"
            if (b == null) lon.error = "Enter a number from -180 to 180"
            if (a != null && b != null) {
                manualLocation = true
                getSystemService(LocationManager::class.java).removeUpdates(locationListener)
                useLocation(a, b)
                dialog.dismiss()
            }
        }
    }

    private fun openAppSettings() = startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

    // ---- Updating ----

    private fun refreshSky() {
        latitude?.let { sky.updateSky(Astro.julianDay(System.currentTimeMillis()), it, longitude) }
        val look = sky.projector.lookDirection()
        val az = azimuth(look)
        val alt = altitude(look)
        heading.text = "Facing ${SkyView.compassPoint(az)} ${az.toInt()}°  ·  " +
            "${Math.abs(alt).toInt()}° ${if (alt >= 0) "up" else "down"}"
        val message = when {
            !orientation.available -> "This phone has no orientation sensor, so the sky can't follow it."
            latitude == null -> "Waiting for your location. Tap to enter it yourself."
            sky.aligning -> "Drag the sky until a star or the Moon sits on the real one. Tap here to reset."
            orientation.needsCalibration -> "Compass is unsure. Wave the phone in a figure 8, away from metal."
            alt < -25 -> "You are looking at the ground. Raise the phone towards the sky."
            else -> null
        }
        notice.text = message
        notice.visibility = if (message == null) GONE else VISIBLE
        sky.selected?.let(::describe)
    }

    private fun select(o: SkyObject?) {
        sky.selected = o
        card.visibility = if (o == null) GONE else VISIBLE
        o?.let(::describe)
    }

    private fun describe(o: SkyObject) {
        val about = when (o) {
            is Star -> listOf(o.designation.takeIf { o.name.isNotEmpty() }, "star in ${o.constellation}",
                "magnitude %.1f".format(o.magnitude)).filterNotNull().joinToString("  ·  ")
            is Constellation -> "Constellation  ·  ${o.meaning}"
            is SolarBody -> when (o.body) {
                Body.SUN -> "Never look at the Sun through a lens"
                Body.MOON -> "Earth's moon"
                else -> "Planet"
            }
        }
        val where = sky.positionOf(o)?.let {
            val alt = altitude(it)
            val az = azimuth(it)
            val side = "${SkyView.compassPoint(az)} (${az.toInt()}°)"
            if (alt >= 0) "${alt.toInt()}° above the horizon, $side" else "Below the horizon right now, $side"
        } ?: "Position unknown until your location is set"
        card.text = "${o.title}\n$about\n$where"
    }

    // ---- Interface ----

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun panel(color: Int = 0xCC0B1228.toInt()) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(14).toFloat()
    }

    private fun label(size: Float) = TextView(this).apply {
        textSize = size
        setTextColor(Color.WHITE)
        background = panel()
        setPadding(dp(14), dp(10), dp(14), dp(10))
    }

    private fun button(name: String, onClick: () -> Unit) = label(14f).apply {
        text = name
        gravity = Gravity.CENTER
        minHeight = dp(48)
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun highlight(button: TextView, on: Boolean) {
        button.background = panel(if (on) SkyView.GOLD else 0xCC0B1228.toInt())
        button.setTextColor(if (on) Color.BLACK else Color.WHITE)
        button.isSelected = on
    }

    private fun buildUi() {
        cameraView = TextureView(this).apply { alpha = 0f }
        sky = SkyView(this).also { it.catalog = catalog }
        heading = label(15f).apply {
            setOnClickListener { askLocation() }
            contentDescription = "Viewing direction. Tap to set your location"
        }
        notice = label(13f).apply {
            visibility = GONE
            setOnClickListener {
                if (latitude == null) askLocation() else if (sky.aligning) {
                    sky.projector.azimuthOffset = 0.0
                    sky.projector.altitudeOffset = 0.0
                    sky.projector.update()
                    sky.invalidate()
                }
            }
        }
        card = label(14f).apply {
            visibility = GONE
            setLineSpacing(dp(3).toFloat(), 1f)
            setOnClickListener { select(null) }
        }
        alignButton = button("Align") {
            sky.aligning = !sky.aligning
            highlight(alignButton, sky.aligning)
            refreshSky()
        }
        cameraButton = button("Camera", ::toggleCamera)
        redButton = button("Red light", ::toggleRed)
        highlight(cameraButton, cameraOn && granted(CAMERA))

        val buttons = LinearLayout(this)
        for (b in listOf(button("Find", ::showFinder), alignButton, cameraButton, redButton)) {
            b.setPadding(dp(4), dp(10), dp(4), dp(10))
            buttons.addView(b, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(heading, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            addView(notice, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                setMargins(dp(3), 0, dp(3), dp(8))
            })
            addView(buttons)
        }
        root = FrameLayout(this).apply {
            addView(cameraView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(sky, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(top, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))
            addView(bottom, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
            setOnApplyWindowInsetsListener { _, insets ->
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                top.setPadding(i.left + dp(12), i.top + dp(8), i.right + dp(12), 0)
                bottom.setPadding(i.left + dp(9), 0, i.right + dp(9), i.bottom + dp(12))
                insets
            }
        }
        setContentView(root)
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        highlight(cameraButton, cameraOn && granted(CAMERA))
    }

    private fun toggleCamera() {
        if (!granted(CAMERA)) {
            cameraOn = true
            if (shouldShowRequestPermissionRationale(CAMERA)) requestPermissions(arrayOf(CAMERA), 1) else openAppSettings()
            return
        }
        cameraOn = !cameraOn
        if (cameraOn) camera.start() else camera.stop()
        highlight(cameraButton, cameraOn)
    }

    /** Shows everything in dim red, which spares dark-adapted eyes. */
    private fun toggleRed() {
        redMode = !redMode
        if (redMode) {
            val red = ColorMatrix(floatArrayOf(
                0.25f, 0.45f, 0.1f, 0f, 0f,
                0f, 0f, 0f, 0f, 0f,
                0f, 0f, 0f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f))
            root.setLayerType(View.LAYER_TYPE_HARDWARE, Paint().apply { colorFilter = ColorMatrixColorFilter(red) })
            root.setBackgroundColor(Color.BLACK)
        } else {
            root.setLayerType(View.LAYER_TYPE_NONE, null)
            root.background = null
        }
        highlight(redButton, redMode)
    }

    private fun showFinder() {
        class Row(val item: SkyObject) {
            override fun toString(): String {
                val kind = when (item) {
                    is Star -> "star"
                    is Constellation -> "constellation"
                    is SolarBody -> if (item.body == Body.SUN || item.body == Body.MOON) "" else "planet"
                }
                val down = sky.positionOf(item)?.let { it.z < 0 } == true
                return listOf(item.title, kind, if (down) "below horizon" else "")
                    .filter(String::isNotEmpty).joinToString("  ·  ")
            }
        }
        val all = (catalog.bodies + catalog.constellations.sortedBy { it.name } +
            catalog.stars.filter { it.name.isNotEmpty() }).map(::Row)
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, all.toMutableList())
        val search = EditText(this).apply {
            hint = "Star, planet or constellation"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine = true
        }
        val list = ListView(this).apply { this.adapter = adapter }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), 0)
            addView(search)
            addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        val dialog = AlertDialog.Builder(this).setTitle("Find in the sky").setView(box)
            .setNegativeButton("Close", null).show()
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable) {
                adapter.clear()
                adapter.addAll(all.filter { it.item.title.contains(s.trim(), ignoreCase = true) })
            }
        })
        list.setOnItemClickListener { _, _, i, _ ->
            select(adapter.getItem(i)?.item)
            dialog.dismiss()
        }
    }
}

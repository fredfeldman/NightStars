// SPDX-FileCopyrightText: 2027 fredfeldman
// SPDX-License-Identifier: GPL-3.0-or-later

package com.nightstars.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.util.Log
import android.util.Size
import android.view.Surface
import android.view.TextureView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Shows the back camera in [view] and works out the preview's focal length in view pixels,
 * which is what makes the star overlay line up with the picture.
 */
class CameraPreview(private val view: TextureView) : TextureView.SurfaceTextureListener {
    /** Called with the unzoomed focal length in view pixels, or null when there is no picture. */
    var onFocalLength: (Float?) -> Unit = {}
    var maxZoom = 1f
        private set

    private val manager = view.context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val executor = view.context.mainExecutor
    private var wanted = false
    private var zoom = 1f

    /** Bumped on every open and close so late callbacks from an old camera are ignored. */
    private var generation = 0
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var request: CaptureRequest.Builder? = null
    private var surface: Surface? = null

    init {
        view.surfaceTextureListener = this
    }

    /** The caller must already hold the CAMERA permission. */
    fun start() {
        wanted = true
        if (view.isAvailable && device == null) open()
    }

    fun stop() {
        wanted = false
        close()
    }

    fun setZoom(ratio: Float) {
        zoom = ratio.coerceIn(1f, maxZoom)
        val r = request ?: return
        r.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom)
        repeat(r)
    }

    override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) {
        if (wanted) open()
    }

    override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) {
        if (wanted) {
            close()
            open()
        }
    }

    override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean {
        close()
        return true
    }

    override fun onSurfaceTextureUpdated(s: SurfaceTexture) = Unit

    @SuppressLint("MissingPermission")
    private fun open() {
        val id = ++generation
        try {
            val cameraId = manager.cameraIdList.firstOrNull {
                manager.getCameraCharacteristics(it)[CameraCharacteristics.LENS_FACING] ==
                    CameraMetadata.LENS_FACING_BACK
            } ?: return fail("no back camera", null)
            val info = manager.getCameraCharacteristics(cameraId)
            maxZoom = min(info[CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE]?.upper ?: 1f, 10f)
            val size = previewSize(info)
            val focal = fitPicture(info, size)
            manager.openCamera(cameraId, executor, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (id != generation) return camera.close()
                    device = camera
                    startSession(id, camera, info, size, focal)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    if (id == generation) fail("camera disconnected", null)
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    if (id == generation) fail("camera error $error", null)
                }
            })
        } catch (e: Exception) {
            fail("cannot open camera", e)
        }
    }

    private fun startSession(
        id: Int, camera: CameraDevice, info: CameraCharacteristics, size: Size, focal: Float,
    ) {
        val texture = view.surfaceTexture ?: return
        try {
            texture.setDefaultBufferSize(size.width, size.height)
            val target = Surface(texture).also { surface = it }
            val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(target)
                tuneForNightSky(this, info)
            }
            camera.createCaptureSession(SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR, listOf(OutputConfiguration(target)), executor,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        if (id != generation) return
                        session = s
                        request = builder
                        setZoom(zoom)
                        onFocalLength(focal)
                    }

                    override fun onConfigureFailed(s: CameraCaptureSession) {
                        if (id == generation) fail("session refused", null)
                    }
                }))
        } catch (e: Exception) {
            fail("cannot start preview", e)
        }
    }

    private fun tuneForNightSky(r: CaptureRequest.Builder, info: CameraCharacteristics) {
        // Cropping stabilisation would change the field of view under the overlay.
        r.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
            CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        // Letting the frame rate drop allows longer exposures in the dark.
        info[CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES]
            ?.filter { it.upper <= 30 }
            ?.minWithOrNull(compareBy({ it.lower }, { -it.upper }))
            ?.let { r.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
        // Autofocus hunts on a black sky, so lock to infinity where the lens allows it.
        val modes = info[CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES] ?: intArrayOf()
        val movable = (info[CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE] ?: 0f) > 0f
        if (movable && CameraMetadata.CONTROL_AF_MODE_OFF in modes) {
            r.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            r.set(CaptureRequest.LENS_FOCUS_DISTANCE, 0f)
        }
    }

    private fun previewSize(info: CameraCharacteristics): Size {
        val sizes = info[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]!!
            .getOutputSizes(SurfaceTexture::class.java)
        val usable = sizes.filter { it.width <= 1920 && it.height <= 1440 }.ifEmpty { sizes.toList() }
        val wide = usable.filter { abs(it.width / it.height.toFloat() - 16f / 9) < 0.02f }
        return wide.ifEmpty { usable }.maxBy { it.width.toLong() * it.height }
    }

    /** Scales the picture to fill the view without stretching; returns the focal length in view pixels. */
    private fun fitPicture(info: CameraCharacteristics, size: Size): Float {
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        // The sensor is mounted sideways, so the buffer's long side runs down the portrait view.
        val scale = max(w / size.height, h / size.width)
        view.setTransform(Matrix().apply {
            setScale(size.height * scale / w, size.width * scale / h, w / 2, h / 2)
        })

        val active = info[CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE]!!
        val pixels = info[CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE]!!
        val physical = info[CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE]!!
        val focalMm = info[CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS]!!.first()
        val activeMm = physical.width * active.width() / pixels.width
        // A stream is the largest centred crop of the active array with the stream's aspect ratio.
        val usedFraction = min(1f, size.width.toFloat() / size.height * active.height() / active.width())
        return focalMm / (activeMm * usedFraction) * size.width * scale
    }

    private fun repeat(r: CaptureRequest.Builder) {
        try {
            session?.setRepeatingRequest(r.build(), null, null)
        } catch (e: Exception) {
            fail("preview stopped", e)
        }
    }

    private fun fail(message: String, e: Exception?) {
        Log.w("NightStars", message, e)
        close()
    }

    private fun close() {
        generation++
        session = null
        request = null
        device?.close()
        device = null
        surface?.release()
        surface = null
        onFocalLength(null)
    }
}

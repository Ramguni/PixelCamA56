package com.pixelcam.a56

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.pixelcam.a56.camera.PixelCameraController
import com.pixelcam.a56.model.CameraUiState
import com.pixelcam.a56.model.CaptureMode
import com.pixelcam.a56.model.FlashOption
import com.pixelcam.a56.model.VideoQualityOption
import com.pixelcam.a56.processing.ComputationalEngine
import com.pixelcam.a56.sensor.OrientationSensorHelper
import com.pixelcam.a56.storage.MediaSaver
import com.pixelcam.a56.ui.PixelCameraScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private lateinit var cameraController: PixelCameraController
    private lateinit var previewView: PreviewView
    private var sensorHelper: OrientationSensorHelper? = null

    private var uiState by mutableStateOf(CameraUiState())
    private var hasPermissions by mutableStateOf(false)
    private val panoBuffer = mutableListOf<Bitmap>()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        hasPermissions = results[Manifest.permission.CAMERA] == true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        cameraController = PixelCameraController(this)
        previewView = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }

        hasPermissions = checkRequiredPermissions()
        if (!hasPermissions) {
            permissionLauncher.launch(
                arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
            )
        }

        sensorHelper = OrientationSensorHelper(this) { roll, pitch, steady ->
            uiState = uiState.copy(
                rollDegrees = roll,
                pitchDegrees = pitch,
                isDeviceSteady = steady
            )
        }

        setContent {
            val state = uiState
            if (!hasPermissions) {
                Box(
                    modifier = Modifier.fillMaxSize().background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    Button(onClick = {
                        permissionLauncher.launch(
                            arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
                        )
                    }) {
                        Text("Grant Camera & Audio Permissions")
                    }
                }
            } else {
                LaunchedEffect(
                    state.mode,
                    state.isFrontCamera,
                    state.flashOption,
                    state.useVendorExtensions,
                    state.videoQuality
                ) {
                    rebindCamera()
                }

                PixelCameraScreen(
                    state = state,
                    previewView = previewView,
                    onSelectMode = { mode ->
                        panoBuffer.forEach { it.recycle() }
                        panoBuffer.clear()
                        uiState = uiState.copy(
                            mode = mode,
                            statusBanner = null,
                            panoCapturedFrames = 0,
                            proManualEnabled = false
                        )
                    },
                    onShutterClick = { handleShutter() },
                    onFlipCamera = {
                        uiState = uiState.copy(isFrontCamera = !uiState.isFrontCamera, zoomRatio = 1f)
                    },
                    onZoomChange = { z ->
                        uiState = uiState.copy(zoomRatio = z)
                        cameraController.setZoom(z)
                    },
                    onTapFocus = { x, y -> cameraController.tapToFocus(previewView, x, y) },
                    onExposureChange = { ev ->
                        uiState = uiState.copy(exposureIndex = ev)
                        cameraController.setExposureIndex(ev)
                    },
                    onShadowChange = { s -> uiState = uiState.copy(shadowLift = s) },
                    onWarmthChange = { w -> uiState = uiState.copy(warmth = w) },
                    onPortraitBlurChange = { b -> uiState = uiState.copy(portraitBlurStrength = b) },
                    onTogglePortraitLight = {
                        uiState = uiState.copy(portraitLightEnabled = !uiState.portraitLightEnabled)
                    },
                    onToggleActionPan = {
                        uiState = uiState.copy(actionPanEnabled = !uiState.actionPanEnabled)
                    },
                    onProChange = { enabled, iso, shutterMs, focus ->
                        uiState = uiState.copy(
                            proManualEnabled = enabled,
                            proIso = iso,
                            proShutterMs = shutterMs,
                            proFocusDistance = focus
                        )
                        cameraController.applyProControls(enabled, iso, shutterMs, focus)
                    },
                    onCycleFlash = {
                        val next = when (uiState.flashOption) {
                            FlashOption.OFF -> FlashOption.AUTO
                            FlashOption.AUTO -> FlashOption.ON
                            FlashOption.ON -> FlashOption.OFF
                        }
                        uiState = uiState.copy(flashOption = next)
                    },
                    onCycleTimer = {
                        val next = when (uiState.timerSeconds) {
                            0 -> 3
                            3 -> 10
                            else -> 0
                        }
                        uiState = uiState.copy(timerSeconds = next)
                    },
                    onSelectColorProfile = { p -> uiState = uiState.copy(colorProfile = p) },
                    onSelectGrid = { g -> uiState = uiState.copy(gridMode = g) },
                    onSelectVideoQuality = { q -> uiState = uiState.copy(videoQuality = q) },
                    onToggleVendorExtensions = { en -> uiState = uiState.copy(useVendorExtensions = en) },
                    onToggleQuickSettings = {
                        uiState = uiState.copy(showQuickSettings = !uiState.showQuickSettings)
                    },
                    onToggleDualSliders = {
                        uiState = uiState.copy(showDualSliders = !uiState.showDualSliders)
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        sensorHelper?.start()
    }

    override fun onPause() {
        super.onPause()
        sensorHelper?.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraController.release()
    }

    private fun checkRequiredPermissions(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    private suspend fun rebindCamera() {
        try {
            val caps = cameraController.bindCamera(
                lifecycleOwner = this,
                previewView = previewView,
                mode = uiState.mode,
                isFront = uiState.isFrontCamera,
                flash = uiState.flashOption,
                useVendorExtensions = uiState.useVendorExtensions,
                videoQuality = uiState.videoQuality
            )
            uiState = uiState.copy(
                minZoom = caps.minZoom,
                maxZoom = caps.maxZoom,
                minExposure = caps.minEv,
                maxExposure = caps.maxEv,
                proIsoRange = caps.isoRange,
                activeExtensionLabel = caps.activeExtensionLabel
            )
        } catch (e: Exception) {
            uiState = uiState.copy(statusBanner = "Camera bind error: ${e.message}")
        }
    }

    private fun handleShutter() {
        if (uiState.mode == CaptureMode.VIDEO) {
            toggleVideoRecording()
            return
        }
        if (uiState.mode == CaptureMode.PANORAMA) {
            handlePanoramaTap()
            return
        }

        lifecycleScope.launch {
            // Optional 3s / 10s countdown timer
            if (uiState.timerSeconds > 0) {
                for (sec in uiState.timerSeconds downTo 1) {
                    uiState = uiState.copy(countdownRemaining = sec)
                    delay(1000)
                }
                uiState = uiState.copy(countdownRemaining = 0)
            }

            uiState = uiState.copy(isCapturing = true, progressFraction = 0.05f, statusBanner = "Capturing...")

            try {
                val resultBitmap: Bitmap = when (uiState.mode) {
                    CaptureMode.PHOTO -> {
                        uiState = uiState.copy(statusBanner = "Capturing photo...", progressFraction = 0.5f)
                        cameraController.captureSingleBitmap()
                    }

                    CaptureMode.HDR_PLUS -> {
                        val frames = cameraController.captureExposureBracket(
                            baseEv = uiState.exposureIndex,
                            minEv = uiState.minExposure,
                            maxEv = uiState.maxExposure
                        ) { step, total ->
                            uiState = uiState.copy(
                                statusBanner = "HDR+ bracket $step/$total...",
                                progressFraction = step.toFloat() / (total + 1)
                            )
                        }
                        uiState = uiState.copy(statusBanner = "Fusing HDR+ exposure...")
                        val fused = ComputationalEngine.fuseHdrExposureBracket(frames)
                        frames.forEach { it.recycle() }
                        fused
                    }

                    CaptureMode.NIGHT_SIGHT -> {
                        val nightEv = (uiState.maxExposure * 0.6f).toInt().coerceIn(uiState.minExposure, uiState.maxExposure)
                        cameraController.setExposureIndex(nightEv)
                        delay(300)
                        val frames = try {
                            cameraController.captureBurst(count = 6, intervalMs = 120L) { step, total ->
                                uiState = uiState.copy(
                                    statusBanner = "Night Sight frame $step/$total — hold steady",
                                    progressFraction = step.toFloat() / (total + 1)
                                )
                            }
                        } finally {
                            cameraController.setExposureIndex(uiState.exposureIndex)
                        }
                        uiState = uiState.copy(statusBanner = "Aligning & stacking Night Sight...")
                        val stacked = ComputationalEngine.stackNightFrames(frames, astroMode = false)
                        frames.forEach { it.recycle() }
                        stacked
                    }

                    CaptureMode.ASTRO -> {
                        val frames = cameraController.captureBurst(count = 12, intervalMs = 1100L) { step, total ->
                            uiState = uiState.copy(
                                statusBanner = "Astrophotography $step/$total — keep still",
                                progressFraction = step.toFloat() / (total + 1)
                            )
                        }
                        uiState = uiState.copy(statusBanner = "Stacking stars...")
                        val astro = ComputationalEngine.stackNightFrames(frames, astroMode = true)
                        frames.forEach { it.recycle() }
                        astro
                    }

                    CaptureMode.PORTRAIT -> {
                        val raw = cameraController.captureSingleBitmap()
                        if (uiState.activeExtensionLabel.startsWith("Samsung Ext: Bokeh")) {
                            uiState = uiState.copy(statusBanner = "Using Samsung hardware depth bokeh...", progressFraction = 0.8f)
                            raw
                        } else {
                            uiState = uiState.copy(statusBanner = "Segmenting subject & applying bokeh...", progressFraction = 0.65f)
                            val portrait = ComputationalEngine.applyPortraitBokehAndLight(
                                src = raw,
                                blurStrength = uiState.portraitBlurStrength,
                                portraitLight = uiState.portraitLightEnabled
                            )
                            raw.recycle()
                            portrait
                        }
                    }

                    CaptureMode.LONG_EXPOSURE -> {
                        val count = if (uiState.actionPanEnabled) 1 else 10
                        val frames = cameraController.captureBurst(count = count, intervalMs = 180L) { step, total ->
                            uiState = uiState.copy(
                                statusBanner = if (uiState.actionPanEnabled) "Capturing Action Pan..." else "Long Exposure $step/$total...",
                                progressFraction = step.toFloat() / (total + 1)
                            )
                        }
                        uiState = uiState.copy(statusBanner = "Blending motion...")
                        val blended = ComputationalEngine.blendLongExposure(frames, uiState.actionPanEnabled)
                        frames.forEach { it.recycle() }
                        blended
                    }

                    CaptureMode.TOP_SHOT -> {
                        val frames = cameraController.captureBurst(count = 5, intervalMs = 80L) { step, total ->
                            uiState = uiState.copy(
                                statusBanner = "Top Shot burst $step/$total...",
                                progressFraction = step.toFloat() / (total + 1)
                            )
                        }
                        uiState = uiState.copy(statusBanner = "Picking sharpest frame...")
                        val sharpest = ComputationalEngine.selectSharpestFrame(frames)
                        frames.forEach { it.recycle() }
                        sharpest
                    }

                    CaptureMode.PRO -> {
                        cameraController.captureSingleBitmap()
                    }

                    else -> cameraController.captureSingleBitmap()
                }

                // Apply Pixel Color Profile + Shadow Lift + Warmth
                uiState = uiState.copy(statusBanner = "Applying ${uiState.colorProfile.label}...", progressFraction = 0.9f)
                val finalBmp = ComputationalEngine.applyPixelColorProfile(
                    src = resultBitmap,
                    profile = uiState.colorProfile,
                    shadowLift = uiState.shadowLift,
                    warmth = uiState.warmth
                )
                if (finalBmp !== resultBitmap) resultBitmap.recycle()

                val savedUri = withContext(Dispatchers.IO) {
                    MediaSaver.saveBitmapToGallery(this@MainActivity, finalBmp, uiState.mode.name)
                }
                finalBmp.recycle()

                uiState = uiState.copy(
                    isCapturing = false,
                    progressFraction = 0f,
                    lastSavedUri = savedUri ?: uiState.lastSavedUri,
                    statusBanner = if (savedUri != null) "Saved to DCIM/PixelCamA56" else "Save failed"
                )
            } catch (e: Exception) {
                uiState = uiState.copy(
                    isCapturing = false,
                    progressFraction = 0f,
                    statusBanner = "Capture failed: ${e.message}"
                )
            }
        }
    }

    private fun handlePanoramaTap() {
        lifecycleScope.launch {
            if (panoBuffer.size < 4) {
                uiState = uiState.copy(isCapturing = true, statusBanner = "Capturing pano tile ${panoBuffer.size + 1}/4...")
                try {
                    val tile = cameraController.captureSingleBitmap()
                    panoBuffer.add(tile)
                    val count = panoBuffer.size
                    if (count < 4) {
                        uiState = uiState.copy(
                            isCapturing = false,
                            panoCapturedFrames = count,
                            statusBanner = "Tile $count/4 captured — pan right ~25% and tap shutter"
                        )
                    } else {
                        uiState = uiState.copy(statusBanner = "Stitching 4-tile panorama...", progressFraction = 0.8f)
                        val pano = ComputationalEngine.stitchPanorama(panoBuffer)
                        panoBuffer.forEach { it.recycle() }
                        panoBuffer.clear()
                        val graded = ComputationalEngine.applyPixelColorProfile(
                            pano, uiState.colorProfile, uiState.shadowLift, uiState.warmth
                        )
                        if (graded !== pano) pano.recycle()
                        val uri = withContext(Dispatchers.IO) {
                            MediaSaver.saveBitmapToGallery(this@MainActivity, graded, "PANO")
                        }
                        graded.recycle()
                        uiState = uiState.copy(
                            isCapturing = false,
                            progressFraction = 0f,
                            panoCapturedFrames = 0,
                            lastSavedUri = uri ?: uiState.lastSavedUri,
                            statusBanner = "Panorama saved to DCIM/PixelCamA56"
                        )
                    }
                } catch (e: Exception) {
                    uiState = uiState.copy(isCapturing = false, statusBanner = "Pano error: ${e.message}")
                }
            }
        }
    }

    private fun toggleVideoRecording() {
        if (uiState.isRecording) {
            cameraController.stopVideoRecording()
            uiState = uiState.copy(isRecording = false, statusBanner = "Video saved to DCIM/PixelCamA56")
            return
        }

        val hasAudio = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val tag = if (uiState.videoQuality == VideoQualityOption.TIMELAPSE) "TLAPSE" else "VID"

        cameraController.startVideoRecording(
            enableAudio = hasAudio && uiState.videoQuality != VideoQualityOption.TIMELAPSE,
            tag = tag,
            onStarted = {
                uiState = uiState.copy(isRecording = true, statusBanner = "Recording (${uiState.videoQuality.label})...")
            },
            onFinalized = { uri ->
                uiState = uiState.copy(
                    isRecording = false,
                    lastSavedUri = uri ?: uiState.lastSavedUri,
                    statusBanner = if (uri != null) "Video saved to DCIM/PixelCamA56" else "Recording error"
                )
                if (uri != null) {
                    Toast.makeText(this, "Saved to DCIM/PixelCamA56", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}

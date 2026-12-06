package com.pixelcam.a56.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.net.Uri
import android.provider.MediaStore
import android.util.Range
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.pixelcam.a56.model.CaptureMode
import com.pixelcam.a56.model.FlashOption
import com.pixelcam.a56.model.VideoQualityOption
import com.pixelcam.a56.storage.MediaSaver
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class PixelCameraController(private val context: Context) {

    private val captureExecutor = Executors.newSingleThreadExecutor()
    private var cameraProvider: ProcessCameraProvider? = null
    private var extensionsManager: ExtensionsManager? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null

    data class BoundCapabilities(
        val minZoom: Float,
        val maxZoom: Float,
        val minEv: Int,
        val maxEv: Int,
        val isoRange: IntRange,
        val activeExtensionLabel: String
    )

    @OptIn(ExperimentalCamera2Interop::class)
    suspend fun bindCamera(
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView,
        mode: CaptureMode,
        isFront: Boolean,
        flash: FlashOption,
        useVendorExtensions: Boolean,
        videoQuality: VideoQualityOption
    ): BoundCapabilities {
        val provider = cameraProvider ?: getCameraProvider().also { cameraProvider = it }
        val extMgr = extensionsManager ?: getExtensionsManager(provider).also { extensionsManager = it }

        val baseSelector = if (isFront) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }

        // Probe Samsung CameraX Vendor Extensions when requested
        var finalSelector = baseSelector
        var extLabel = "Software Engine"
        if (useVendorExtensions && mode != CaptureMode.VIDEO && mode != CaptureMode.PRO) {
            val desiredExt = when (mode) {
                CaptureMode.HDR_PLUS -> ExtensionMode.HDR
                CaptureMode.NIGHT_SIGHT, CaptureMode.ASTRO -> ExtensionMode.NIGHT
                CaptureMode.PORTRAIT -> ExtensionMode.BOKEH
                else -> ExtensionMode.NONE
            }
            if (desiredExt != ExtensionMode.NONE &&
                extMgr.isExtensionAvailable(baseSelector, desiredExt)
            ) {
                finalSelector = extMgr.getExtensionEnabledCameraSelector(baseSelector, desiredExt)
                extLabel = when (desiredExt) {
                    ExtensionMode.HDR -> "Samsung Ext: HDR + Fusion"
                    ExtensionMode.NIGHT -> "Samsung Ext: Night + Stack"
                    ExtensionMode.BOKEH -> "Samsung Ext: Bokeh + ML"
                    else -> "Software Engine"
                }
            }
        }

        val previewBuilder = Preview.Builder()
        if (mode == CaptureMode.VIDEO && videoQuality == VideoQualityOption.FHD_60) {
            Camera2Interop.Extender(previewBuilder).setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                Range(60, 60)
            )
        }
        val preview = previewBuilder.build().also {
            it.surfaceProvider = previewView.surfaceProvider
        }

        val flashMode = when (flash) {
            FlashOption.OFF -> ImageCapture.FLASH_MODE_OFF
            FlashOption.AUTO -> ImageCapture.FLASH_MODE_AUTO
            FlashOption.ON -> ImageCapture.FLASH_MODE_ON
        }

        val imgCapture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setFlashMode(flashMode)
            .build()
        imageCapture = imgCapture

        provider.unbindAll()

        if (mode == CaptureMode.VIDEO) {
            val quality = when (videoQuality) {
                VideoQualityOption.UHD_30 -> Quality.UHD
                else -> Quality.FHD
            }
            val recorder = Recorder.Builder()
                .setQualitySelector(
                    QualitySelector.from(
                        quality,
                        FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD)
                    )
                )
                .build()
            val vidCapture = VideoCapture.withOutput(recorder)
            videoCapture = vidCapture
            camera = provider.bindToLifecycle(lifecycleOwner, finalSelector, preview, vidCapture)
        } else {
            videoCapture = null
            camera = provider.bindToLifecycle(lifecycleOwner, finalSelector, preview, imgCapture)
        }

        val cam = camera!!
        val zoomState = cam.cameraInfo.zoomState.value
        val evRange = cam.cameraInfo.exposureState.exposureCompensationRange

        val isoRange = try {
            val c2Info = Camera2CameraInfo.from(cam.cameraInfo)
            val hwIso = c2Info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            if (hwIso != null) hwIso.lower..hwIso.upper else 50..3200
        } catch (_: Exception) {
            50..3200
        }

        return BoundCapabilities(
            minZoom = zoomState?.minZoomRatio ?: 1.0f,
            maxZoom = (zoomState?.maxZoomRatio ?: 10.0f).coerceAtMost(10.0f),
            minEv = evRange.lower,
            maxEv = evRange.upper,
            isoRange = isoRange,
            activeExtensionLabel = extLabel
        )
    }

    fun setZoom(ratio: Float) {
        camera?.cameraControl?.setZoomRatio(ratio)
    }

    fun setExposureIndex(index: Int) {
        val cam = camera ?: return
        val range = cam.cameraInfo.exposureState.exposureCompensationRange
        val clamped = index.coerceIn(range.lower, range.upper)
        cam.cameraControl.setExposureCompensationIndex(clamped)
    }

    fun tapToFocus(previewView: PreviewView, x: Float, y: Float) {
        val cam = camera ?: return
        val point = previewView.meteringPointFactory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
            .setAutoCancelDuration(4, TimeUnit.SECONDS)
            .build()
        cam.cameraControl.startFocusAndMetering(action)
    }

    @OptIn(ExperimentalCamera2Interop::class)
    fun applyProControls(enabled: Boolean, iso: Int, shutterMs: Float, focusDistance: Float) {
        val cam = camera ?: return
        try {
            val c2Control = Camera2CameraControl.from(cam.cameraControl)
            val opts = CaptureRequestOptions.Builder()
            if (enabled) {
                opts.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                opts.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso)
                opts.setCaptureRequestOption(
                    CaptureRequest.SENSOR_EXPOSURE_TIME,
                    (shutterMs * 1_000_000L).toLong().coerceIn(100_000L, 500_000_000L)
                )
                if (focusDistance > 0.01f) {
                    opts.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                    opts.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, focusDistance)
                }
            } else {
                opts.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                opts.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                )
            }
            c2Control.captureRequestOptions = opts.build()
        } catch (_: Exception) {
            // Gracefully ignore keys restricted by Samsung's LIMITED HAL
        }
    }

    suspend fun captureSingleBitmap(): Bitmap = suspendCancellableCoroutine { cont ->
        val cap = imageCapture
        if (cap == null) {
            cont.resumeWithException(IllegalStateException("Camera not bound for photo capture"))
            return@suspendCancellableCoroutine
        }
        cap.takePicture(captureExecutor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                try {
                    val bmp = imageProxyToBitmap(image)
                    image.close()
                    if (cont.isActive) cont.resume(bmp)
                } catch (e: Exception) {
                    image.close()
                    if (cont.isActive) cont.resumeWithException(e)
                }
            }

            override fun onError(exception: ImageCaptureException) {
                if (cont.isActive) cont.resumeWithException(exception)
            }
        })
    }

    suspend fun captureExposureBracket(
        baseEv: Int,
        minEv: Int,
        maxEv: Int,
        onStep: (Int, Int) -> Unit
    ): List<Bitmap> {
        val offsets = listOf(
            (baseEv - 6).coerceIn(minEv, maxEv),
            baseEv.coerceIn(minEv, maxEv),
            (baseEv + 5).coerceIn(minEv, maxEv)
        )
        val frames = mutableListOf<Bitmap>()
        try {
            offsets.forEachIndexed { idx, ev ->
                setExposureIndex(ev)
                delay(180) // Allow Samsung AE to settle
                onStep(idx + 1, offsets.size)
                frames.add(captureSingleBitmap())
            }
        } finally {
            setExposureIndex(baseEv)
        }
        return frames
    }

    suspend fun captureBurst(
        count: Int,
        intervalMs: Long,
        onStep: (Int, Int) -> Unit
    ): List<Bitmap> {
        val frames = mutableListOf<Bitmap>()
        for (i in 1..count) {
            onStep(i, count)
            frames.add(captureSingleBitmap())
            if (i < count && intervalMs > 0) delay(intervalMs)
        }
        return frames
    }

    @SuppressLint("MissingPermission")
    fun startVideoRecording(
        enableAudio: Boolean,
        tag: String = "VID",
        onStarted: () -> Unit,
        onFinalized: (Uri?) -> Unit
    ) {
        val vid = videoCapture ?: return
        val outputOpts = MediaStoreOutputOptions.Builder(
            context.contentResolver,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        )
            .setContentValues(MediaSaver.createVideoContentValues(tag))
            .build()

        var pending = vid.output.prepareRecording(context, outputOpts)
        if (enableAudio) {
            pending = pending.withAudioEnabled()
        }

        activeRecording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
            when (event) {
                is VideoRecordEvent.Start -> onStarted()
                is VideoRecordEvent.Finalize -> {
                    activeRecording = null
                    val uri = if (!event.hasError()) event.outputResults.outputUri else null
                    onFinalized(uri)
                }
            }
        }
    }

    fun stopVideoRecording() {
        activeRecording?.stop()
        activeRecording = null
    }

    fun release() {
        stopVideoRecording()
        captureExecutor.shutdown()
    }

    private suspend fun getCameraProvider(): ProcessCameraProvider = suspendCancellableCoroutine { cont ->
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                cont.resume(future.get())
            } catch (e: Exception) {
                cont.resumeWithException(e)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private suspend fun getExtensionsManager(provider: ProcessCameraProvider): ExtensionsManager =
        suspendCancellableCoroutine { cont ->
            val future = ExtensionsManager.getInstanceAsync(context, provider)
            future.addListener({
                try {
                    cont.resume(future.get())
                } catch (e: Exception) {
                    cont.resumeWithException(e)
                }
            }, ContextCompat.getMainExecutor(context))
        }

    private fun imageProxyToBitmap(image: ImageProxy): Bitmap {
        val buffer = image.planes[0].buffer
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: throw IllegalStateException("Failed to decode JPEG frame")
        val rot = image.imageInfo.rotationDegrees
        if (rot == 0) return raw
        val matrix = Matrix().apply { postRotate(rot.toFloat()) }
        val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        raw.recycle()
        return rotated
    }
}

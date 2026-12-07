package com.pixelcam.a56.model

import android.net.Uri

enum class CaptureMode(val label: String, val subtitle: String) {
    PHOTO("Photo", "Fast high-quality photo"),
    HDR_PLUS("HDR+", "3-shot Mertens exposure fusion"),
    NIGHT_SIGHT("Night", "6-frame aligned low-light stacking"),
    ASTRO("Astro", "12-frame tripod star stacking"),
    PORTRAIT("Portrait", "ML bokeh + Portrait Light"),
    LONG_EXPOSURE("Long Exp", "Silky motion blur / Action Pan"),
    TOP_SHOT("Top Shot", "5-frame sharpest photo picker"),
    PANORAMA("Pano", "Guided horizontal sweep"),
    PRO("Pro", "Manual ISO, shutter & focus"),
    VIDEO("Video", "4K/1080p stabilized + Time-lapse")
}

enum class ColorProfile(val label: String) {
    PIXEL_NATURAL("Pixel Natural"),
    PIXEL_VIBRANT("Pixel Vibrant"),
    BW_FILM("B&W Film"),
    STOCK("Off (Stock)")
}

enum class GridMode(val label: String) {
    OFF("Off"),
    RULE_OF_THIRDS("3x3"),
    GOLDEN_RATIO("Golden")
}

enum class FlashOption(val label: String) {
    OFF("Off"),
    AUTO("Auto"),
    ON("On")
}

enum class VideoQualityOption(val label: String) {
    FHD_30("1080p 30"),
    FHD_60("1080p 60"),
    UHD_30("4K 30"),
    TIMELAPSE("Time-Lapse")
}

data class CameraUiState(
    val mode: CaptureMode = CaptureMode.PHOTO,
    val isFrontCamera: Boolean = false,
    val zoomRatio: Float = 1.0f,
    val minZoom: Float = 1.0f,
    val maxZoom: Float = 10.0f,
    val exposureIndex: Int = 0,
    val minExposure: Int = -12,
    val maxExposure: Int = 12,
    val shadowLift: Float = 0.0f,        // -1.0f to +1.0f
    val warmth: Float = 0.0f,            // -1.0f to +1.0f
    val portraitBlurStrength: Float = 0.45f,
    val portraitLightEnabled: Boolean = true,
    val actionPanEnabled: Boolean = false,
    val colorProfile: ColorProfile = ColorProfile.PIXEL_NATURAL,
    val gridMode: GridMode = GridMode.RULE_OF_THIRDS,
    val flashOption: FlashOption = FlashOption.OFF,
    val timerSeconds: Int = 0,           // 0, 3, 10
    val useVendorExtensions: Boolean = true,
    val activeExtensionLabel: String = "Software Engine",
    val videoQuality: VideoQualityOption = VideoQualityOption.FHD_30,
    // Pro controls
    val proIso: Int = 200,
    val proIsoRange: IntRange = 50..3200,
    val proShutterMs: Float = 10f,       // 0.25ms .. 250ms
    val proFocusDistance: Float = 0f,    // 0f = auto/infinity
    val proManualEnabled: Boolean = false,
    // Live capture / sensor feedback
    val isCapturing: Boolean = false,
    val isRecording: Boolean = false,
    val recordingSeconds: Int = 0,
    val countdownRemaining: Int = 0,
    val statusBanner: String? = null,
    val progressFraction: Float = 0f,
    val rollDegrees: Float = 0f,
    val pitchDegrees: Float = 0f,
    val isDeviceSteady: Boolean = false,
    val panoCapturedFrames: Int = 0,
    val lastSavedUri: Uri? = null,
    val showQuickSettings: Boolean = false,
    val showDualSliders: Boolean = false
)

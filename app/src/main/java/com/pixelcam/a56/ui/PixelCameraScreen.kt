package com.pixelcam.a56.ui

import android.content.Intent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.pixelcam.a56.model.CameraUiState
import com.pixelcam.a56.model.CaptureMode
import com.pixelcam.a56.model.ColorProfile
import com.pixelcam.a56.model.FlashOption
import com.pixelcam.a56.model.GridMode
import com.pixelcam.a56.model.VideoQualityOption

private val PixelBlue = Color(0xFF8AB4F8)
private val PixelDarkSurface = Color(0xCC121214)

@Composable
fun PixelCameraScreen(
    state: CameraUiState,
    previewView: PreviewView,
    onSelectMode: (CaptureMode) -> Unit,
    onShutterClick: () -> Unit,
    onFlipCamera: () -> Unit,
    onZoomChange: (Float) -> Unit,
    onTapFocus: (Float, Float) -> Unit,
    onExposureChange: (Int) -> Unit,
    onShadowChange: (Float) -> Unit,
    onWarmthChange: (Float) -> Unit,
    onPortraitBlurChange: (Float) -> Unit,
    onTogglePortraitLight: () -> Unit,
    onToggleActionPan: () -> Unit,
    onProChange: (enabled: Boolean, iso: Int, shutterMs: Float, focus: Float) -> Unit,
    onCycleFlash: () -> Unit,
    onCycleTimer: () -> Unit,
    onSelectColorProfile: (ColorProfile) -> Unit,
    onSelectGrid: (GridMode) -> Unit,
    onSelectVideoQuality: (VideoQualityOption) -> Unit,
    onToggleVendorExtensions: (Boolean) -> Unit,
    onToggleQuickSettings: () -> Unit,
    onToggleDualSliders: () -> Unit
) {
    val context = LocalContext.current
    var focusRingPos by remember { mutableStateOf<Offset?>(null) }
    LaunchedEffect(focusRingPos) {
        if (focusRingPos != null) {
            delay(1600)
            focusRingPos = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // 1. Live CameraX Preview
        AndroidView(
            factory = { previewView },
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        focusRingPos = offset
                        onTapFocus(offset.x, offset.y)
                    }
                }
                .pointerInput(state.zoomRatio, state.minZoom, state.maxZoom) {
                    detectTransformGestures { _, _, zoom, _ ->
                        val next = (state.zoomRatio * zoom).coerceIn(state.minZoom, state.maxZoom)
                        onZoomChange(next)
                    }
                }
        )

        // 2. Framing Grid + Horizon Leveler + Tap-to-Focus Ring
        CompositionGridOverlay(gridMode = state.gridMode)
        focusRingPos?.let { pos ->
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawCircle(
                    color = Color(0xFFFDD663),
                    radius = 58f,
                    center = pos,
                    style = Stroke(width = 4f)
                )
                drawCircle(
                    color = Color(0xFFFDD663),
                    radius = 6f,
                    center = pos
                )
            }
        }
        HorizonLevelerOverlay(rollDegrees = state.rollDegrees, pitchDegrees = state.pitchDegrees)

        // 3. Top Bar (Settings, Extension Badge, Flash, Sliders)
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(Color(0x66000000))
                .padding(top = 36.dp, start = 12.dp, end = 12.dp, bottom = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onToggleQuickSettings) {
                    Icon(Icons.Default.Settings, contentDescription = "Settings", tint = Color.White)
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = state.mode.subtitle,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = state.activeExtensionLabel,
                        color = PixelBlue,
                        fontSize = 10.sp
                    )
                }

                Row {
                    IconButton(onClick = onCycleFlash) {
                        val icon = when (state.flashOption) {
                            FlashOption.OFF -> Icons.Default.FlashOff
                            FlashOption.AUTO -> Icons.Default.FlashAuto
                            FlashOption.ON -> Icons.Default.FlashOn
                        }
                        Icon(icon, contentDescription = "Flash", tint = Color.White)
                    }
                    IconButton(onClick = onToggleDualSliders) {
                        Icon(
                            Icons.Default.Tune,
                            contentDescription = "Dual Sliders",
                            tint = if (state.showDualSliders) PixelBlue else Color.White
                        )
                    }
                }
            }

            // Astro steadiness hint or Status banner
            if (state.mode == CaptureMode.ASTRO && !state.isCapturing) {
                val hint = if (state.isDeviceSteady) {
                    "Device steady — Astro ready (12 frames)"
                } else {
                    "Place phone on a tripod or steady surface for Astro"
                }
                Text(
                    text = hint,
                    color = if (state.isDeviceSteady) Color(0xFF81C995) else Color(0xFFFDD663),
                    fontSize = 12.sp,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(top = 4.dp)
                )
            }

            state.statusBanner?.let { msg ->
                Text(
                    text = msg,
                    color = Color.White,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(top = 4.dp)
                )
            }

            if (state.isCapturing && state.progressFraction > 0f) {
                LinearProgressIndicator(
                    progress = { state.progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, start = 24.dp, end = 24.dp),
                    color = PixelBlue
                )
            }
        }

        // 4. Countdown overlay
        if (state.countdownRemaining > 0) {
            Text(
                text = state.countdownRemaining.toString(),
                color = Color.White,
                fontSize = 84.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.Center)
            )
        }

        // 5. Quick Settings Drawer
        if (state.showQuickSettings) {
            Surface(
                color = PixelDarkSurface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 104.dp, start = 14.dp, end = 14.dp)
                    .fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Color Profile (Pixel Look)", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ColorProfile.entries.forEach { profile ->
                            FilterChip(
                                selected = state.colorProfile == profile,
                                onClick = { onSelectColorProfile(profile) },
                                label = { Text(profile.label, fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = PixelBlue,
                                    selectedLabelColor = Color.Black,
                                    labelColor = Color.White
                                )
                            )
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Timer: ${if (state.timerSeconds == 0) "Off" else "${state.timerSeconds}s"}", color = Color.White, fontSize = 12.sp)
                        FilterChip(
                            selected = state.timerSeconds > 0,
                            onClick = onCycleTimer,
                            label = { Text("Cycle 0/3/10s", fontSize = 11.sp) }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Grid:", color = Color.White, fontSize = 12.sp)
                        GridMode.entries.forEach { g ->
                            FilterChip(
                                selected = state.gridMode == g,
                                onClick = { onSelectGrid(g) },
                                label = { Text(g.label, fontSize = 11.sp) }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Samsung CameraX Extensions", color = Color.White, fontSize = 12.sp)
                        Switch(checked = state.useVendorExtensions, onCheckedChange = onToggleVendorExtensions)
                    }
                }
            }
        }

        // 6. Bottom Controls Stack
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color(0xB3000000))
                .padding(bottom = 26.dp, top = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Mode-specific contextual controls
            when (state.mode) {
                CaptureMode.PORTRAIT -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Blur", color = Color.White, fontSize = 11.sp)
                        Slider(
                            value = state.portraitBlurStrength,
                            onValueChange = onPortraitBlurChange,
                            valueRange = 0.2f..1.0f,
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                            colors = SliderDefaults.colors(thumbColor = PixelBlue, activeTrackColor = PixelBlue)
                        )
                        FilterChip(
                            selected = state.portraitLightEnabled,
                            onClick = onTogglePortraitLight,
                            label = { Text("Portrait Light", fontSize = 11.sp) }
                        )
                    }
                }

                CaptureMode.LONG_EXPOSURE -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !state.actionPanEnabled,
                            onClick = { if (state.actionPanEnabled) onToggleActionPan() },
                            label = { Text("Long Exposure", fontSize = 11.sp) }
                        )
                        FilterChip(
                            selected = state.actionPanEnabled,
                            onClick = { if (!state.actionPanEnabled) onToggleActionPan() },
                            label = { Text("Action Pan", fontSize = 11.sp) }
                        )
                    }
                }

                CaptureMode.VIDEO -> {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        VideoQualityOption.entries.forEach { q ->
                            FilterChip(
                                selected = state.videoQuality == q,
                                onClick = { onSelectVideoQuality(q) },
                                label = { Text(q.label, fontSize = 11.sp) }
                            )
                        }
                    }
                }

                CaptureMode.PRO -> {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Manual Exposure (ISO ${state.proIso} | ${"%.1f".format(state.proShutterMs)}ms)", color = Color.White, fontSize = 11.sp)
                            Switch(
                                checked = state.proManualEnabled,
                                onCheckedChange = { en -> onProChange(en, state.proIso, state.proShutterMs, state.proFocusDistance) }
                            )
                        }
                        if (state.proManualEnabled) {
                            Slider(
                                value = state.proIso.toFloat(),
                                onValueChange = { onProChange(true, it.toInt(), state.proShutterMs, state.proFocusDistance) },
                                valueRange = state.proIsoRange.first.toFloat()..state.proIsoRange.last.toFloat(),
                                colors = SliderDefaults.colors(thumbColor = PixelBlue, activeTrackColor = PixelBlue)
                            )
                            Slider(
                                value = state.proShutterMs,
                                onValueChange = { onProChange(true, state.proIso, it, state.proFocusDistance) },
                                valueRange = 0.5f..200f,
                                colors = SliderDefaults.colors(thumbColor = PixelBlue, activeTrackColor = PixelBlue)
                            )
                        }
                    }
                }

                else -> Unit
            }

            // Dual Exposure + Shadow + Warmth Sliders
            if (state.showDualSliders) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(PixelDarkSurface)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("EV", color = Color.White, fontSize = 11.sp, modifier = Modifier.width(52.dp))
                        Slider(
                            value = state.exposureIndex.toFloat(),
                            onValueChange = { onExposureChange(it.toInt()) },
                            valueRange = state.minExposure.toFloat()..state.maxExposure.toFloat(),
                            modifier = Modifier.weight(1f),
                            colors = SliderDefaults.colors(thumbColor = PixelBlue, activeTrackColor = PixelBlue)
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Shadow", color = Color.White, fontSize = 11.sp, modifier = Modifier.width(52.dp))
                        Slider(
                            value = state.shadowLift,
                            onValueChange = onShadowChange,
                            valueRange = -1f..1f,
                            modifier = Modifier.weight(1f),
                            colors = SliderDefaults.colors(thumbColor = PixelBlue, activeTrackColor = PixelBlue)
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Warmth", color = Color.White, fontSize = 11.sp, modifier = Modifier.width(52.dp))
                        Slider(
                            value = state.warmth,
                            onValueChange = onWarmthChange,
                            valueRange = -1f..1f,
                            modifier = Modifier.weight(1f),
                            colors = SliderDefaults.colors(thumbColor = Color(0xFFFDD663), activeTrackColor = Color(0xFFFDD663))
                        )
                    }
                }
            }

            // Smooth Zoom Slider
            if (state.maxZoom > state.minZoom) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${"%.1f".format(state.zoomRatio)}x",
                        color = PixelBlue,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.width(42.dp)
                    )
                    Slider(
                        value = state.zoomRatio.coerceIn(state.minZoom, state.maxZoom),
                        onValueChange = onZoomChange,
                        valueRange = state.minZoom..state.maxZoom,
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(
                            thumbColor = PixelBlue,
                            activeTrackColor = PixelBlue,
                            inactiveTrackColor = Color(0x55FFFFFF)
                        )
                    )
                }
            }

            // Zoom Pills
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(vertical = 4.dp)
            ) {
                val presets = buildList {
                    if (state.minZoom < 0.9f) add(state.minZoom)
                    add(1.0f)
                    if (state.maxZoom >= 2.0f) add(2.0f)
                    if (state.maxZoom >= 5.0f) add(5.0f)
                }
                presets.forEach { z ->
                    val selected = kotlin.math.abs(state.zoomRatio - z) < 0.25f
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (selected) PixelBlue else Color(0x55222222))
                            .clickable { onZoomChange(z) }
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                    ) {
                        val label = if (z < 1f) "${"%.1f".format(z)}x" else "${z.toInt()}x"
                        Text(
                            text = label,
                            color = if (selected) Color.Black else Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Mode Carousel
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CaptureMode.entries.forEach { m ->
                    val active = m == state.mode
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (active) Color(0x338AB4F8) else Color.Transparent)
                            .clickable(enabled = !state.isCapturing && !state.isRecording) { onSelectMode(m) }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = m.label,
                            color = if (active) PixelBlue else Color.White.copy(alpha = 0.78f),
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            fontSize = 13.sp
                        )
                    }
                }
            }

            // Shutter Row: Flip | Shutter | Gallery
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 36.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onFlipCamera,
                    enabled = !state.isCapturing && !state.isRecording,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color(0x44FFFFFF))
                ) {
                    Icon(Icons.Default.Cameraswitch, contentDescription = "Switch Camera", tint = Color.White)
                }

                // Shutter Button
                val isVideo = state.mode == CaptureMode.VIDEO
                val innerColor = when {
                    state.isRecording -> Color(0xFFEA4335)
                    isVideo -> Color(0xFFEA4335)
                    state.isCapturing -> PixelBlue
                    else -> Color.White
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(76.dp)
                        .clip(CircleShape)
                        .border(4.dp, Color.White, CircleShape)
                        .clickable(enabled = !state.isCapturing || state.mode == CaptureMode.PANORAMA) {
                            onShutterClick()
                        }
                ) {
                    Box(
                        modifier = Modifier
                            .size(if (state.isRecording) 30.dp else 60.dp)
                            .clip(if (state.isRecording) RoundedCornerShape(6.dp) else CircleShape)
                            .background(innerColor)
                    )
                }

                // Open Last Saved Photo/Video in Gallery
                IconButton(
                    onClick = {
                        state.lastSavedUri?.let { uri ->
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(uri, if (isVideo) "video/*" else "image/*")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching { context.startActivity(intent) }
                        }
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color(0x44FFFFFF))
                ) {
                    Icon(Icons.Default.PhotoLibrary, contentDescription = "Gallery", tint = Color.White)
                }
            }
        }
    }
}

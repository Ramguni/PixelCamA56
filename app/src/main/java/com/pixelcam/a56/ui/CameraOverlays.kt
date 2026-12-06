package com.pixelcam.a56.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import com.pixelcam.a56.model.GridMode
import kotlin.math.abs

@Composable
fun CompositionGridOverlay(gridMode: GridMode, modifier: Modifier = Modifier) {
    if (gridMode == GridMode.OFF) return
    Canvas(modifier = modifier.fillMaxSize()) {
        val color = Color.White.copy(alpha = 0.28f)
        val stroke = 1.5f
        val ratios = if (gridMode == GridMode.RULE_OF_THIRDS) {
            listOf(1f / 3f, 2f / 3f)
        } else {
            listOf(0.382f, 0.618f)
        }
        for (r in ratios) {
            drawLine(color, Offset(size.width * r, 0f), Offset(size.width * r, size.height), stroke)
            drawLine(color, Offset(0f, size.height * r), Offset(size.width, size.height * r), stroke)
        }
    }
}

@Composable
fun HorizonLevelerOverlay(rollDegrees: Float, pitchDegrees: Float, modifier: Modifier = Modifier) {
    val isLevel = abs(rollDegrees) <= 1.2f
    val isFlatLay = abs(pitchDegrees) >= 78f
    val lineColor = if (isLevel) Color(0xFF81C995) else Color.White.copy(alpha = 0.72f)

    Canvas(modifier = modifier.fillMaxSize()) {
        val cx = size.width / 2f
        val cy = size.height / 2f

        if (isFlatLay) {
            // Pixel top-down flat-lay alignment crosshairs
            drawCircle(
                color = Color.White.copy(alpha = 0.55f),
                radius = 34f,
                center = Offset(cx, cy),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.5f)
            )
            val offsetX = (rollDegrees.coerceIn(-15f, 15f) / 15f) * 32f
            drawCircle(
                color = if (abs(offsetX) < 4f) Color(0xFF81C995) else Color(0xFFFDD663),
                radius = 10f,
                center = Offset(cx + offsetX, cy)
            )
        } else if (abs(rollDegrees) < 25f) {
            // Horizon tilt indicator
            val barHalf = 70f
            rotate(degrees = -rollDegrees, pivot = Offset(cx, cy)) {
                drawLine(lineColor, Offset(cx - barHalf, cy), Offset(cx - 18f, cy), strokeWidth = 3f)
                drawLine(lineColor, Offset(cx + 18f, cy), Offset(cx + barHalf, cy), strokeWidth = 3f)
            }
            // Fixed center reference ticks
            drawLine(Color.White.copy(alpha = 0.4f), Offset(cx - 88f, cy), Offset(cx - 76f, cy), strokeWidth = 2f)
            drawLine(Color.White.copy(alpha = 0.4f), Offset(cx + 76f, cy), Offset(cx + 88f, cy), strokeWidth = 2f)
        }
    }
}

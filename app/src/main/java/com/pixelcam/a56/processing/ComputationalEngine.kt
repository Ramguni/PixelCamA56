package com.pixelcam.a56.processing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import com.pixelcam.a56.model.ColorProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Pure-Kotlin computational photography pipeline designed for devices with
 * LIMITED Camera2 API (no RAW capture), such as the Samsung Galaxy A56 5G.
 *
 * Implements:
 * 1. Mertens-style Multi-Exposure HDR Fusion (-EV / 0EV / +EV)
 * 2. Aligned Multi-Frame Night Sight Stacking & Denoising
 * 3. Star-Preserving Astrophotography Stacking
 * 4. Offline ML Kit Portrait Bokeh + Portrait Light
 * 5. Long Exposure Temporal Averaging & ML Action Pan
 * 6. Top Shot Laplacian Sharpness Selection
 * 7. Guided Panorama Feather-Blended Stitching
 * 8. Pixel-style Tone Curve, Shadow Lift, Warmth & Color Profile
 */
object ComputationalEngine {

    private val selfieSegmenter by lazy {
        val opts = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .build()
        Segmentation.getClient(opts)
    }

    private val subjectSegmenter by lazy {
        val opts = SubjectSegmenterOptions.Builder()
            .enableForegroundConfidenceMask()
            .build()
        SubjectSegmentation.getClient(opts)
    }

    private data class MaskData(val values: FloatArray, val width: Int, val height: Int)

    private suspend fun computeSubjectMask(bitmap: Bitmap): MaskData {
        val segBmp = normalizeSize(bitmap, 768)
        return try {
            val res = subjectSegmenter.process(InputImage.fromBitmap(segBmp, 0)).await()
            val fBuf = res.foregroundConfidenceMask
            if (fBuf != null) {
                fBuf.rewind()
                val arr = FloatArray(segBmp.width * segBmp.height)
                fBuf.get(arr)
                val out = MaskData(arr, segBmp.width, segBmp.height)
                if (segBmp !== bitmap) segBmp.recycle()
                out
            } else {
                if (segBmp !== bitmap) segBmp.recycle()
                fallbackSelfieMask(bitmap)
            }
        } catch (_: Exception) {
            if (segBmp !== bitmap) segBmp.recycle()
            fallbackSelfieMask(bitmap)
        }
    }

    private suspend fun fallbackSelfieMask(bitmap: Bitmap): MaskData {
        val mask = selfieSegmenter.process(InputImage.fromBitmap(bitmap, 0)).await()
        val buf = mask.buffer
        buf.rewind()
        val arr = FloatArray(mask.width * mask.height)
        buf.asFloatBuffer().get(arr)
        return MaskData(arr, mask.width, mask.height)
    }

    /**
     * Downscales oversized 12MP+ bitmaps to a fast working resolution (~2400px long edge)
     * so multi-frame pixel loops stay responsive and avoid OOM on 8GB phones.
     */
    fun normalizeSize(src: Bitmap, maxEdge: Int = 2200): Bitmap {
        val w = src.width
        val h = src.height
        val longest = max(w, h)
        if (longest <= maxEdge) return src
        val scale = maxEdge.toFloat() / longest.toFloat()
        return Bitmap.createScaledBitmap(
            src,
            (w * scale).toInt().coerceAtLeast(1),
            (h * scale).toInt().coerceAtLeast(1),
            true
        )
    }

    // -----------------------------------------------------------------------
    // 1. HDR+ Alternative: Mertens-Style Multi-Exposure Fusion
    // -----------------------------------------------------------------------
    suspend fun fuseHdrExposureBracket(frames: List<Bitmap>): Bitmap = withContext(Dispatchers.Default) {
        if (frames.isEmpty()) throw IllegalArgumentException("No frames to fuse")
        if (frames.size == 1) return@withContext frames.first().copy(Bitmap.Config.ARGB_8888, true)

        val base = normalizeSize(frames[0], 3000)
        val w = base.width
        val h = base.height
        val n = w * h

        val aligned = frames.mapIndexed { idx, bmp ->
            val scaled = if (bmp.width == w && bmp.height == h) bmp else Bitmap.createScaledBitmap(bmp, w, h, true)
            if (idx == 0) scaled else alignTranslation(base, scaled)
        }

        val rAcc = FloatArray(n)
        val gAcc = FloatArray(n)
        val bAcc = FloatArray(n)
        val wAcc = FloatArray(n)
        val pixels = IntArray(n)
        val refPixels = IntArray(n)
        aligned[0].getPixels(refPixels, 0, w, 0, 0, w, h)

        var refMeanSum = 0.0
        for (i in 0 until n step 4) {
            val c = refPixels[i]
            refMeanSum += 0.299 * ((c shr 16) and 0xFF) + 0.587 * ((c shr 8) and 0xFF) + 0.114 * (c and 0xFF)
        }
        val refMean = (refMeanSum / (n / 4.0)).toFloat().coerceAtLeast(1f)

        for ((frameIdx, bmp) in aligned.withIndex()) {
            bmp.getPixels(pixels, 0, w, 0, 0, w, h)
            var frameMeanSum = 0.0
            for (i in 0 until n step 4) {
                val c = pixels[i]
                frameMeanSum += 0.299 * ((c shr 16) and 0xFF) + 0.587 * ((c shr 8) and 0xFF) + 0.114 * (c and 0xFF)
            }
            val gainRatio = refMean / (frameMeanSum / (n / 4.0)).toFloat().coerceAtLeast(1f)
            for (i in 0 until n) {
                val c = pixels[i]
                val r = ((c shr 16) and 0xFF) / 255f
                val g = ((c shr 8) and 0xFF) / 255f
                val b = (c and 0xFF) / 255f

                // Well-exposedness Gaussian centered at 0.5 (sigma = 0.22)
                val er = exp(-((r - 0.5f) * (r - 0.5f)) / 0.0968f)
                val eg = exp(-((g - 0.5f) * (g - 0.5f)) / 0.0968f)
                val eb = exp(-((b - 0.5f) * (b - 0.5f)) / 0.0968f)
                val exposedness = er * eg * eb

                // Saturation weight
                val mean = (r + g + b) / 3f
                val sat = sqrt(((r - mean) * (r - mean) + (g - mean) * (g - mean) + (b - mean) * (b - mean)) / 3f)

                // Local contrast approximation using horizontal neighbor
                val left = if (i > 0) pixels[i - 1] else c
                val luma = 0.299f * r + 0.587f * g + 0.114f * b
                val leftLuma = (0.299f * ((left shr 16) and 0xFF) +
                    0.587f * ((left shr 8) and 0xFF) +
                    0.114f * (left and 0xFF)) / 255f
                val contrast = abs(luma - leftLuma) + 0.05f

                val ghostGate = if (frameIdx == 0) {
                    1.0f
                } else {
                    val rc = refPixels[i]
                    val refLuma = (0.299f * ((rc shr 16) and 0xFF) + 0.587f * ((rc shr 8) and 0xFF) + 0.114f * (rc and 0xFF)) / 255f
                    val normLuma = (luma * gainRatio).coerceIn(0f, 1f)
                    val delta = abs(normLuma - refLuma)
                    exp(-(delta * delta) / 0.018f)
                }
                val weight = (exposedness * (0.65f + sat * 0.8f) * (0.7f + contrast * 1.5f) * ghostGate) + if (frameIdx == 0) 0.02f else 1e-5f
                rAcc[i] += r * weight
                gAcc[i] += g * weight
                bAcc[i] += b * weight
                wAcc[i] += weight
            }
        }

        val outPixels = IntArray(n)
        for (i in 0 until n) {
            val invW = 1f / wAcc[i]
            val r = (rAcc[i] * invW * 255f).toInt().coerceIn(0, 255)
            val g = (gAcc[i] * invW * 255f).toInt().coerceIn(0, 255)
            val b = (bAcc[i] * invW * 255f).toInt().coerceIn(0, 255)
            outPixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(outPixels, 0, w, 0, 0, w, h)
        }
    }

    // -----------------------------------------------------------------------
    // 2. Night Sight Alternative: Aligned Multi-Frame Stacking + Shadow Lift
    // -----------------------------------------------------------------------
    suspend fun stackNightFrames(frames: List<Bitmap>, astroMode: Boolean = false): Bitmap =
        withContext(Dispatchers.Default) {
            if (frames.isEmpty()) throw IllegalArgumentException("No frames to stack")
            val base = normalizeSize(frames[0], 3000)
            val w = base.width
            val h = base.height
            val n = w * h

            val basePx = IntArray(n)
            base.getPixels(basePx, 0, w, 0, 0, w, h)

            val rSum = FloatArray(n)
            val gSum = FloatArray(n)
            val bSum = FloatArray(n)
            val wSum = FloatArray(n)
            val maxLuma = FloatArray(n)
            val starR = IntArray(n)
            val starG = IntArray(n)
            val starB = IntArray(n)

            val tmpPx = IntArray(n)
            for ((idx, rawFrame) in frames.withIndex()) {
                val scaled = if (rawFrame.width == w && rawFrame.height == h) {
                    rawFrame
                } else {
                    Bitmap.createScaledBitmap(rawFrame, w, h, true)
                }
                val aligned = if (idx == 0) scaled else alignTranslation(base, scaled)
                aligned.getPixels(tmpPx, 0, w, 0, 0, w, h)

                for (i in 0 until n) {
                    val c = tmpPx[i]
                    val r = (c shr 16) and 0xFF
                    val g = (c shr 8) and 0xFF
                    val b = c and 0xFF

                    // Robust temporal weight: reject moving ghosts that differ strongly from base
                    val bc = basePx[i]
                    val diff = abs(r - ((bc shr 16) and 0xFF)) +
                        abs(g - ((bc shr 8) and 0xFF)) +
                        abs(b - (bc and 0xFF))
                    val weight = if (idx == 0) 1.0f else exp(-(diff * diff) / 5200f)

                    rSum[i] += r * weight
                    gSum[i] += g * weight
                    bSum[i] += b * weight
                    wSum[i] += weight

                    if (astroMode) {
                        val luma = 0.299f * r + 0.587f * g + 0.114f * b
                        if (luma > maxLuma[i]) {
                            maxLuma[i] = luma
                            starR[i] = r
                            starG[i] = g
                            starB[i] = b
                        }
                    }
                }
            }

            // Adaptive shadow lift for Night Sight; deeper sky + crisp stars for Astro
            val gamma = if (astroMode) 0.88f else 0.76f
            val outPx = IntArray(n)
            for (i in 0 until n) {
                val invW = 1f / max(wSum[i], 1e-3f)
                var r = (rSum[i] * invW) / 255f
                var g = (gSum[i] * invW) / 255f
                var b = (bSum[i] * invW) / 255f

                if (astroMode) {
                    // Blend in star peaks where point brightness exceeds averaged sky
                    val avgLuma = (0.299f * r + 0.587f * g + 0.114f * b) * 255f
                    if (maxLuma[i] - avgLuma > 28f) {
                        r = r * 0.45f + (starR[i] / 255f) * 0.55f
                        g = g * 0.45f + (starG[i] / 255f) * 0.55f
                        b = b * 0.45f + (starB[i] / 255f) * 0.55f
                    }
                }

                // Gamma shadow lift + highlight roll-off
                r = r.coerceIn(0f, 1f).pow(gamma)
                g = g.coerceIn(0f, 1f).pow(gamma)
                b = b.coerceIn(0f, 1f).pow(gamma)

                val ro = (r * 255f).toInt().coerceIn(0, 255)
                val go = (g * 255f).toInt().coerceIn(0, 255)
                val bo = (b * 255f).toInt().coerceIn(0, 255)
                outPx[i] = (0xFF shl 24) or (ro shl 16) or (go shl 8) or bo
            }

            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                setPixels(outPx, 0, w, 0, 0, w, h)
            }
        }

    // -----------------------------------------------------------------------
    // 3. Portrait Mode + Portrait Light (Offline ML Kit Subject Segmentation)
    // -----------------------------------------------------------------------
    suspend fun applyPortraitBokehAndLight(
        src: Bitmap,
        blurStrength: Float = 0.65f,
        portraitLight: Boolean = true
    ): Bitmap = withContext(Dispatchers.Default) {
        val work = normalizeSize(src, 3000)
        val w = work.width
        val h = work.height

        val mask = computeSubjectMask(work)
        val mw = mask.width
        val mh = mask.height
        val maskValues = mask.values

        var detectedFg = 0
        for (v in maskValues) if (v > 0.5f) detectedFg++
        if (detectedFg < (mw * mh * 0.02f)) {
            return@withContext work.copy(Bitmap.Config.ARGB_8888, true)
        }

        val blurRadius = (6 + (blurStrength * 16f)).toInt().coerceIn(4, 22)
        val blurredBg = maskedBackgroundBlur(work, maskValues, mw, mh, blurRadius)

        val fgPx = IntArray(w * h)
        val bgPx = IntArray(w * h)
        work.getPixels(fgPx, 0, w, 0, 0, w, h)
        blurredBg.getPixels(bgPx, 0, w, 0, 0, w, h)

        val outPx = IntArray(w * h)
        val sx = (mw - 1).toFloat() / max(1, w - 1).toFloat()
        val sy = (mh - 1).toFloat() / max(1, h - 1).toFloat()

        var sumX = 0.0
        var sumY = 0.0
        var fgCount = 0.0
        for (y in 0 until mh step 2) {
            for (x in 0 until mw step 2) {
                val conf = maskValues[y * mw + x]
                if (conf > 0.6f) {
                    sumX += x / sx
                    sumY += y / sy
                    fgCount += 1.0
                }
            }
        }
        val lightCx = if (fgCount > 50) (sumX / fgCount).toFloat() else w * 0.5f
        val lightCy = if (fgCount > 50) (sumY / fgCount).toFloat() * 0.85f else h * 0.35f
        val lightRadius = max(w, h) * 0.45f

        for (y in 0 until h) {
            val fy = y * sy
            val y0 = fy.toInt().coerceIn(0, mh - 1)
            val y1 = min(mh - 1, y0 + 1)
            val wy = fy - y0
            val rowOff = y * w
            for (x in 0 until w) {
                val fx = x * sx
                val x0 = fx.toInt().coerceIn(0, mw - 1)
                val x1 = min(mw - 1, x0 + 1)
                val wx = fx - x0
                val m00 = maskValues[y0 * mw + x0]
                val m10 = maskValues[y0 * mw + x1]
                val m01 = maskValues[y1 * mw + x0]
                val m11 = maskValues[y1 * mw + x1]
                val rawAlpha = (m00 * (1f - wx) + m10 * wx) * (1f - wy) +
                    (m01 * (1f - wx) + m11 * wx) * wy
                val t = ((rawAlpha - 0.35f) / 0.45f).coerceIn(0f, 1f)
                val alpha = t * t * (3f - 2f * t)

                val idx = rowOff + x
                val f = fgPx[idx]
                val b = bgPx[idx]

                var fr = ((f shr 16) and 0xFF).toFloat()
                var fg = ((f shr 8) and 0xFF).toFloat()
                var fb = (f and 0xFF).toFloat()

                if (portraitLight && alpha > 0.25f) {
                    val dx = x - lightCx
                    val dy = y - lightCy
                    val dist = sqrt(dx * dx + dy * dy)
                    val falloff = (1f - (dist / lightRadius)).coerceIn(0f, 1f)
                    val lift = 0.08f * falloff * falloff * alpha
                    fr = (fr + (255f - fr) * lift).coerceAtMost(255f)
                    fg = (fg + (255f - fg) * lift).coerceAtMost(255f)
                    fb = (fb + (255f - fb) * lift).coerceAtMost(255f)
                }

                val br = ((b shr 16) and 0xFF).toFloat()
                val bg = ((b shr 8) and 0xFF).toFloat()
                val bb = (b and 0xFF).toFloat()

                val r = (fr * alpha + br * (1f - alpha)).toInt().coerceIn(0, 255)
                val g = (fg * alpha + bg * (1f - alpha)).toInt().coerceIn(0, 255)
                val bl = (fb * alpha + bb * (1f - alpha)).toInt().coerceIn(0, 255)
                outPx[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
            }
        }

        blurredBg.recycle()
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(outPx, 0, w, 0, 0, w, h)
        }
    }

    // -----------------------------------------------------------------------
    // 4. Long Exposure & Action Pan
    // -----------------------------------------------------------------------
    suspend fun blendLongExposure(frames: List<Bitmap>, actionPan: Boolean): Bitmap =
        withContext(Dispatchers.Default) {
            if (frames.isEmpty()) throw IllegalArgumentException("No frames")
            val base = normalizeSize(frames[0], 1920)
            val w = base.width
            val h = base.height
            val n = w * h

            if (actionPan) {
                // Keep foreground subject crisp using ML segmentation + horizontal motion blur on background
                val mask = computeSubjectMask(base)
                val mw = mask.width
                val mh = mask.height
                val maskValues = mask.values

                val motionBg = horizontalMotionBlur(base, radius = 26)
                val fgPx = IntArray(n)
                val bgPx = IntArray(n)
                base.getPixels(fgPx, 0, w, 0, 0, w, h)
                motionBg.getPixels(bgPx, 0, w, 0, 0, w, h)

                val outPx = IntArray(n)
                val sx = mw.toFloat() / w.toFloat()
                val sy = mh.toFloat() / h.toFloat()
                for (y in 0 until h) {
                    val my = (y * sy).toInt().coerceIn(0, mh - 1)
                    for (x in 0 until w) {
                        val mx = (x * sx).toInt().coerceIn(0, mw - 1)
                        val alpha = ((maskValues[my * mw + mx] - 0.3f) / 0.45f).coerceIn(0f, 1f)
                        val idx = y * w + x
                        val f = fgPx[idx]
                        val b = bgPx[idx]
                        val r = (((f shr 16) and 0xFF) * alpha + ((b shr 16) and 0xFF) * (1f - alpha)).toInt()
                        val g = (((f shr 8) and 0xFF) * alpha + ((b shr 8) and 0xFF) * (1f - alpha)).toInt()
                        val bl = ((f and 0xFF) * alpha + (b and 0xFF) * (1f - alpha)).toInt()
                        outPx[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
                    }
                }
                motionBg.recycle()
                return@withContext Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                    setPixels(outPx, 0, w, 0, 0, w, h)
                }
            }

            // Pure temporal average across burst frames (silky water / light trails)
            val rSum = IntArray(n)
            val gSum = IntArray(n)
            val bSum = IntArray(n)
            val px = IntArray(n)
            val count = frames.size

            for (raw in frames) {
                val bmp = if (raw.width == w && raw.height == h) raw else Bitmap.createScaledBitmap(raw, w, h, true)
                bmp.getPixels(px, 0, w, 0, 0, w, h)
                for (i in 0 until n) {
                    val c = px[i]
                    rSum[i] += (c shr 16) and 0xFF
                    gSum[i] += (c shr 8) and 0xFF
                    bSum[i] += c and 0xFF
                }
            }

            val outPx = IntArray(n)
            for (i in 0 until n) {
                val r = (rSum[i] / count).coerceIn(0, 255)
                val g = (gSum[i] / count).coerceIn(0, 255)
                val b = (bSum[i] / count).coerceIn(0, 255)
                outPx[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }

            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                setPixels(outPx, 0, w, 0, 0, w, h)
            }
        }

    // -----------------------------------------------------------------------
    // 5. Top Shot: Laplacian Variance Sharpness Picker
    // -----------------------------------------------------------------------
    suspend fun selectSharpestFrame(frames: List<Bitmap>): Bitmap = withContext(Dispatchers.Default) {
        if (frames.isEmpty()) throw IllegalArgumentException("No frames")
        var best = frames.first()
        var bestScore = -1.0

        for (frame in frames) {
            val score = computeSharpnessScore(frame)
            if (score > bestScore) {
                bestScore = score
                best = frame
            }
        }
        best.copy(Bitmap.Config.ARGB_8888, true)
    }

    private fun computeSharpnessScore(bmp: Bitmap): Double {
        val small = Bitmap.createScaledBitmap(bmp, 320, 240, false)
        val w = small.width
        val h = small.height
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)

        val luma = FloatArray(w * h)
        for (i in px.indices) {
            val c = px[i]
            luma[i] = 0.299f * ((c shr 16) and 0xFF) +
                0.587f * ((c shr 8) and 0xFF) +
                0.114f * (c and 0xFF)
        }

        var sum = 0.0
        var sumSq = 0.0
        var count = 0
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val idx = y * w + x
                val lap = -4f * luma[idx] + luma[idx - 1] + luma[idx + 1] + luma[idx - w] + luma[idx + w]
                sum += lap
                sumSq += lap * lap
                count++
            }
        }
        small.recycle()
        val mean = sum / count
        return (sumSq / count) - (mean * mean)
    }

    // -----------------------------------------------------------------------
    // 6. Guided Panorama Feather-Blended Stitching
    // -----------------------------------------------------------------------
    suspend fun stitchPanorama(frames: List<Bitmap>): Bitmap = withContext(Dispatchers.Default) {
        if (frames.isEmpty()) throw IllegalArgumentException("No panorama frames")
        if (frames.size == 1) return@withContext frames.first().copy(Bitmap.Config.ARGB_8888, true)

        val norm = frames.map { normalizeSize(it, 1280) }
        val h = norm.first().height
        val w = norm.first().width
        val overlap = (w * 0.28f).toInt()
        val step = w - overlap
        val totalW = w + step * (norm.size - 1)

        val result = Bitmap.createBitmap(totalW, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        canvas.drawBitmap(norm[0], 0f, 0f, null)

        val prevPx = IntArray(w * h)
        val currPx = IntArray(w * h)

        for (k in 1 until norm.size) {
            val xOffset = k * step
            val curr = norm[k]
            // Draw non-overlapping right portion directly
            val srcRect = android.graphics.Rect(overlap, 0, w, h)
            val dstRect = android.graphics.Rect(xOffset + overlap, 0, xOffset + w, h)
            canvas.drawBitmap(curr, srcRect, dstRect, null)

            // Feather-blend overlap zone
            result.getPixels(prevPx, 0, overlap, xOffset, 0, overlap, h)
            curr.getPixels(currPx, 0, overlap, 0, 0, overlap, h)

            val blendPx = IntArray(overlap * h)
            for (y in 0 until h) {
                val row = y * overlap
                for (x in 0 until overlap) {
                    val alpha = x.toFloat() / overlap.toFloat()
                    val p = prevPx[row + x]
                    val c = currPx[row + x]
                    val r = (((p shr 16) and 0xFF) * (1f - alpha) + ((c shr 16) and 0xFF) * alpha).toInt()
                    val g = (((p shr 8) and 0xFF) * (1f - alpha) + ((c shr 8) and 0xFF) * alpha).toInt()
                    val b = ((p and 0xFF) * (1f - alpha) + (c and 0xFF) * alpha).toInt()
                    blendPx[row + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            result.setPixels(blendPx, 0, overlap, xOffset, 0, overlap, h)
        }
        result
    }

    // -----------------------------------------------------------------------
    // 7. Pixel Color Profile + Shadow Lift + Warmth
    // -----------------------------------------------------------------------
    suspend fun applyPixelColorProfile(
        src: Bitmap,
        profile: ColorProfile,
        shadowLift: Float = 0f,
        warmth: Float = 0f
    ): Bitmap = withContext(Dispatchers.Default) {
        if (profile == ColorProfile.STOCK && abs(shadowLift) < 0.02f && abs(warmth) < 0.02f) {
            return@withContext src
        }

        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)

        // Precompute 256-entry tone LUT for speed
        val lut = IntArray(256)
        val gamma = (1.0f - shadowLift * 0.35f).coerceIn(0.6f, 1.45f)
        for (i in 0..255) {
            var v = (i / 255f).pow(gamma)
            if (profile == ColorProfile.PIXEL_NATURAL || profile == ColorProfile.PIXEL_VIBRANT) {
                val lifted = (v * 1.04f) / (1f + 0.04f * v)
                v = lifted.coerceIn(0f, 1f)
            }
            lut[i] = (v.coerceIn(0f, 1f) * 255f).toInt()
        }

        val satBoost = when (profile) {
            ColorProfile.PIXEL_NATURAL -> 0.96f  // Tames Samsung oversaturation
            ColorProfile.PIXEL_VIBRANT -> 1.12f
            ColorProfile.BW_FILM -> 0.0f
            ColorProfile.STOCK -> 1.0f
        }
        val warmR = 1f + warmth * 0.12f
        val warmB = 1f - warmth * 0.12f

        for (i in px.indices) {
            val c = px[i]
            var r = lut[(c shr 16) and 0xFF].toFloat()
            var g = lut[(c shr 8) and 0xFF].toFloat()
            var b = lut[c and 0xFF].toFloat()

            // White-balance warmth shift (also slightly cools Samsung warm cast in Pixel Natural)
            val naturalCool = if (profile == ColorProfile.PIXEL_NATURAL) 0.985f else 1f
            r *= warmR * naturalCool
            b *= warmB / naturalCool

            val luma = 0.299f * r + 0.587f * g + 0.114f * b
            r = luma + (r - luma) * satBoost
            g = luma + (g - luma) * satBoost
            b = luma + (b - luma) * satBoost

            val ro = r.toInt().coerceIn(0, 255)
            val go = g.toInt().coerceIn(0, 255)
            val bo = b.toInt().coerceIn(0, 255)
            px[i] = (0xFF shl 24) or (ro shl 16) or (go shl 8) or bo
        }

        denoiseChromaAndLightLuma(px, w, h)

        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(px, 0, w, 0, 0, w, h)
        }
    }

    private fun denoiseChromaAndLightLuma(px: IntArray, w: Int, h: Int) {
        val n = w * h
        val yArr = FloatArray(n)
        val cbArr = FloatArray(n)
        val crArr = FloatArray(n)

        for (i in 0 until n) {
            val c = px[i]
            val r = ((c shr 16) and 0xFF).toFloat()
            val g = ((c shr 8) and 0xFF).toFloat()
            val b = (c and 0xFF).toFloat()
            yArr[i] = 0.299f * r + 0.587f * g + 0.114f * b
            cbArr[i] = -0.168736f * r - 0.331264f * g + 0.5f * b
            crArr[i] = 0.5f * r - 0.418688f * g - 0.081312f * b
        }

        // Separable 5-tap chroma filter: removes green/purple ISO color noise without blurring detail
        val cbTmp = FloatArray(n)
        val crTmp = FloatArray(n)
        val cbOut = FloatArray(n)
        val crOut = FloatArray(n)

        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val x0 = max(0, x - 2)
                val x1 = min(w - 1, x + 2)
                var scb = 0f; var scr = 0f; var cnt = 0
                for (kx in x0..x1) {
                    scb += cbArr[row + kx]
                    scr += crArr[row + kx]
                    cnt++
                }
                cbTmp[row + x] = scb / cnt
                crTmp[row + x] = scr / cnt
            }
        }
        for (x in 0 until w) {
            for (y in 0 until h) {
                val y0 = max(0, y - 2)
                val y1 = min(h - 1, y + 2)
                var scb = 0f; var scr = 0f; var cnt = 0
                for (ky in y0..y1) {
                    val idx = ky * w + x
                    scb += cbTmp[idx]
                    scr += crTmp[idx]
                    cnt++
                }
                val idx = y * w + x
                cbOut[idx] = scb / cnt
                crOut[idx] = scr / cnt
            }
        }

        // Gentle edge-preserving luma clean (smooths fine flat-skin grain, preserves eyes & hair)
        val yOut = yArr.copyOf()
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                val yc = yArr[idx]
                var sum = yc * 2f
                var wSum = 2f
                val neighbors = intArrayOf(idx - 1, idx + 1, idx - w, idx + w)
                for (ni in neighbors) {
                    val yn = yArr[ni]
                    val diff = abs(yn - yc)
                    if (diff < 14f) {
                        val wt = 1f - (diff / 14f)
                        sum += yn * wt
                        wSum += wt
                    }
                }
                yOut[idx] = sum / wSum
            }
        }

        for (i in 0 until n) {
            val yv = yOut[i]
            val cb = cbOut[i]
            val cr = crOut[i]
            val r = (yv + 1.402f * cr).toInt().coerceIn(0, 255)
            val g = (yv - 0.344136f * cb - 0.714136f * cr).toInt().coerceIn(0, 255)
            val b = (yv + 1.772f * cb).toInt().coerceIn(0, 255)
            px[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    // -----------------------------------------------------------------------
    // Internal Helpers: Fast Translation Alignment & Blur Filters
    // -----------------------------------------------------------------------
    private fun extractNormalizedEdges(bmp: Bitmap, sw: Int, sh: Int): FloatArray {
        val small = Bitmap.createScaledBitmap(bmp, sw, sh, true)
        val px = IntArray(sw * sh)
        small.getPixels(px, 0, sw, 0, 0, sw, sh)
        small.recycle()

        val luma = FloatArray(sw * sh)
        for (i in px.indices) {
            val c = px[i]
            luma[i] = 0.299f * ((c shr 16) and 0xFF) +
                0.587f * ((c shr 8) and 0xFF) +
                0.114f * (c and 0xFF)
        }
        val edges = FloatArray(sw * sh)
        var sum = 0.0
        for (y in 1 until sh - 1) {
            val row = y * sw
            for (x in 1 until sw - 1) {
                val idx = row + x
                val gx = abs(luma[idx + 1] - luma[idx - 1])
                val gy = abs(luma[idx + sw] - luma[idx - sw])
                val e = gx + gy
                edges[idx] = e
                sum += e
            }
        }
        val mean = (sum / max(1, sw * sh)).toFloat().coerceAtLeast(1f)
        for (i in edges.indices) edges[i] /= mean
        return edges
    }

    private fun alignTranslation(ref: Bitmap, target: Bitmap): Bitmap {
        val cw = 180
        val ch = (cw.toFloat() * ref.height / ref.width).toInt().coerceAtLeast(90)
        val rCoarse = extractNormalizedEdges(ref, cw, ch)
        val tCoarse = extractNormalizedEdges(target, cw, ch)

        var cDx = 0
        var cDy = 0
        var cErr = Float.MAX_VALUE
        val cSearch = 10
        for (dy in -cSearch..cSearch) {
            for (dx in -cSearch..cSearch) {
                var err = 0f
                for (y in cSearch + 1 until ch - cSearch - 1 step 2) {
                    val ry = y * cw
                    val ty = (y + dy) * cw
                    for (x in cSearch + 1 until cw - cSearch - 1 step 2) {
                        err += abs(rCoarse[ry + x] - tCoarse[ty + x + dx])
                    }
                }
                if (err < cErr) {
                    cErr = err
                    cDx = dx
                    cDy = dy
                }
            }
        }

        val fw = 900
        val fh = (fw.toFloat() * ref.height / ref.width).toInt().coerceAtLeast(450)
        val rFine = extractNormalizedEdges(ref, fw, fh)
        val tFine = extractNormalizedEdges(target, fw, fh)

        val initDx = (cDx * fw.toFloat() / cw.toFloat()).toInt()
        val initDy = (cDy * fh.toFloat() / ch.toFloat()).toInt()
        var fDx = initDx
        var fDy = initDy
        var fErr = Float.MAX_VALUE
        val fSearch = 6
        val margin = abs(initDx) + abs(initDy) + fSearch + 4

        for (dy in (initDy - fSearch)..(initDy + fSearch)) {
            for (dx in (initDx - fSearch)..(initDx + fSearch)) {
                var err = 0f
                for (y in margin until fh - margin step 4) {
                    val ry = y * fw
                    val ty = (y + dy) * fw
                    for (x in margin until fw - margin step 4) {
                        err += abs(rFine[ry + x] - tFine[ty + x + dx])
                    }
                }
                if (err < fErr) {
                    fErr = err
                    fDx = dx
                    fDy = dy
                }
            }
        }

        if (fDx == 0 && fDy == 0) return target
        val scaleX = ref.width.toFloat() / fw.toFloat()
        val scaleY = ref.height.toFloat() / fh.toFloat()

        val out = Bitmap.createBitmap(ref.width, ref.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val matrix = Matrix().apply {
            postTranslate(-fDx * scaleX, -fDy * scaleY)
        }
        canvas.drawBitmap(target, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    private fun maskedBackgroundBlur(
        src: Bitmap,
        maskValues: FloatArray,
        mw: Int,
        mh: Int,
        radius: Int
    ): Bitmap {
        val dw = (src.width / 4).coerceAtLeast(16)
        val dh = (src.height / 4).coerceAtLeast(16)
        val small = Bitmap.createScaledBitmap(src, dw, dh, true)
        val r = (radius / 2).coerceIn(2, 12)
        val px = IntArray(dw * dh)
        small.getPixels(px, 0, dw, 0, 0, dw, dh)

        val bgW = FloatArray(dw * dh)
        val sx = mw.toFloat() / dw.toFloat()
        val sy = mh.toFloat() / dh.toFloat()
        for (y in 0 until dh) {
            val my = (y * sy).toInt().coerceIn(0, mh - 1)
            for (x in 0 until dw) {
                val mx = (x * sx).toInt().coerceIn(0, mw - 1)
                bgW[y * dw + x] = (1f - maskValues[my * mw + mx]).coerceIn(0f, 1f)
            }
        }

        val rArr = FloatArray(dw * dh)
        val gArr = FloatArray(dw * dh)
        val bArr = FloatArray(dw * dh)
        val wArr = FloatArray(dw * dh)
        for (i in px.indices) {
            val wgt = bgW[i]
            val c = px[i]
            rArr[i] = ((c shr 16) and 0xFF) * wgt
            gArr[i] = ((c shr 8) and 0xFF) * wgt
            bArr[i] = (c and 0xFF) * wgt
            wArr[i] = wgt
        }

        val rTmp = FloatArray(dw * dh)
        val gTmp = FloatArray(dw * dh)
        val bTmp = FloatArray(dw * dh)
        val wTmp = FloatArray(dw * dh)

        repeat(2) {
            for (y in 0 until dh) {
                val row = y * dw
                for (x in 0 until dw) {
                    var sr = 0f; var sg = 0f; var sb = 0f; var sw = 0f
                    val x0 = max(0, x - r)
                    val x1 = min(dw - 1, x + r)
                    for (kx in x0..x1) {
                        val idx = row + kx
                        sr += rArr[idx]; sg += gArr[idx]; sb += bArr[idx]; sw += wArr[idx]
                    }
                    rTmp[row + x] = sr; gTmp[row + x] = sg; bTmp[row + x] = sb; wTmp[row + x] = sw
                }
            }
            for (x in 0 until dw) {
                for (y in 0 until dh) {
                    var sr = 0f; var sg = 0f; var sb = 0f; var sw = 0f
                    val y0 = max(0, y - r)
                    val y1 = min(dh - 1, y + r)
                    for (ky in y0..y1) {
                        val idx = ky * dw + x
                        sr += rTmp[idx]; sg += gTmp[idx]; sb += bTmp[idx]; sw += wTmp[idx]
                    }
                    val idx = y * dw + x
                    rArr[idx] = sr; gArr[idx] = sg; bArr[idx] = sb; wArr[idx] = sw
                }
            }
        }

        for (i in px.indices) {
            if (wArr[i] > 0.01f) {
                val inv = 1f / wArr[i]
                val ro = (rArr[i] * inv).toInt().coerceIn(0, 255)
                val go = (gArr[i] * inv).toInt().coerceIn(0, 255)
                val bo = (bArr[i] * inv).toInt().coerceIn(0, 255)
                px[i] = (0xFF shl 24) or (ro shl 16) or (go shl 8) or bo
            }
        }
        small.setPixels(px, 0, dw, 0, 0, dw, dh)
        val upscaled = Bitmap.createScaledBitmap(small, src.width, src.height, true)
        small.recycle()
        return upscaled
    }

    private fun fastBoxBlur(src: Bitmap, radius: Int): Bitmap {
        // Downscale 4x -> 2-pass separable box blur -> smooth upscale (fast & creamy lens bokeh)
        val dw = (src.width / 4).coerceAtLeast(16)
        val dh = (src.height / 4).coerceAtLeast(16)
        val small = Bitmap.createScaledBitmap(src, dw, dh, true)
        val r = (radius / 2).coerceIn(2, 12)
        val px = IntArray(dw * dh)
        val tmp = IntArray(dw * dh)
        small.getPixels(px, 0, dw, 0, 0, dw, dh)

        repeat(2) {
            // Horizontal pass
            for (y in 0 until dh) {
                val row = y * dw
                for (x in 0 until dw) {
                    var sr = 0; var sg = 0; var sb = 0; var cnt = 0
                    val x0 = max(0, x - r)
                    val x1 = min(dw - 1, x + r)
                    for (kx in x0..x1) {
                        val c = px[row + kx]
                        sr += (c shr 16) and 0xFF
                        sg += (c shr 8) and 0xFF
                        sb += c and 0xFF
                        cnt++
                    }
                    tmp[row + x] = (0xFF shl 24) or ((sr / cnt) shl 16) or ((sg / cnt) shl 8) or (sb / cnt)
                }
            }
            // Vertical pass
            for (x in 0 until dw) {
                for (y in 0 until dh) {
                    var sr = 0; var sg = 0; var sb = 0; var cnt = 0
                    val y0 = max(0, y - r)
                    val y1 = min(dh - 1, y + r)
                    for (ky in y0..y1) {
                        val c = tmp[ky * dw + x]
                        sr += (c shr 16) and 0xFF
                        sg += (c shr 8) and 0xFF
                        sb += c and 0xFF
                        cnt++
                    }
                    px[y * dw + x] = (0xFF shl 24) or ((sr / cnt) shl 16) or ((sg / cnt) shl 8) or (sb / cnt)
                }
            }
        }
        small.setPixels(px, 0, dw, 0, 0, dw, dh)
        val upscaled = Bitmap.createScaledBitmap(small, src.width, src.height, true)
        small.recycle()
        return upscaled
    }

    private fun horizontalMotionBlur(src: Bitmap, radius: Int): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        val out = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val step = 2
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var sr = 0; var sg = 0; var sb = 0; var cnt = 0
                val x0 = max(0, x - radius)
                val x1 = min(w - 1, x + radius)
                var kx = x0
                while (kx <= x1) {
                    val c = px[row + kx]
                    sr += (c shr 16) and 0xFF
                    sg += (c shr 8) and 0xFF
                    sb += c and 0xFF
                    cnt++
                    kx += step
                }
                out[row + x] = (0xFF shl 24) or ((sr / cnt) shl 16) or ((sg / cnt) shl 8) or (sb / cnt)
            }
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(out, 0, w, 0, 0, w, h)
        }
    }
}

package com.candidroll.app.camera.burst

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

class BurstMerger {

    /**
     * Selects the sharpest anchor frame and performs motion-safe luma-weighted
     * pixel merging across aligned low-motion burst frames in pure Kotlin.
     */
    suspend fun mergeBurst(
        samples: List<BurstAnalysisSample>,
        isFrontCamera: Boolean,
        captureLatencyMs: Long
    ): BurstMergeResult = withContext(Dispatchers.Default) {
        require(samples.isNotEmpty()) { "Burst samples cannot be empty" }

        val anchor = samples.maxBy { it.totalScore }
        val anchorBitmap = decodeOrientedBitmap(
            jpegBytes = anchor.raw.jpegBytes,
            fallbackRotationDegrees = anchor.raw.rotationDegrees,
            mirrorHorizontal = isFrontCamera,
            maxDimension = WORKING_MAX_DIMENSION
        ) ?: throw IllegalStateException("Failed to decode anchor burst frame")

        if (samples.size == 1) {
            return@withContext BurstMergeResult(
                mergedBitmap = anchorBitmap,
                bestFrameIndex = anchor.raw.index,
                frameScores = samples.map {
                    BurstFrameDebugInfo(
                        index = it.raw.index,
                        sharpnessScore = it.sharpnessScore,
                        exposureScore = it.exposureScore,
                        totalScore = it.totalScore
                    )
                },
                wasMerged = false,
                mergeNote = "Single-frame capture",
                captureLatencyMs = captureLatencyMs
            )
        }

        // Check block-level motion against anchor to prevent ghosting
        val lowMotionPartners = samples.filter { candidate ->
            candidate.raw.index != anchor.raw.index &&
                candidate.width == anchor.width &&
                candidate.height == anchor.height &&
                computeBlockMotionMad(anchor, candidate) < MOTION_MAD_THRESHOLD
        }

        if (lowMotionPartners.isEmpty()) {
            return@withContext BurstMergeResult(
                mergedBitmap = anchorBitmap,
                bestFrameIndex = anchor.raw.index,
                frameScores = samples.map {
                    BurstFrameDebugInfo(
                        index = it.raw.index,
                        sharpnessScore = it.sharpnessScore,
                        exposureScore = it.exposureScore,
                        totalScore = it.totalScore
                    )
                },
                wasMerged = false,
                mergeNote = "Best sharp frame (high motion skipped merge)",
                captureLatencyMs = captureLatencyMs
            )
        }

        val w = anchorBitmap.width
        val h = anchorBitmap.height
        val pixelCount = w * h
        val anchorPixels = IntArray(pixelCount)
        anchorBitmap.getPixels(anchorPixels, 0, w, 0, 0, w, h)

        val sumR = FloatArray(pixelCount)
        val sumG = FloatArray(pixelCount)
        val sumB = FloatArray(pixelCount)
        val sumW = FloatArray(pixelCount)

        for (i in 0 until pixelCount) {
            val px = anchorPixels[i]
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            val y = (77 * r + 150 * g + 29 * b) ushr 8
            val weight = exposurePixelWeight(y) * 1.25f
            sumR[i] = r * weight
            sumG[i] = g * weight
            sumB[i] = b * weight
            sumW[i] = weight
        }

        var mergedCount = 1
        for (partner in lowMotionPartners) {
            val partnerBitmap = decodeOrientedBitmap(
                jpegBytes = partner.raw.jpegBytes,
                fallbackRotationDegrees = partner.raw.rotationDegrees,
                mirrorHorizontal = isFrontCamera,
                maxDimension = WORKING_MAX_DIMENSION
            ) ?: continue

            if (partnerBitmap.width != w || partnerBitmap.height != h) {
                partnerBitmap.recycle()
                continue
            }

            val partnerPixels = IntArray(pixelCount)
            partnerBitmap.getPixels(partnerPixels, 0, w, 0, 0, w, h)
            partnerBitmap.recycle()

            for (i in 0 until pixelCount) {
                val aPx = anchorPixels[i]
                val aR = (aPx ushr 16) and 0xFF
                val aG = (aPx ushr 8) and 0xFF
                val aB = aPx and 0xFF
                val aY = (77 * aR + 150 * aG + 29 * aB) ushr 8

                val pPx = partnerPixels[i]
                val pR = (pPx ushr 16) and 0xFF
                val pG = (pPx ushr 8) and 0xFF
                val pB = pPx and 0xFF
                val pY = (77 * pR + 150 * pG + 29 * pB) ushr 8

                // Reject moving edges locally to eliminate ghosting
                if (abs(pY - aY) <= LOCAL_LUMA_GHOST_TOLERANCE) {
                    val weight = exposurePixelWeight(pY)
                    sumR[i] += pR * weight
                    sumG[i] += pG * weight
                    sumB[i] += pB * weight
                    sumW[i] += weight
                }
            }
            mergedCount++
        }

        val outPixels = IntArray(pixelCount)
        for (i in 0 until pixelCount) {
            val invW = 1f / sumW[i].coerceAtLeast(0.001f)
            val r = (sumR[i] * invW).roundToInt().coerceIn(0, 255)
            val g = (sumG[i] * invW).roundToInt().coerceIn(0, 255)
            val b = (sumB[i] * invW).roundToInt().coerceIn(0, 255)
            outPixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        anchorBitmap.recycle()
        val mergedBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        mergedBitmap.setPixels(outPixels, 0, w, 0, 0, w, h)

        BurstMergeResult(
            mergedBitmap = mergedBitmap,
            bestFrameIndex = anchor.raw.index,
            frameScores = samples.map {
                BurstFrameDebugInfo(
                    index = it.raw.index,
                    sharpnessScore = it.sharpnessScore,
                    exposureScore = it.exposureScore,
                    totalScore = it.totalScore
                )
            },
            wasMerged = mergedCount > 1,
            mergeNote = if (mergedCount > 1) {
                "Merged $mergedCount/${samples.size} frames"
            } else {
                "Single sharpest frame"
            },
            captureLatencyMs = captureLatencyMs
        )
    }

    private fun exposurePixelWeight(luma: Int): Float {
        // Favor well-exposed midtones while keeping shadow & highlight recovery balanced
        val normalizedDist = abs(luma - 128) / 180f
        return (1.0f - normalizedDist).coerceIn(0.35f, 1.0f)
    }

    private fun computeBlockMotionMad(a: BurstAnalysisSample, b: BurstAnalysisSample): Double {
        val w = a.width
        val h = a.height
        val grid = 8
        val cellW = (w / grid).coerceAtLeast(1)
        val cellH = (h / grid).coerceAtLeast(1)

        var blockMadSum = 0.0
        var blockCount = 0

        for (gy in 0 until grid) {
            for (gx in 0 until grid) {
                var sumA = 0L
                var sumB = 0L
                var count = 0
                val startY = gy * cellH
                val endY = ((gy + 1) * cellH).coerceAtMost(h)
                val startX = gx * cellW
                val endX = ((gx + 1) * cellW).coerceAtMost(w)
                for (y in startY until endY) {
                    val row = y * w
                    for (x in startX until endX) {
                        val idx = row + x
                        sumA += (a.luma[idx].toInt() and 0xFF)
                        sumB += (b.luma[idx].toInt() and 0xFF)
                        count++
                    }
                }
                if (count > 0) {
                    blockMadSum += abs((sumA.toDouble() / count) - (sumB.toDouble() / count))
                    blockCount++
                }
            }
        }
        return if (blockCount > 0) blockMadSum / blockCount else 255.0
    }

    companion object {
        private const val WORKING_MAX_DIMENSION = 1600
        private const val MOTION_MAD_THRESHOLD = 11.5
        private const val LOCAL_LUMA_GHOST_TOLERANCE = 26

        fun decodeOrientedBitmap(
            jpegBytes: ByteArray,
            fallbackRotationDegrees: Int,
            mirrorHorizontal: Boolean,
            maxDimension: Int
        ): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sampleSize = 1
            val maxSide = max(bounds.outWidth, bounds.outHeight)
            while (maxSide / sampleSize > maxDimension * 2) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, decodeOpts)
                ?: return null

            val scaled = if (max(decoded.width, decoded.height) > maxDimension) {
                val scale = maxDimension.toFloat() / max(decoded.width, decoded.height).toFloat()
                val targetW = (decoded.width * scale).roundToInt().coerceAtLeast(1)
                val targetH = (decoded.height * scale).roundToInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }

            val exifOrientation = try {
                ExifInterface(ByteArrayInputStream(jpegBytes)).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_UNDEFINED
                )
            } catch (_: Exception) {
                ExifInterface.ORIENTATION_UNDEFINED
            }

            val matrix = Matrix()
            var needsTransform = false
            when (exifOrientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> {
                    matrix.postRotate(90f)
                    needsTransform = true
                }
                ExifInterface.ORIENTATION_ROTATE_180 -> {
                    matrix.postRotate(180f)
                    needsTransform = true
                }
                ExifInterface.ORIENTATION_ROTATE_270 -> {
                    matrix.postRotate(270f)
                    needsTransform = true
                }
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> {
                    matrix.postScale(-1f, 1f)
                    needsTransform = true
                }
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                    matrix.postScale(1f, -1f)
                    needsTransform = true
                }
                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    matrix.postRotate(90f)
                    matrix.postScale(-1f, 1f)
                    needsTransform = true
                }
                ExifInterface.ORIENTATION_TRANSVERSE -> {
                    matrix.postRotate(270f)
                    matrix.postScale(-1f, 1f)
                    needsTransform = true
                }
                else -> {
                    if (fallbackRotationDegrees != 0) {
                        matrix.postRotate(fallbackRotationDegrees.toFloat())
                        needsTransform = true
                    }
                }
            }

            if (mirrorHorizontal) {
                matrix.postScale(-1f, 1f)
                needsTransform = true
            }

            if (!needsTransform) return scaled

            return Bitmap.createBitmap(
                scaled,
                0,
                0,
                scaled.width,
                scaled.height,
                matrix,
                true
            ).also {
                if (it !== scaled) scaled.recycle()
            }
        }
    }
}

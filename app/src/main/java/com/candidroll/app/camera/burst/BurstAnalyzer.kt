package com.candidroll.app.camera.burst

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max

class BurstAnalyzer {

    /**
     * Scores each burst frame for center-weighted Laplacian sharpness and exposure balance.
     */
    suspend fun analyzeFrames(frames: List<RawBurstCapture>): List<BurstAnalysisSample> =
        withContext(Dispatchers.Default) {
            frames.mapNotNull { raw ->
                analyzeSingleFrame(raw)
            }
        }

    private fun analyzeSingleFrame(raw: RawBurstCapture): BurstAnalysisSample? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw.jpegBytes, 0, raw.jpegBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        val maxSide = max(bounds.outWidth, bounds.outHeight)
        while (maxSide / sampleSize > ANALYSIS_MAX_SIDE * 2) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(raw.jpegBytes, 0, raw.jpegBytes.size, decodeOpts)
            ?: return null

        val scale = ANALYSIS_MAX_SIDE.toFloat() / max(decoded.width, decoded.height).toFloat()
        val targetW = (decoded.width * scale).toInt().coerceAtLeast(32)
        val targetH = (decoded.height * scale).toInt().coerceAtLeast(32)
        val small = if (max(decoded.width, decoded.height) > ANALYSIS_MAX_SIDE) {
            Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                if (it !== decoded) decoded.recycle()
            }
        } else {
            decoded
        }

        val w = small.width
        val h = small.height
        val argb = IntArray(w * h)
        small.getPixels(argb, 0, w, 0, 0, w, h)
        small.recycle()

        val luma = ByteArray(w * h)
        var clippedHigh = 0
        var crushedLow = 0
        var lumaSum = 0L

        for (i in argb.indices) {
            val px = argb[i]
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            val y = ((77 * r + 150 * g + 29 * b) ushr 8).coerceIn(0, 255)
            luma[i] = y.toByte()
            lumaSum += y
            if (y >= 250) clippedHigh++
            if (y <= 5) crushedLow++
        }

        // Center-weighted Laplacian variance (rejects hand shake & motion blur)
        val minX = w / 4
        val maxX = (w * 3) / 4
        val minY = h / 4
        val maxY = (h * 3) / 4

        var weightedLapSum = 0.0
        var weightedLapSqSum = 0.0
        var totalWeight = 0.0

        for (y in 1 until h - 1) {
            val row = y * w
            val inCenterY = y in minY..maxY
            for (x in 1 until w - 1) {
                val idx = row + x
                val center = luma[idx].toInt() and 0xFF
                val up = luma[idx - w].toInt() and 0xFF
                val down = luma[idx + w].toInt() and 0xFF
                val left = luma[idx - 1].toInt() and 0xFF
                val right = luma[idx + 1].toInt() and 0xFF

                val lap = (up + down + left + right - 4 * center).toDouble()
                val weight = if (inCenterY && x in minX..maxX) 1.8 else 1.0
                weightedLapSum += lap * weight
                weightedLapSqSum += (lap * lap) * weight
                totalWeight += weight
            }
        }

        val meanLap = if (totalWeight > 0.0) weightedLapSum / totalWeight else 0.0
        val lapVariance = if (totalWeight > 0.0) {
            (weightedLapSqSum / totalWeight) - (meanLap * meanLap)
        } else {
            0.0
        }.coerceAtLeast(0.0)

        val totalPixels = luma.size.toDouble().coerceAtLeast(1.0)
        val highFrac = clippedHigh / totalPixels
        val lowFrac = crushedLow / totalPixels
        val meanLuma = lumaSum / totalPixels
        val balancePenalty = abs(meanLuma - 118.0) / 140.0

        val exposureQuality = (1.0 - highFrac * 0.55 - lowFrac * 0.35 - balancePenalty * 0.15)
            .coerceIn(0.20, 1.0)

        val totalScore = lapVariance * exposureQuality

        return BurstAnalysisSample(
            raw = raw,
            luma = luma,
            width = w,
            height = h,
            sharpnessScore = lapVariance,
            exposureScore = exposureQuality * 100.0,
            totalScore = totalScore
        )
    }

    private companion object {
        const val ANALYSIS_MAX_SIDE = 240
    }
}

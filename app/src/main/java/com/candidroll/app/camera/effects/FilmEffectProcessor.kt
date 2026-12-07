package com.candidroll.app.camera.effects

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.candidroll.app.camera.burst.BurstMerger
import com.candidroll.app.data.model.CameraFamily
import com.candidroll.app.data.model.FilmStock
import com.candidroll.app.data.model.PrintFrameStyle
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

class FilmEffectProcessor {

    /**
     * Applies the chosen Film, Polaroid, or Digital CCD pipeline + print frame
     * to a merged/oriented bitmap and saves the final JPEG to private roll storage.
     */
    fun applyEffectAndSave(
        sourceBitmap: Bitmap,
        filmStock: FilmStock,
        frameStyle: PrintFrameStyle,
        dateStampEnabled: Boolean,
        capturedAtMillis: Long,
        shotNumber: Int,
        outputFile: File,
        recycleSource: Boolean = true
    ) {
        val cropped = cropToTargetAspect(sourceBitmap, filmStock)
        if (recycleSource && cropped !== sourceBitmap) {
            sourceBitmap.recycle()
        }

        val width = cropped.width
        val height = cropped.height
        val gradedBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(gradedBitmap)

        // 1. Base stock color curve via ColorMatrix
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(createColorMatrix(filmStock))
        }
        canvas.drawBitmap(cropped, 0f, 0f, basePaint)

        // 2. Family-specific optical effects
        when (filmStock) {
            FilmStock.COOL_NIGHT_800 -> {
                drawHighlightBloom(
                    canvas = canvas,
                    source = cropped,
                    targetWidth = width,
                    targetHeight = height,
                    tintMatrix = floatArrayOf(
                        3.6f, 0f, 0f, 0f, -690f,
                        0f, 1.8f, 0f, 0f, -420f,
                        0f, 0f, 0.6f, 0f, -200f,
                        0f, 0f, 0f, 1f, 0f
                    ),
                    bloomAlpha = 64
                )
            }

            FilmStock.CYBER_CCD_2003,
            FilmStock.COOLPIX_DIGICAM -> {
                drawHighlightBloom(
                    canvas = canvas,
                    source = cropped,
                    targetWidth = width,
                    targetHeight = height,
                    tintMatrix = floatArrayOf(
                        2.8f, 0f, 0f, 0f, -520f,
                        0f, 3.0f, 0f, 0f, -530f,
                        0f, 0f, 3.2f, 0f, -520f,
                        0f, 0f, 0f, 1f, 0f
                    ),
                    bloomAlpha = 72
                )
            }

            else -> Unit
        }

        if (recycleSource || cropped !== sourceBitmap) {
            cropped.recycle()
        }

        // 3. Subtle edge chromatic aberration for Early-2000s CCD sensors
        if (filmStock.family == CameraFamily.DIGITAL_CCD) {
            applyEdgeChromaticAberration(gradedBitmap)
        }

        // 4. Procedural film/sensor grain
        if (filmStock.family != CameraFamily.DIGITAL_CCD || filmStock == FilmStock.CYBER_CCD_2003) {
            drawProceduralGrain(canvas, width, height, filmStock, capturedAtMillis)
        }

        // 5. Optical lens vignette
        drawVignette(canvas, width, height, filmStock)

        // 6. Quartz orange DD.MM.YY date stamp (on image before frame border)
        val shouldStampDate = dateStampEnabled && filmStock.family != CameraFamily.POLAROID
        if (shouldStampDate) {
            drawQuartzDateStamp(canvas, width, height, capturedAtMillis)
        }

        // 7. Optional print frame (Polaroid border, 35mm sprocket, minimal border)
        val finalPrint = applyPrintFrame(
            photo = gradedBitmap,
            frameStyle = frameStyle,
            filmStock = filmStock,
            capturedAtMillis = capturedAtMillis,
            shotNumber = shotNumber,
            showDateOnPolaroid = dateStampEnabled
        )
        if (finalPrint !== gradedBitmap) {
            gradedBitmap.recycle()
        }

        outputFile.parentFile?.mkdirs()
        FileOutputStream(outputFile).use { out ->
            finalPrint.compress(Bitmap.CompressFormat.JPEG, 92, out)
            out.flush()
        }
        finalPrint.recycle()
    }

    /**
     * Re-processes a raw/alternate JPEG file (used when swapping Best Shot in viewer).
     */
    fun reprocessAlternateJpeg(
        alternateJpegFile: File,
        filmStock: FilmStock,
        frameStyle: PrintFrameStyle,
        dateStampEnabled: Boolean,
        capturedAtMillis: Long,
        shotNumber: Int,
        outputFile: File
    ) {
        val bytes = alternateJpegFile.readBytes()
        val bitmap = BurstMerger.decodeOrientedBitmap(
            jpegBytes = bytes,
            fallbackRotationDegrees = 0,
            mirrorHorizontal = false,
            maxDimension = 1600
        ) ?: throw IllegalStateException("Unable to decode alternate burst frame")

        applyEffectAndSave(
            sourceBitmap = bitmap,
            filmStock = filmStock,
            frameStyle = frameStyle,
            dateStampEnabled = dateStampEnabled,
            capturedAtMillis = capturedAtMillis,
            shotNumber = shotNumber,
            outputFile = outputFile,
            recycleSource = true
        )
    }

    private fun cropToTargetAspect(source: Bitmap, filmStock: FilmStock): Bitmap {
        if (filmStock.family != CameraFamily.POLAROID) return source

        val targetRatio = filmStock.viewfinderAspectRatio
        val srcW = source.width
        val srcH = source.height
        val currentRatio = srcW.toFloat() / srcH.toFloat()

        if (abs(currentRatio - targetRatio) < 0.02f) return source

        val cropW: Int
        val cropH: Int
        if (currentRatio > targetRatio) {
            cropH = srcH
            cropW = (srcH * targetRatio).roundToInt().coerceAtMost(srcW)
        } else {
            cropW = srcW
            cropH = (srcW / targetRatio).roundToInt().coerceAtMost(srcH)
        }
        val x = ((srcW - cropW) / 2).coerceAtLeast(0)
        val y = ((srcH - cropH) / 2).coerceAtLeast(0)
        return Bitmap.createBitmap(source, x, y, cropW, cropH)
    }

    private fun createColorMatrix(filmStock: FilmStock): ColorMatrix {
        return when (filmStock) {
            FilmStock.WARM_DAYLIGHT_400 -> {
                // Punchy greens, warm golden-yellow highlights, lifted blacks
                val c = 1.10f
                val t = (-0.5f * c + 0.5f) * 255f
                val m = ColorMatrix(
                    floatArrayOf(
                        c * 1.06f, 0f, 0f, 0f, t + 14f,
                        0f, c * 1.04f, 0f, 0f, t + 10f,
                        0f, 0f, c * 0.90f, 0f, t + 2f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                m.preConcat(ColorMatrix().apply { setSaturation(1.14f) })
                m
            }

            FilmStock.COOL_NIGHT_800 -> {
                // Cool teal/blue shadows, punchy night contrast
                val c = 1.16f
                val t = (-0.5f * c + 0.5f) * 255f
                val m = ColorMatrix(
                    floatArrayOf(
                        c * 0.94f, 0f, 0f, 0f, t - 4f,
                        0f, c * 1.02f, 0f, 0f, t + 5f,
                        0f, 0f, c * 1.09f, 0f, t + 16f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                m.preConcat(ColorMatrix().apply { setSaturation(0.95f) })
                m
            }

            FilmStock.GOLD_200 -> {
                // Rich amber midtones, soft contrast, warm skin tones
                val c = 1.04f
                val t = (-0.5f * c + 0.5f) * 255f
                val m = ColorMatrix(
                    floatArrayOf(
                        c * 1.08f, 0.02f, 0f, 0f, t + 16f,
                        0f, c * 1.01f, 0f, 0f, t + 10f,
                        0f, 0f, c * 0.88f, 0f, t + 4f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                m.preConcat(ColorMatrix().apply { setSaturation(1.08f) })
                m
            }

            FilmStock.SUPERIA_400 -> {
                // Vibrant greens and magentas with clean shadow separation
                val c = 1.12f
                val t = (-0.5f * c + 0.5f) * 255f
                val m = ColorMatrix(
                    floatArrayOf(
                        c * 1.03f, 0f, 0.03f, 0f, t + 4f,
                        0f, c * 1.06f, 0f, 0f, t + 7f,
                        0.02f, 0f, c * 1.02f, 0f, t + 6f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                m.preConcat(ColorMatrix().apply { setSaturation(1.18f) })
                m
            }

            FilmStock.HP5_400_BW -> {
                // Classic silver-halide high-contrast monochrome
                val c = 1.32f
                val t = (-0.5f * c + 0.5f) * 255f - 14f
                val rW = 0.36f * c
                val gW = 0.52f * c
                val bW = 0.12f * c
                ColorMatrix(
                    floatArrayOf(
                        rW, gW, bW, 0f, t,
                        rW, gW, bW, 0f, t,
                        rW, gW, bW, 0f, t,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            }

            FilmStock.NYC_STREET_90S -> {
                // Gritty high-contrast vintage stock with bold shadows
                val c = 1.26f
                val t = (-0.5f * c + 0.5f) * 255f - 10f
                val m = ColorMatrix(
                    floatArrayOf(
                        c * 1.04f, 0f, 0f, 0f, t + 4f,
                        0f, c * 0.99f, 0f, 0f, t,
                        0f, 0f, c * 0.92f, 0f, t - 4f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                m.preConcat(ColorMatrix().apply { setSaturation(0.86f) })
                m
            }

            FilmStock.INSTANT_600 -> {
                // Creamy pastel highlights, lifted milk blacks
                val c = 0.95f
                val t = (-0.5f * c + 0.5f) * 255f + 14f
                val m = ColorMatrix(
                    floatArrayOf(
                        c * 1.03f, 0f, 0f, 0f, t + 6f,
                        0f, c * 1.00f, 0f, 0f, t + 4f,
                        0f, 0f, c * 0.98f, 0f, t + 9f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                m.preConcat(ColorMatrix().apply { setSaturation(0.88f) })
                m
            }

            FilmStock.SX_70_CLASSIC -> {
                // Warm sepia-pastel instant look
                val c = 0.98f
                val t = (-0.5f * c + 0.5f) * 255f + 12f
                val m = ColorMatrix(
                    floatArrayOf(
                        c * 1.06f, 0.03f, 0f, 0f, t + 10f,
                        0f, c * 1.01f, 0f, 0f, t + 6f,
                        0f, 0f, c * 0.86f, 0f, t,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                m.preConcat(ColorMatrix().apply { setSaturation(0.82f) })
                m
            }

            FilmStock.CYBER_CCD_2003 -> {
                // Lower dynamic range contrast, early-2000s Sony/Canon CCD pop
                val c = 1.18f
                val t = (-0.5f * c + 0.5f) * 255f
                val m = ColorMatrix(
                    floatArrayOf(
                        c * 1.01f, 0f, 0f, 0f, t + 2f,
                        0f, c * 1.03f, 0f, 0f, t + 4f,
                        0f, 0f, c * 1.05f, 0f, t + 7f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                m.preConcat(ColorMatrix().apply { setSaturation(1.12f) })
                m
            }

            FilmStock.COOLPIX_DIGICAM -> {
                // Crisp cool-cyan digicam curve with punchy contrast
                val c = 1.22f
                val t = (-0.5f * c + 0.5f) * 255f
                val m = ColorMatrix(
                    floatArrayOf(
                        c * 0.96f, 0f, 0f, 0f, t,
                        0f, c * 1.04f, 0f, 0f, t + 5f,
                        0f, 0f, c * 1.07f, 0f, t + 8f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                m.preConcat(ColorMatrix().apply { setSaturation(1.08f) })
                m
            }
        }
    }

    private fun drawHighlightBloom(
        canvas: Canvas,
        source: Bitmap,
        targetWidth: Int,
        targetHeight: Int,
        tintMatrix: FloatArray,
        bloomAlpha: Int
    ) {
        val smallW = (targetWidth / 12).coerceAtLeast(32)
        val smallH = (targetHeight / 12).coerceAtLeast(32)
        val downscaled = Bitmap.createScaledBitmap(source, smallW, smallH, true)

        val glowSmall = Bitmap.createBitmap(smallW, smallH, Bitmap.Config.ARGB_8888)
        val glowCanvas = Canvas(glowSmall)
        val extractPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix(tintMatrix))
        }
        glowCanvas.drawBitmap(downscaled, 0f, 0f, extractPaint)
        downscaled.recycle()

        val compositePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = bloomAlpha
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        }
        canvas.drawBitmap(glowSmall, null, Rect(0, 0, targetWidth, targetHeight), compositePaint)
        glowSmall.recycle()
    }

    private fun applyEdgeChromaticAberration(bitmap: Bitmap) {
        val w = bitmap.width
        val h = bitmap.height
        val src = IntArray(w * h)
        bitmap.getPixels(src, 0, w, 0, 0, w, h)
        val dst = src.copyOf()

        val cx = w * 0.5f
        val cy = h * 0.5f
        val maxRadius = sqrt(cx * cx + cy * cy).coerceAtLeast(1f)
        val maxShiftPx = max(2, (min(w, h) * 0.0045f).roundToInt())

        for (y in 0 until h) {
            val row = y * w
            val dy = y - cy
            for (x in 0 until w) {
                val dx = x - cx
                val normR = sqrt(dx * dx + dy * dy) / maxRadius
                if (normR < 0.55f) continue

                val strength = ((normR - 0.55f) / 0.45f).coerceIn(0f, 1f)
                val shiftX = ((dx / cx) * maxShiftPx * strength).roundToInt()
                val shiftY = ((dy / cy) * maxShiftPx * strength).roundToInt()
                if (shiftX == 0 && shiftY == 0) continue

                val rX = (x + shiftX).coerceIn(0, w - 1)
                val rY = (y + shiftY).coerceIn(0, h - 1)
                val bX = (x - shiftX).coerceIn(0, w - 1)
                val bY = (y - shiftY).coerceIn(0, h - 1)

                val centerPx = src[row + x]
                val r = (src[rY * w + rX] ushr 16) and 0xFF
                val g = (centerPx ushr 8) and 0xFF
                val b = src[bY * w + bX] and 0xFF
                dst[row + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        bitmap.setPixels(dst, 0, w, 0, 0, w, h)
    }

    private fun drawProceduralGrain(
        canvas: Canvas,
        width: Int,
        height: Int,
        filmStock: FilmStock,
        seed: Long
    ) {
        val tileSize = 256
        val grainTile = Bitmap.createBitmap(tileSize, tileSize, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(tileSize * tileSize)

        var state = seed xor 0x5DEECE66DL
        val amplitude = when (filmStock) {
            FilmStock.GOLD_200 -> 34
            FilmStock.INSTANT_600, FilmStock.SX_70_CLASSIC -> 36
            FilmStock.CYBER_CCD_2003, FilmStock.COOLPIX_DIGICAM -> 30
            FilmStock.WARM_DAYLIGHT_400, FilmStock.SUPERIA_400 -> 46
            FilmStock.HP5_400_BW -> 56
            FilmStock.NYC_STREET_90S -> 62
            FilmStock.COOL_NIGHT_800 -> 68
        }

        for (i in pixels.indices) {
            state = state xor (state ushr 12)
            state = state xor (state shl 25)
            state = state xor (state ushr 27)
            val r1 = ((state * 0x2545F4914F6CDD1DL ushr 48).toInt() and 0xFF) / 255f

            state = state xor (state ushr 12)
            state = state xor (state shl 25)
            state = state xor (state ushr 27)
            val r2 = ((state * 0x2545F4914F6CDD1DL ushr 48).toInt() and 0xFF) / 255f

            val delta = ((r1 + r2 - 1f) * amplitude).roundToInt()
            val gray = (128 + delta).coerceIn(0, 255)
            pixels[i] = Color.argb(255, gray, gray, gray)
        }
        grainTile.setPixels(pixels, 0, tileSize, 0, 0, tileSize, tileSize)

        val grainAlpha = when (filmStock) {
            FilmStock.GOLD_200, FilmStock.INSTANT_600, FilmStock.SX_70_CLASSIC -> 34
            FilmStock.CYBER_CCD_2003, FilmStock.COOLPIX_DIGICAM -> 28
            FilmStock.WARM_DAYLIGHT_400, FilmStock.SUPERIA_400 -> 44
            FilmStock.HP5_400_BW -> 54
            FilmStock.NYC_STREET_90S -> 58
            FilmStock.COOL_NIGHT_800 -> 64
        }

        val grainPaint = Paint().apply {
            shader = BitmapShader(grainTile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            alpha = grainAlpha
            xfermode = PorterDuffXfermode(PorterDuff.Mode.OVERLAY)
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), grainPaint)
        grainTile.recycle()
    }

    private fun drawVignette(
        canvas: Canvas,
        width: Int,
        height: Int,
        filmStock: FilmStock
    ) {
        val edgeAlpha = when (filmStock) {
            FilmStock.INSTANT_600, FilmStock.SX_70_CLASSIC -> 120
            FilmStock.HP5_400_BW, FilmStock.NYC_STREET_90S -> 142
            FilmStock.COOL_NIGHT_800 -> 124
            FilmStock.CYBER_CCD_2003, FilmStock.COOLPIX_DIGICAM -> 95
            else -> 108
        }
        val radius = max(width, height) * 0.74f
        val vignettePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                width / 2f,
                height / 2f,
                radius,
                intArrayOf(
                    Color.TRANSPARENT,
                    Color.TRANSPARENT,
                    Color.argb(edgeAlpha, 0, 0, 0)
                ),
                floatArrayOf(0f, 0.50f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), vignettePaint)
    }

    private fun drawQuartzDateStamp(
        canvas: Canvas,
        width: Int,
        height: Int,
        capturedAtMillis: Long
    ) {
        val dateText = Instant.ofEpochMilli(capturedAtMillis)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
            .format(DATE_STAMP_FORMATTER)

        val minSide = min(width, height).toFloat()
        val textSizePx = (minSide * 0.036f).coerceAtLeast(24f)
        val marginX = width * 0.055f
        val marginY = height * 0.055f

        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(240, 255, 134, 34)
            textSize = textSizePx
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
            letterSpacing = 0.12f
            setShadowLayer(textSizePx * 0.28f, 0f, 0f, Color.argb(225, 255, 68, 0))
        }

        canvas.drawText(dateText, width - marginX, height - marginY, glowPaint)
    }

    private fun applyPrintFrame(
        photo: Bitmap,
        frameStyle: PrintFrameStyle,
        filmStock: FilmStock,
        capturedAtMillis: Long,
        shotNumber: Int,
        showDateOnPolaroid: Boolean
    ): Bitmap {
        return when (frameStyle) {
            PrintFrameStyle.NONE -> photo

            PrintFrameStyle.POLAROID_WHITE,
            PrintFrameStyle.POLAROID_CREAM -> {
                val bgColor = if (frameStyle == PrintFrameStyle.POLAROID_WHITE) {
                    Color.rgb(244, 241, 234)
                } else {
                    Color.rgb(236, 227, 206)
                }
                val sidePad = (photo.width * 0.075f).roundToInt()
                val topPad = sidePad
                val bottomPad = (photo.height * 0.24f).roundToInt()
                val outW = photo.width + sidePad * 2
                val outH = photo.height + topPad + bottomPad

                val framed = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                val c = Canvas(framed)
                c.drawColor(bgColor)

                // Faint inner recessed frame shadow
                val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(36, 40, 35, 30)
                    style = Paint.Style.STROKE
                    strokeWidth = 3f
                }
                val photoRect = RectF(
                    sidePad.toFloat(),
                    topPad.toFloat(),
                    (sidePad + photo.width).toFloat(),
                    (topPad + photo.height).toFloat()
                )
                c.drawBitmap(photo, sidePad.toFloat(), topPad.toFloat(), null)
                c.drawRect(photoRect, borderPaint)

                // Handwritten-style Polaroid bottom caption
                val dateLabel = if (showDateOnPolaroid) {
                    Instant.ofEpochMilli(capturedAtMillis)
                        .atZone(ZoneId.systemDefault())
                        .toLocalDate()
                        .format(DATE_STAMP_FORMATTER)
                } else {
                    ""
                }
                val captionText = buildString {
                    append(filmStock.displayName.uppercase())
                    if (dateLabel.isNotEmpty()) {
                        append("  •  ")
                        append(dateLabel)
                    }
                }
                val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(175, 52, 48, 44)
                    textSize = (outW * 0.028f).coerceAtLeast(22f)
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
                    textAlign = Paint.Align.CENTER
                    letterSpacing = 0.08f
                }
                c.drawText(
                    captionText,
                    outW / 2f,
                    topPad + photo.height + bottomPad * 0.56f,
                    captionPaint
                )
                framed
            }

            PrintFrameStyle.FILM_SPROCKET -> {
                val stripPad = (photo.width * 0.11f).roundToInt()
                val vertPad = (photo.height * 0.03f).roundToInt()
                val outW = photo.width + stripPad * 2
                val outH = photo.height + vertPad * 2

                val framed = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                val c = Canvas(framed)
                c.drawColor(Color.rgb(16, 16, 19))
                c.drawBitmap(photo, stripPad.toFloat(), vertPad.toFloat(), null)

                val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(34, 34, 40)
                }
                val holeW = stripPad * 0.44f
                val holeH = holeW * 1.35f
                val step = holeH * 1.75f
                var y = step * 0.5f
                while (y + holeH < outH) {
                    val leftX = (stripPad - holeW) * 0.5f
                    val rightX = outW - stripPad + (stripPad - holeW) * 0.5f
                    c.drawRoundRect(
                        RectF(leftX, y, leftX + holeW, y + holeH),
                        6f,
                        6f,
                        holePaint
                    )
                    c.drawRoundRect(
                        RectF(rightX, y, rightX + holeW, y + holeH),
                        6f,
                        6f,
                        holePaint
                    )
                    y += step
                }

                // Amber edge film code
                val codePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(218, 128, 42)
                    textSize = (stripPad * 0.24f).coerceAtLeast(16f)
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                }
                c.save()
                c.rotate(-90f, stripPad * 0.18f, outH * 0.5f)
                c.drawText(
                    "CANDID ${shotNumber.toString().padStart(2, '0')}A",
                    stripPad * 0.18f,
                    outH * 0.5f,
                    codePaint
                )
                c.restore()
                framed
            }

            PrintFrameStyle.MINIMAL_BORDER -> {
                val pad = (min(photo.width, photo.height) * 0.045f).roundToInt()
                val outW = photo.width + pad * 2
                val outH = photo.height + pad * 2
                val framed = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                val c = Canvas(framed)
                c.drawColor(Color.rgb(245, 243, 238))
                c.drawBitmap(photo, pad.toFloat(), pad.toFloat(), null)
                framed
            }
        }
    }

    private companion object {
        val DATE_STAMP_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yy")
    }
}

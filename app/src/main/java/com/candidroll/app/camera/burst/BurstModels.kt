package com.candidroll.app.camera.burst

import android.graphics.Bitmap
import org.json.JSONArray
import org.json.JSONObject

data class RawBurstCapture(
    val index: Int,
    val jpegBytes: ByteArray,
    val rotationDegrees: Int
)

data class BurstFrameDebugInfo(
    val index: Int,
    val sharpnessScore: Double,
    val exposureScore: Double,
    val totalScore: Double,
    val alternateFilePath: String? = null
)

data class BurstAnalysisSample(
    val raw: RawBurstCapture,
    val luma: ByteArray,
    val width: Int,
    val height: Int,
    val sharpnessScore: Double,
    val exposureScore: Double,
    val totalScore: Double
)

data class BurstMergeResult(
    val mergedBitmap: Bitmap,
    val bestFrameIndex: Int,
    val frameScores: List<BurstFrameDebugInfo>,
    val wasMerged: Boolean,
    val mergeNote: String,
    val captureLatencyMs: Long
)

data class ParsedBurstMetadata(
    val captureLatencyMs: Long,
    val mergeNote: String,
    val frames: List<BurstFrameDebugInfo>
)

object BurstMetadataSerializer {
    fun encode(
        captureLatencyMs: Long,
        mergeNote: String,
        frames: List<BurstFrameDebugInfo>
    ): String {
        val root = JSONObject()
        root.put("latencyMs", captureLatencyMs)
        root.put("mergeNote", mergeNote)
        val arr = JSONArray()
        for (frame in frames) {
            val obj = JSONObject()
            obj.put("index", frame.index)
            obj.put("sharpness", frame.sharpnessScore)
            obj.put("exposure", frame.exposureScore)
            obj.put("total", frame.totalScore)
            if (frame.alternateFilePath != null) {
                obj.put("path", frame.alternateFilePath)
            }
            arr.put(obj)
        }
        root.put("frames", arr)
        return root.toString()
    }

    fun decode(json: String?): ParsedBurstMetadata? {
        if (json.isNullOrBlank()) return null
        return try {
            val root = JSONObject(json)
            val latencyMs = root.optLong("latencyMs", 0L)
            val mergeNote = root.optString("mergeNote", "")
            val arr = root.optJSONArray("frames") ?: JSONArray()
            val list = buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        BurstFrameDebugInfo(
                            index = obj.optInt("index", i),
                            sharpnessScore = obj.optDouble("sharpness", 0.0),
                            exposureScore = obj.optDouble("exposure", 0.0),
                            totalScore = obj.optDouble("total", 0.0),
                            alternateFilePath = obj.optString("path", "").ifEmpty { null }
                        )
                    )
                }
            }
            ParsedBurstMetadata(
                captureLatencyMs = latencyMs,
                mergeNote = mergeNote,
                frames = list
            )
        } catch (_: Exception) {
            null
        }
    }
}

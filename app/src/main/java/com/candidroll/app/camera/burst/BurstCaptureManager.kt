package com.candidroll.app.camera.burst

import android.content.Context
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

class BurstCaptureManager(private val context: Context) {

    data class BurstCaptureBatch(
        val frames: List<RawBurstCapture>,
        val latencyMs: Long
    )

    /**
     * Captures a rapid 3-frame burst via CameraX ImageCapture, gracefully falling back
     * to 1-2 frames if the device HAL throttles or errors on subsequent captures.
     */
    suspend fun captureBurst(
        imageCapture: ImageCapture,
        targetFrames: Int = 3
    ): BurstCaptureBatch {
        val startMs = System.currentTimeMillis()
        val captured = mutableListOf<RawBurstCapture>()
        val mainExecutor = ContextCompat.getMainExecutor(context)

        for (index in 0 until targetFrames) {
            val frame = withTimeoutOrNull(FRAME_TIMEOUT_MS) {
                captureSingleFrame(imageCapture, mainExecutor, index)
            }
            if (frame != null) {
                captured.add(frame)
            } else if (captured.isNotEmpty()) {
                // Fallback gracefully to the frames already captured if HAL throttles rapid shots
                break
            }
        }

        val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        return BurstCaptureBatch(frames = captured, latencyMs = elapsed)
    }

    private suspend fun captureSingleFrame(
        imageCapture: ImageCapture,
        executor: java.util.concurrent.Executor,
        index: Int
    ): RawBurstCapture? = suspendCancellableCoroutine { cont ->
        imageCapture.takePicture(
            executor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    try {
                        val buffer = image.planes[0].buffer
                        val bytes = ByteArray(buffer.remaining())
                        buffer.get(bytes)
                        val rotation = image.imageInfo.rotationDegrees
                        if (cont.isActive) {
                            cont.resume(
                                RawBurstCapture(
                                    index = index,
                                    jpegBytes = bytes,
                                    rotationDegrees = rotation
                                )
                            )
                        }
                    } catch (_: Exception) {
                        if (cont.isActive) cont.resume(null)
                    } finally {
                        image.close()
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        )
    }

    private companion object {
        const val FRAME_TIMEOUT_MS = 2600L
    }
}

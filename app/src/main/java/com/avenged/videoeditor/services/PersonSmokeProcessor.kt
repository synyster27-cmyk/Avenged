package com.avenged.videoeditor.services

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.BlurMaskFilter
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.Segmenter
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.nio.ByteOrder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Produces a transparent smoke-aura layer from a real person segmentation mask.
 * Feed consecutive video frames in timestamp order to keep the procedural smoke
 * deterministic and visually continuous. The returned bitmap is an overlay only;
 * composite it over the matching source frame (never over the whole screen).
 */
class PersonSmokeProcessor : AutoCloseable {
    data class Settings(
        val intensity: Float = 0.72f,
        val spread: Float = 0.10f,
        val color: Int = Color.WHITE,
        val fade: Float = 0.72f
    ) {
        fun normalized() = copy(
            intensity = intensity.coerceIn(0f, 1f),
            spread = spread.coerceIn(0.02f, 0.35f),
            fade = fade.coerceIn(0.1f, 1f)
        )
    }

    private val segmenter: Segmenter
    private var frameNumber = 0L

    init {
        val options = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.STREAM_MODE)
            .enableRawSizeMask()
            .build()
        segmenter = Segmentation.getClient(options)
    }

    /** Returns a transparent RGBA bitmap with smoke concentrated around the person edge. */
    suspend fun createSmokeLayer(frame: Bitmap, settings: Settings = Settings()): Bitmap {
        require(!frame.isRecycled) { "Input frame has been recycled" }
        val mask = detectPersonMask(frame)
        return createSmokeFromMask(frame.width, frame.height, mask.first, mask.second, settings.normalized(), frameNumber++)
    }

    /** Returns mask probabilities in row-major order and their dimensions. */
    private suspend fun detectPersonMask(frame: Bitmap): Pair<FloatArray, Pair<Int, Int>> =
        suspendCancellableCoroutine { continuation ->
            val task = segmenter.process(InputImage.fromBitmap(frame, 0))
            task.addOnSuccessListener { result ->
                if (!continuation.isActive) return@addOnSuccessListener
                val width = result.width
                val height = result.height
                val buffer = result.buffer.order(ByteOrder.nativeOrder())
                buffer.rewind()
                val probabilities = FloatArray(width * height)
                for (i in probabilities.indices) {
                    probabilities[i] = if (buffer.remaining() >= 4) buffer.float.coerceIn(0f, 1f) else 0f
                }
                continuation.resume(Pair(probabilities, Pair(width, height)))
            }.addOnFailureListener { error ->
                if (continuation.isActive) continuation.resumeWithException(error)
            }
        }

    private fun createSmokeFromMask(
        outputWidth: Int,
        outputHeight: Int,
        mask: FloatArray,
        dimensions: Pair<Int, Int>,
        settings: Settings,
        frame: Long
    ): Bitmap {
        val mw = dimensions.first
        val mh = dimensions.second
        val output = Bitmap.createBitmap(outputWidth, outputHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val scaleX = outputWidth.toFloat() / mw
        val scaleY = outputHeight.toFloat() / mh
        val random = Random(frame.toInt() * 7919 + 17)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = settings.color
            style = Paint.Style.FILL
            maskFilter = BlurMaskFilter(max(2f, min(outputWidth, outputHeight) * 0.009f), BlurMaskFilter.Blur.NORMAL)
        }
        val edgePoints = ArrayList<Pair<Float, Float>>()
        // Sample the segmentation contour, not the entire frame, so smoke hugs the body.
        val step = max(2, min(mw, mh) / 150)
        for (y in 1 until mh - 1 step step) {
            for (x in 1 until mw - 1 step step) {
                val i = y * mw + x
                if (mask[i] < 0.52f) continue
                val edge = mask[i - 1] < 0.42f || mask[i + 1] < 0.42f ||
                    mask[i - mw] < 0.42f || mask[i + mw] < 0.42f
                if (edge) edgePoints.add(Pair(x * scaleX, y * scaleY))
            }
        }
        if (edgePoints.isEmpty()) return output

        val shortSide = min(outputWidth, outputHeight).toFloat()
        val maxDrift = shortSide * settings.spread
        val particleCount = (edgePoints.size * (0.7f + settings.intensity * 1.7f)).toInt().coerceIn(80, 9000)
        repeat(particleCount) {
            val point = edgePoints[random.nextInt(edgePoints.size)]
            val angle = random.nextFloat() * (Math.PI * 2.0).toFloat()
            // Drift outward and upward to create a rising, dispersing aura.
            val distance = random.nextFloat() * maxDrift
            val upward = random.nextFloat() * maxDrift * 0.55f
            val x = point.first + kotlin.math.cos(angle) * distance
            val y = point.second + kotlin.math.sin(angle) * distance - upward - (frame % 24L).toFloat() * 0.35f
            val radius = shortSide * (0.004f + random.nextFloat() * 0.018f) * (0.45f + settings.intensity)
            val alpha = (random.nextInt(18, 92) * settings.intensity * settings.fade).toInt().coerceIn(0, 150)
            paint.alpha = alpha
            canvas.drawCircle(x, y, radius, paint)
        }
        return output
    }

    override fun close() {
        segmenter.close()
    }
}

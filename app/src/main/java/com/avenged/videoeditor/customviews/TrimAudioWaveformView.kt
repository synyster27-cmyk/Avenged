package com.avenged.videoeditor.customviews

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max

/** Source-audio waveform for precision trimming. Touching or dragging scrubs source time. */
class TrimAudioWaveformView(context: Context) : View(context) {
    var sourceDurationMs: Long = 1L
        set(value) { field = value.coerceAtLeast(1L); invalidate() }
    var inMs: Long = 0L
        private set
    var outMs: Long = 1L
        private set
    var playheadMs: Long = 0L
        set(value) { field = value.coerceIn(0L, sourceDurationMs); invalidate() }
    var audioInMs: Long = 0L
        private set
    var audioOutMs: Long = 1L
        private set
    var onAudioRangeChanged: ((Long, Long, Boolean) -> Unit)? = null
    var onScrub: ((Long, Boolean) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val bars = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(83, 190, 150); strokeCap = Paint.Cap.ROUND }
    private val dimBars = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x665F6875 }
    private val rangePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x223CC7A5 }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 177, 66); strokeWidth = 2f * density }
    private val playheadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = 2f * density }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.LTGRAY; textSize = 10f * resources.displayMetrics.scaledDensity }
    private var amplitudes = FloatArray(0)
    private val horizontalPad = 8f * density
    private var scrubbing = false
    private var draggingAudioHandle = 0 // 1 = audio IN, 2 = audio OUT, 0 = playhead scrub

    fun setWaveform(values: FloatArray?) {
        amplitudes = values?.map { it.coerceIn(0f, 1f) }?.toFloatArray() ?: FloatArray(0)
        invalidate()
    }

    fun setRange(startMs: Long, endMs: Long) {
        inMs = startMs.coerceIn(0L, sourceDurationMs)
        outMs = endMs.coerceIn(inMs, sourceDurationMs)
        invalidate()
    }

    fun setAudioRange(startMs: Long, endMs: Long) {
        audioInMs = startMs.coerceIn(0L, sourceDurationMs)
        audioOutMs = endMs.coerceIn((audioInMs + 1L).coerceAtMost(sourceDurationMs), sourceDurationMs)
        invalidate()
    }

    private fun xFor(timeMs: Long): Float {
        val usable = (width - horizontalPad * 2f).coerceAtLeast(1f)
        return horizontalPad + (timeMs.toDouble() / sourceDurationMs.toDouble()).toFloat().coerceIn(0f, 1f) * usable
    }

    private fun timeFor(x: Float): Long {
        val fraction = ((x - horizontalPad) / (width - horizontalPad * 2f).coerceAtLeast(1f)).coerceIn(0f, 1f)
        return (fraction * sourceDurationMs).toLong().coerceIn(0L, sourceDurationMs)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val centerY = height * 0.55f
        val halfHeight = height * 0.34f
        val left = horizontalPad
        val right = width - horizontalPad
        canvas.drawRect(xFor(inMs), 0f, xFor(outMs), height.toFloat(), rangePaint)
        if (amplitudes.isEmpty()) {
            dimBars.strokeWidth = 2f * density
            val count = 48
            for (i in 0 until count) {
                val x = left + (right - left) * i / max(1, count - 1)
                val h = (0.12f + ((i * 17) % 9) / 35f) * halfHeight
                canvas.drawLine(x, centerY - h, x, centerY + h, dimBars)
            }
            canvas.drawText("Extracting audio waveform…", left, 12f * density, labelPaint)
        } else {
            val step = (right - left) / amplitudes.size.coerceAtLeast(1)
            bars.strokeWidth = max(1.5f * density, step * 0.58f)
            amplitudes.forEachIndexed { index, amp ->
                val x = left + (index + 0.5f) * step
                val h = max(1.5f * density, amp * halfHeight)
                val time = (index.toDouble() / amplitudes.size * sourceDurationMs).toLong()
                canvas.drawLine(x, centerY - h, x, centerY + h, if (time in inMs..outMs) bars else dimBars)
            }
        }
        val inX = xFor(inMs)
        val outX = xFor(outMs)
        canvas.drawLine(inX, 0f, inX, height.toFloat(), handlePaint)
        canvas.drawLine(outX, 0f, outX, height.toFloat(), handlePaint)
        // Independent audio handles use a lower grip so they remain distinguishable
        // from the video IN/OUT markers above the waveform centerline.
        val audioPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(80, 170, 255); strokeWidth = 3f * density }
        val audioInX = xFor(audioInMs)
        val audioOutX = xFor(audioOutMs)
        canvas.drawLine(audioInX, height * 0.70f, audioInX, height.toFloat(), audioPaint)
        canvas.drawLine(audioOutX, height * 0.70f, audioOutX, height.toFloat(), audioPaint)
        canvas.drawCircle(audioInX, height * 0.76f, 4f * density, audioPaint)
        canvas.drawCircle(audioOutX, height * 0.76f, 4f * density, audioPaint)
        val playX = xFor(playheadMs)
        canvas.drawLine(playX, 0f, playX, height.toFloat(), playheadPaint)
        canvas.drawCircle(playX, centerY, 3.5f * density, playheadPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scrubbing = true
                parent?.requestDisallowInterceptTouchEvent(true)
                val inDistance = abs(event.x - xFor(audioInMs))
                val outDistance = abs(event.x - xFor(audioOutMs))
                val hitRadius = 24f * density
                draggingAudioHandle = when {
                    inDistance <= hitRadius && inDistance <= outDistance -> 1
                    outDistance <= hitRadius -> 2
                    else -> 0
                }
                if (draggingAudioHandle == 0) {
                    playheadMs = timeFor(event.x)
                    onScrub?.invoke(playheadMs, false)
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (scrubbing) {
                    val time = timeFor(event.x)
                    if (draggingAudioHandle == 1) {
                        audioInMs = time.coerceAtMost(audioOutMs - 1L)
                        onAudioRangeChanged?.invoke(audioInMs, audioOutMs, false)
                    } else if (draggingAudioHandle == 2) {
                        audioOutMs = time.coerceAtLeast(audioInMs + 1L)
                        onAudioRangeChanged?.invoke(audioInMs, audioOutMs, false)
                    } else {
                        playheadMs = time
                        onScrub?.invoke(playheadMs, false)
                    }
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (scrubbing) {
                    val time = timeFor(event.x)
                    if (draggingAudioHandle == 1) {
                        audioInMs = time.coerceAtMost(audioOutMs - 1L)
                        onAudioRangeChanged?.invoke(audioInMs, audioOutMs, true)
                    } else if (draggingAudioHandle == 2) {
                        audioOutMs = time.coerceAtLeast(audioInMs + 1L)
                        onAudioRangeChanged?.invoke(audioInMs, audioOutMs, true)
                    } else {
                        playheadMs = time
                        onScrub?.invoke(playheadMs, true)
                    }
                }
                draggingAudioHandle = 0
                scrubbing = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                performClick()
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

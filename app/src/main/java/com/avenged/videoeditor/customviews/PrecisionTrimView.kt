package com.avenged.videoeditor.customviews

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A compact source-time filmstrip with independent, frame-snapped IN/OUT handles. */
class PrecisionTrimView(context: Context) : View(context) {
    var sourceDurationMs: Long = 1L
        set(value) { field = value.coerceAtLeast(1L); invalidate() }
    var inMs: Long = 0L
        private set
    var outMs: Long = 1L
        private set
    var frameIntervalMs: Long = 33L
    var onRangeChanged: ((Long, Long, Boolean) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val sidePad = 18f * density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xAA08090D.toInt() }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 2f * density }
    private val inPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0, 190, 170); style = Paint.Style.FILL }
    private val outPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(245, 153, 54); style = Paint.Style.FILL }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 10f * resources.displayMetrics.scaledDensity; typeface = android.graphics.Typeface.DEFAULT_BOLD }
    private val frameRect = RectF()
    private val frames = mutableListOf<Bitmap>()
    private var activeHandle = 0 // 1 = IN, 2 = OUT
    private var windowStartMs = 0L
    private var windowEndMs = 1L
    private val minRangeMs get() = max(frameIntervalMs, 1L)

    fun setRange(startMs: Long, endMs: Long) {
        val minimum = min(minRangeMs, sourceDurationMs)
        inMs = startMs.coerceIn(0L, (sourceDurationMs - minimum).coerceAtLeast(0L))
        outMs = endMs.coerceIn((inMs + minimum).coerceAtMost(sourceDurationMs), sourceDurationMs)
        updateZoomWindow()
        invalidate()
    }

    fun setFrames(bitmaps: List<Bitmap>) {
        frames.clear()
        frames.addAll(bitmaps.filter { !it.isRecycled })
        invalidate()
    }

    fun releaseFrames() {
        frames.forEach { if (!it.isRecycled) it.recycle() }
        frames.clear()
        invalidate()
    }

    private fun updateZoomWindow() {
        val selectedSpan = (outMs - inMs).coerceAtLeast(minRangeMs)
        val windowSpan = min(sourceDurationMs, max((selectedSpan.toDouble() * 2.5).toLong(), sourceDurationMs / 10L))
        val center = inMs + selectedSpan / 2L
        windowStartMs = (center - windowSpan / 2L).coerceIn(0L, (sourceDurationMs - windowSpan).coerceAtLeast(0L))
        windowEndMs = (windowStartMs + windowSpan).coerceAtMost(sourceDurationMs).coerceAtLeast(windowStartMs + 1L)
    }

    private fun xFor(timeMs: Long): Float {
        val usable = (width - sidePad * 2f).coerceAtLeast(1f)
        val fraction = ((timeMs - windowStartMs).toFloat() / (windowEndMs - windowStartMs).toFloat()).coerceIn(0f, 1f)
        return sidePad + fraction * usable
    }

    private fun timeFor(x: Float): Long {
        val usable = (width - sidePad * 2f).coerceAtLeast(1f)
        val fraction = ((x - sidePad) / usable).coerceIn(0f, 1f)
        val raw = windowStartMs + (fraction * (windowEndMs - windowStartMs)).toLong()
        return ((raw + minRangeMs / 2L) / minRangeMs) * minRangeMs
    }

    private fun panZoomWindowIfNeeded(value: Long) {
        val span = (windowEndMs - windowStartMs).coerceAtLeast(1L)
        val margin = span / 12L
        if (activeHandle == 1 && value < windowStartMs + margin) {
            windowStartMs = (windowStartMs - span / 5L).coerceAtLeast(0L)
            windowEndMs = (windowStartMs + span).coerceAtMost(sourceDurationMs)
        } else if (activeHandle == 2 && value > windowEndMs - margin) {
            windowEndMs = (windowEndMs + span / 5L).coerceAtMost(sourceDurationMs)
            windowStartMs = (windowEndMs - span).coerceAtLeast(0L)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val top = 8f * density
        val bottom = height - 8f * density
        if (bottom <= top) return
        val left = sidePad
        val right = width - sidePad
        val count = frames.size
        if (count > 0) {
            val visible = frames.mapIndexedNotNull { index, bitmap ->
                val time = if (count <= 1) 0L else sourceDurationMs * index / (count - 1)
                if (time in windowStartMs..windowEndMs) bitmap else null
            }
            if (visible.isNotEmpty()) {
                val cellWidth = (right - left) / visible.size
                visible.forEachIndexed { index, bitmap ->
                    val l = left + index * cellWidth
                    frameRect.set(l, top, l + cellWidth + 1f, bottom)
                    canvas.drawBitmap(bitmap, null, frameRect, fill)
                }
            } else {
                fill.color = 0xFF343741.toInt()
                canvas.drawRect(left, top, right, bottom, fill)
            }
        } else {
            fill.color = 0xFF343741.toInt()
            canvas.drawRoundRect(left, top, right, bottom, 6f * density, 6f * density, fill)
            val stripeCount = 12
            fill.color = 0xFF454954.toInt()
            for (i in 0 until stripeCount) {
                val x = left + (right - left) * i / stripeCount
                canvas.drawRect(x, top, x + 1.5f * density, bottom, fill)
            }
        }

        val inX = xFor(inMs)
        val outX = xFor(outMs)
        canvas.drawRect(left, top, inX, bottom, shade)
        canvas.drawRect(outX, top, right, bottom, shade)
        canvas.drawRect(inX, top, outX, bottom, border)
        drawHandle(canvas, inX, top, bottom, inPaint, "IN")
        drawHandle(canvas, outX, top, bottom, outPaint, "OUT")
        canvas.drawText("DRAG IN / OUT", left, height - 1f, text)
    }

    private fun drawHandle(canvas: Canvas, x: Float, top: Float, bottom: Float, paint: Paint, label: String) {
        val w = 10f * density
        canvas.drawRoundRect(x - w / 2f, top - 2f * density, x + w / 2f, bottom + 2f * density, 4f * density, 4f * density, paint)
        canvas.drawCircle(x, top + 7f * density, 3f * density, fill.apply { color = Color.WHITE })
        canvas.drawText(label, x + 7f * density, top + 13f * density, text)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val inDistance = abs(event.x - xFor(inMs))
                val outDistance = abs(event.x - xFor(outMs))
                activeHandle = if (inDistance <= outDistance) 1 else 2
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromTouch(event.x, false)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                updateFromTouch(event.x, false)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                updateFromTouch(event.x, true)
                activeHandle = 0
                parent?.requestDisallowInterceptTouchEvent(false)
                performClick()
                return true
            }
        }
        return true
    }

    private fun updateFromTouch(x: Float, finished: Boolean) {
        val value = timeFor(x).coerceIn(0L, sourceDurationMs)
        if (activeHandle == 1) inMs = value.coerceAtMost(outMs - minRangeMs).coerceAtLeast(0L)
        if (activeHandle == 2) outMs = value.coerceAtLeast(inMs + minRangeMs).coerceAtMost(sourceDurationMs)
        panZoomWindowIfNeeded(value)
        invalidate()
        onRangeChanged?.invoke(inMs, outMs, finished)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

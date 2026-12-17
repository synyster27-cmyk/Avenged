package com.avenged.videoeditor.customviews

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.avenged.videoeditor.utils.performAppHapticFeedback

class TrackTrimView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var videoDurationMs: Long = 0L
    var maxDurationMs: Long = 0L
    var maxSelectionDurationMs: Long? = null
    var startTimeMs: Long = 0L
    var endTimeMs: Long = 0L
    var activeStartMs: Long = 0L
    var activeEndMs: Long = 0L

    enum class DragTarget { NONE, LEFT, RIGHT, CENTER }

    var onTrimChanged: ((Long, Long, DragTarget) -> Unit)? = null
    var onTrimAdjusting: ((Long, Long) -> Unit)? = null
    var onTrimAdjustingWithDelta: ((Long, Long, Long, Long) -> Unit)? = null
    var onDragStateChanged: ((Boolean) -> Unit)? = null
    var customMsPerPixel: Float? = null
    /** Optional frame-grid snapping interval in this view's time coordinate. */
    var trimSnapIntervalMs: Long = 0L

    var trackColor: Int = Color.parseColor("#4285F4") // Default blue
    var trackLabel: String? = null
    var isSelectedTrack: Boolean = false
    var isMainVideoTrack: Boolean = false
    var isTrimEnabled: Boolean = true
    var trackIcon: android.graphics.drawable.Drawable? = null
    var trackThumbnail: android.graphics.Bitmap? = null
    var isAudioTrack: Boolean = false
    var onTrackClicked: (() -> Unit)? = null
    
    var beats: List<Long> = emptyList()
    var internalStartMs: Long = 0L
    var keyframes: List<Long> = emptyList()
    var audioAmplitudes: FloatArray? = null

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 32f
        textAlign = Paint.Align.LEFT
        isFakeBoldText = true
    }

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#252429") // solid color to mask video frames and create a shrinking effect
        style = Paint.Style.FILL
    }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#40FFFFFF") // Semi-transparent white
        style = Paint.Style.STROKE
        strokeWidth = 3f
        strokeCap = Paint.Cap.ROUND
    }
    private val beatPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    // Reused drawing objects: this view redraws frequently while the timeline scrolls.
    private val keyframePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFD700")
        style = Paint.Style.FILL
    }
    private val selectionOverlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1AFF4081")
        style = Paint.Style.FILL
    }
    private val trimMarkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 3f * resources.displayMetrics.density
        style = Paint.Style.STROKE
    }
    private val inTagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00AFA0")
        style = Paint.Style.FILL
    }
    private val outTagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F08A24")
        style = Paint.Style.FILL
    }
    private val trimLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 10f * resources.displayMetrics.scaledDensity
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val gripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4D000000")
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val labelTextPaint = android.text.TextPaint(textPaint)
    private val diamondPath = android.graphics.Path()
    private val selectionRectF = RectF()
    private val leftTagRectF = RectF()
    private val rightTagRectF = RectF()
    private val rectF = RectF()
    private val thumbnailRectF = RectF()
    // Visible handle width remains compact; touch hit area is intentionally much larger.
    private val handleWidth = 24f * resources.displayMetrics.density
    private val handleHitRadius = 8f * resources.displayMetrics.density

    private var dragTarget = DragTarget.NONE
    private var lastTouchX = 0f
    private var downTouchX = 0f
    private var dragStartStartTimeMs = 0L
    private var dragStartEndTimeMs = 0L
    
    private var handleScaleAnimator: android.animation.ValueAnimator? = null
    private var currentHandleScale = 1.0f

    private var isDraggingHandle = false
        set(value) {
            if (field != value) {
                field = value
                val targetScale = if (value) 1.6f else 1.0f
                handleScaleAnimator?.cancel()
                handleScaleAnimator = android.animation.ValueAnimator.ofFloat(currentHandleScale, targetScale).apply {
                    duration = 150
                    addUpdateListener {
                        currentHandleScale = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
                
                if (value) {
                    performAppHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                } else {
                    performAppHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                }
            }
        }

    fun setRange(videoDurationMs: Long, startTimeMs: Long, endTimeMs: Long) {
        this.videoDurationMs = videoDurationMs
        this.startTimeMs = startTimeMs.coerceIn(0L, videoDurationMs)
        this.endTimeMs = endTimeMs.coerceIn(this.startTimeMs, videoDurationMs)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (videoDurationMs <= 0 || width <= 0) return

        val msPerPixel = customMsPerPixel ?: (videoDurationMs.toFloat() / width)
        val startX = startTimeMs / msPerPixel
        val endX = endTimeMs / msPerPixel

        rectF.set(startX, 0f, endX, height.toFloat())
        
        // Draw track fill
        if (isMainVideoTrack) {
            if (isSelectedTrack) {
                if (isTrimEnabled) {
                    // Dim bounds removed to prevent covering adjacent clips
                    
                    // Draw a thick border enclosing the active range when selected
                    borderPaint.color = Color.parseColor("#FF4081")
                    borderPaint.strokeWidth = 8f
                    canvas.drawRect(rectF, borderPaint)
                } else {
                    // Main track selection highlight without trimmer handles/ghosts
                    borderPaint.color = Color.parseColor("#FF2A6D") // Electric Pink selection
                    borderPaint.strokeWidth = 10f
                    // Inset the rect so the stroke doesn't get clipped by the parent FrameLayout
                    val inset = borderPaint.strokeWidth / 2f
                    selectionRectF.set(rectF.left + inset, rectF.top + inset, rectF.right - inset, rectF.bottom - inset)
                    canvas.drawRect(selectionRectF, borderPaint)
                    selectionOverlayPaint.color = Color.parseColor("#33FF2A6D")
                    canvas.drawRect(selectionRectF, selectionOverlayPaint)
                }
            }
        } else {
            trackPaint.color = trackColor
            trackPaint.alpha = 200
            canvas.drawRoundRect(rectF, 12f, 12f, trackPaint)
        }

        // Draw Audio Wave Background
        if (isAudioTrack) {
            canvas.save()
            canvas.clipRect(rectF)
            val centerY = height / 2f
            val maxAmplitude = height * 0.35f
            
            if (audioAmplitudes != null && audioAmplitudes!!.isNotEmpty()) {
                val amps = audioAmplitudes!!
                // Respect the current viewport clip. A long audio clip can be much
                // wider than the screen; drawing off-screen samples wastes UI-thread time.
                val visibleClip = canvas.clipBounds
                var x = maxOf(startX + handleWidth + 4f, visibleClip.left.toFloat())
                val waveSpacing = 6f // Preserve existing waveform density
                
                // Map the time at pixel x to an index in audioAmplitudes
                while (x < endX - handleWidth) {
                    val relativeTimeMs = ((x - startX) * msPerPixel).toLong()
                    // audioAmplitudes represents the entire videoDurationMs
                    val index = ((relativeTimeMs.toFloat() / videoDurationMs) * amps.size).toInt()
                    
                    val ampValue = if (index in amps.indices) amps[index] else 0.0f
                    val amplitude = maxAmplitude * ampValue
                    
                    if (amplitude > 1f) {
                        canvas.drawLine(x, centerY - amplitude, x, centerY + amplitude, wavePaint)
                    } else {
                        // Draw at least a tiny dot for silence
                        canvas.drawLine(x, centerY - 1f, x, centerY + 1f, wavePaint)
                    }
                    x += waveSpacing
                }
            } else {
                // Fallback to procedural wave if no data
                val visibleClip = canvas.clipBounds
                var x = maxOf(startX + handleWidth + 4f, visibleClip.left.toFloat())
                val waveSpacing = 12f
                var timeOffset = 0f
                while (x < endX - handleWidth) {
                    val amplitude = maxAmplitude * (0.3f + 0.7f * Math.abs(Math.sin((x + timeOffset) * 0.05).toFloat()))
                    canvas.drawLine(x, centerY - amplitude, x, centerY + amplitude, wavePaint)
                    x += waveSpacing
                    timeOffset += 1f
                }
            }
            canvas.restore()
        }

        // Draw Beat Markers
        if (beats.isNotEmpty()) {
            canvas.save()
            canvas.clipRect(rectF)
            val beatRadius = 4f
            val yPos = height - 12f
            for (beatTimeMs in beats) {
                val relativeToInternalStart = beatTimeMs - internalStartMs
                if (relativeToInternalStart >= 0) {
                    val beatX = startX + (relativeToInternalStart / msPerPixel)
                    if (beatX <= endX) {
                        canvas.drawCircle(beatX, yPos, beatRadius, beatPaint)
                    }
                }
            }
            canvas.restore()
        }

        // Draw Keyframe Markers
        if (keyframes.isNotEmpty()) {
            canvas.save()
            canvas.clipRect(rectF)
            val size = 12f // size of the diamond
            val halfSize = size / 2f
            val yPos = height - 12f // Draw near the bottom like beat markers

            for (kfTimeMs in keyframes) {
                val kfX = startX + (kfTimeMs / msPerPixel)
                if (kfX >= startX && kfX <= endX) {
                    diamondPath.reset()
                    diamondPath.moveTo(kfX, yPos - halfSize)
                    diamondPath.lineTo(kfX + halfSize, yPos)
                    diamondPath.lineTo(kfX, yPos + halfSize)
                    diamondPath.lineTo(kfX - halfSize, yPos)
                    diamondPath.close()
                    canvas.drawPath(diamondPath, keyframePaint)
                }
            }
            canvas.restore()
        }
        
        // Draw track border
        if (!isMainVideoTrack) {
            if (isSelectedTrack) {
                borderPaint.color = Color.parseColor("#FF4081") // Vibrant pink selection accent
                borderPaint.strokeWidth = 6f
                canvas.drawRoundRect(rectF, 12f, 12f, borderPaint)
                
                // Draw a subtle 10% opacity pink overlay inside the track
                selectionOverlayPaint.color = Color.parseColor("#1AFF4081")
                canvas.drawRoundRect(rectF, 12f, 12f, selectionOverlayPaint)
            } else {
                borderPaint.color = Color.parseColor("#33FFFFFF") // Subtle 20% opacity white outline
                borderPaint.strokeWidth = 2f
                canvas.drawRoundRect(rectF, 12f, 12f, borderPaint)
            }
        }

        // Draw Icon, Thumbnail, and Label if available
        var textStartX = startX + handleWidth + 16f
        val iconSize = 36
        val iconTop = (height - iconSize) / 2

        if (trackIcon != null) {
            trackIcon?.setBounds(textStartX.toInt(), iconTop, (textStartX + iconSize).toInt(), iconTop + iconSize)
            trackIcon?.setTint(Color.WHITE)
            trackIcon?.draw(canvas)
            textStartX += iconSize + 12f
        }

        if (trackThumbnail != null) {
            val thumbWidth = (iconSize * 1.5f)
            thumbnailRectF.set(textStartX, iconTop.toFloat(), textStartX + thumbWidth, iconTop.toFloat() + iconSize)
            canvas.drawBitmap(trackThumbnail!!, null, thumbnailRectF, trackPaint)
            textStartX += thumbWidth + 12f
        }

        if (trackLabel != null) {
            val padding = 16f
            val maxTextWidth = (endX - startX) - (textStartX - startX) - handleWidth - padding
            if (maxTextWidth > 20f) {
                val textToDraw = android.text.TextUtils.ellipsize(
                    trackLabel,
                    labelTextPaint,
                    maxTextWidth,
                    android.text.TextUtils.TruncateAt.END
                ).toString()
                
                val textY = height / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
                canvas.drawText(textToDraw, textStartX, textY, textPaint)
            }
        }

        // CapCut-style non-destructive trim preview: keep the full source strip
        // visible, dim only the portions outside the selected IN/OUT range.
        if (isMainVideoTrack && isSelectedTrack && isTrimEnabled) {
            val dimColor = Color.argb(178, 8, 10, 14)
            dimPaint.color = dimColor
            if (startX > 0f) canvas.drawRect(0f, 0f, startX, height.toFloat(), dimPaint)
            if (endX < width.toFloat()) canvas.drawRect(endX, 0f, width.toFloat(), height.toFloat(), dimPaint)

            val density = resources.displayMetrics.density
            val tagWidth = 30f * density
            val tagHeight = 18f * density
            val top = 3f * density
            trimMarkerPaint.color = Color.parseColor("#00D6C5")
            canvas.drawLine(startX, 0f, startX, height.toFloat(), trimMarkerPaint)
            trimMarkerPaint.color = Color.parseColor("#FFB04A")
            canvas.drawLine(endX, 0f, endX, height.toFloat(), trimMarkerPaint)
            leftTagRectF.set(startX, top, startX + tagWidth, top + tagHeight)
            rightTagRectF.set(endX - tagWidth, top, endX, top + tagHeight)
            canvas.drawRoundRect(leftTagRectF, 4f * density, 4f * density, inTagPaint)
            canvas.drawRoundRect(rightTagRectF, 4f * density, 4f * density, outTagPaint)
            canvas.drawText("IN", leftTagRectF.centerX(), top + tagHeight * 0.68f, trimLabelPaint)
            canvas.drawText("OUT", rightTagRectF.centerX(), top + tagHeight * 0.68f, trimLabelPaint)
        }

        if (isTrimEnabled) {
            val currentHandleWidth = handleWidth * currentHandleScale
            if (isMainVideoTrack) {
                handlePaint.color = Color.parseColor("#FF4081")
            } else {
                handlePaint.color = Color.WHITE
            }
            // Draw left handle
            canvas.drawRect(startX, 0f, startX + currentHandleWidth, height.toFloat(), handlePaint)
            // Draw right handle
            canvas.drawRect(endX - currentHandleWidth, 0f, endX, height.toFloat(), handlePaint)

            // Draw vertical grip lines on the handles
            // Left handle grip lines
            val leftMidX = startX + currentHandleWidth / 2f
            canvas.drawLine(leftMidX - 4f, height * 0.3f, leftMidX - 4f, height * 0.7f, gripPaint)
            canvas.drawLine(leftMidX + 4f, height * 0.3f, leftMidX + 4f, height * 0.7f, gripPaint)
            
            // Right handle grip lines
            val rightMidX = endX - currentHandleWidth / 2f
            canvas.drawLine(rightMidX - 4f, height * 0.3f, rightMidX - 4f, height * 0.7f, gripPaint)
            canvas.drawLine(rightMidX + 4f, height * 0.3f, rightMidX + 4f, height * 0.7f, gripPaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (videoDurationMs <= 0 || width <= 0 || height <= 0) return false

        val msPerPixel = customMsPerPixel ?: (videoDurationMs.toFloat() / width)
        if (msPerPixel <= 0f || !msPerPixel.isFinite()) return false
        val startX = startTimeMs / msPerPixel
        val endX = endTimeMs / msPerPixel

        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.x
                downTouchX = event.x
                dragStartStartTimeMs = startTimeMs
                dragStartEndTimeMs = endTimeMs
                // Keep edge hit targets tight and choose the nearest edge when a short
                // clip makes the left/right hit zones overlap. Previously the left edge
                // always won that overlap, so touching near the right edge could collapse
                // the clip unexpectedly.
                val leftDistance = kotlin.math.abs(event.x - startX)
                val rightDistance = kotlin.math.abs(event.x - endX)
                val edgeHitWidth = handleWidth + handleHitRadius
                val hitLeft = isTrimEnabled && leftDistance <= edgeHitWidth
                val hitRight = isTrimEnabled && rightDistance <= edgeHitWidth
                dragTarget = when {
                    hitLeft && hitRight -> if (leftDistance <= rightDistance) DragTarget.LEFT else DragTarget.RIGHT
                    hitLeft -> DragTarget.LEFT
                    hitRight -> DragTarget.RIGHT
                    event.x >= startX && event.x <= endX -> DragTarget.CENTER
                    else -> DragTarget.NONE
                }
                isDraggingHandle = isTrimEnabled && (dragTarget == DragTarget.LEFT || dragTarget == DragTarget.RIGHT)
                if (dragTarget != DragTarget.NONE) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    if (dragTarget == DragTarget.LEFT || dragTarget == DragTarget.RIGHT) {
                        onDragStateChanged?.invoke(true)
                    }
                }
                return dragTarget != DragTarget.NONE
            }
            MotionEvent.ACTION_MOVE -> {
                // Dragging the body is reserved for the existing long-press clip-reorder
                // gesture. Only the left/right handles may change trim values.
                if (!isTrimEnabled || dragTarget == DragTarget.CENTER) return true
                val previousStartMs = startTimeMs
                val previousEndMs = endTimeMs
                val dx = event.x - lastTouchX
                val rawDeltaMs = (dx * msPerPixel).toLong()
                val dtMs = if (trimSnapIntervalMs > 0L &&
                    (dragTarget == DragTarget.LEFT || dragTarget == DragTarget.RIGHT)) {
                    val origin = if (dragTarget == DragTarget.LEFT) dragStartStartTimeMs else dragStartEndTimeMs
                    val absoluteDelta = ((event.x - downTouchX) * msPerPixel).toDouble()
                    // Round to the nearest source-frame boundary rather than truncating.
                    val snappedAbsolute = kotlin.math.round((origin + absoluteDelta) / trimSnapIntervalMs).toLong() * trimSnapIntervalMs
                    snappedAbsolute - if (dragTarget == DragTarget.LEFT) startTimeMs else endTimeMs
                } else rawDeltaMs

                when (dragTarget) {
                    DragTarget.LEFT -> {
                        val minStart = 0L
                        val maxStart = endTimeMs - 100L
                        if (maxSelectionDurationMs != null && endTimeMs - (startTimeMs + dtMs) > maxSelectionDurationMs!!) {
                            // If user drags left making the window larger than max, limit it
                            startTimeMs = endTimeMs - maxSelectionDurationMs!!
                        } else {
                            startTimeMs = (startTimeMs + dtMs).coerceIn(minStart, maxStart.coerceAtLeast(minStart))
                        }
                    }
                    DragTarget.RIGHT -> {
                        val minEnd = startTimeMs + 100L
                        val limit = if (maxDurationMs > 0L) maxDurationMs else videoDurationMs
                        if (maxSelectionDurationMs != null && (endTimeMs + dtMs) - startTimeMs > maxSelectionDurationMs!!) {
                            // If user drags right making the window larger than max, limit it
                            endTimeMs = startTimeMs + maxSelectionDurationMs!!
                        } else {
                            endTimeMs = (endTimeMs + dtMs).coerceIn(minEnd, limit.coerceAtLeast(minEnd))
                        }
                    }
                    DragTarget.CENTER -> {
                        val duration = endTimeMs - startTimeMs
                        val minCenterStart = 0L
                        val limit = if (maxDurationMs > 0L) maxDurationMs else videoDurationMs
                        val maxCenterStart = limit - duration
                        startTimeMs = (startTimeMs + dtMs).coerceIn(minCenterStart, maxCenterStart.coerceAtLeast(minCenterStart))
                        endTimeMs = startTimeMs + duration
                    }
                    DragTarget.NONE -> {}
                }
                
                lastTouchX = event.x
                invalidate()
                onTrimAdjusting?.invoke(startTimeMs, endTimeMs)
                // The callback consumes the actual incremental delta for preview seeking.
                val incrementalStartDelta = if (dragTarget == DragTarget.LEFT) startTimeMs - previousStartMs else 0L
                val incrementalEndDelta = if (dragTarget == DragTarget.RIGHT) endTimeMs - previousEndMs else 0L
                onTrimAdjustingWithDelta?.invoke(startTimeMs, endTimeMs, incrementalStartDelta, incrementalEndDelta)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragTarget != DragTarget.NONE) {
                    val wasDrag = Math.abs(event.x - downTouchX) > 10f
                    if (!isTrimEnabled) {
                        if (!wasDrag && event.action == MotionEvent.ACTION_UP) {
                            onTrackClicked?.invoke()
                        }
                    } else {
                        if (!wasDrag && dragTarget == DragTarget.CENTER && event.action == MotionEvent.ACTION_UP) {
                            onTrackClicked?.invoke()
                        } else if (wasDrag && (dragTarget == DragTarget.LEFT || dragTarget == DragTarget.RIGHT)) {
                            onTrimChanged?.invoke(startTimeMs, endTimeMs, dragTarget)
                        }
                    }
                    val finishedTarget = dragTarget
                    dragTarget = DragTarget.NONE
                    isDraggingHandle = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    if (finishedTarget == DragTarget.LEFT || finishedTarget == DragTarget.RIGHT) {
                        onDragStateChanged?.invoke(false)
                    }
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}

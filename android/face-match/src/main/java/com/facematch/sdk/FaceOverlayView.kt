package com.facematch.sdk

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View

/** Transparent face-position and active-liveness guidance drawn over CameraX. */
class FaceOverlayView(context: Context) : View(context) {
    @Volatile private var frame = FaceFrameResult(null, null, 1, 1)
    @Volatile private var instruction = "Keep your face centered"
    @Volatile private var livenessComplete = false
    @Volatile private var cueAction: LivenessAction? = null
    @Volatile private var currentAction: LivenessAction? = null
    @Volatile private var circleStage = 0
    @Volatile private var circleProgress = 0f
    @Volatile private var circleCompleted = false

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 16f * scaledDensity
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        color = Color.WHITE
    }
    private val scrimPaint = Paint().apply { color = Color.parseColor("#24000000") }
    private val instructionPanelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E6111827")
        style = Paint.Style.FILL
    }
    private val instructionBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FBBF24")
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val cueBackgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#D9111827")
        style = Paint.Style.FILL
    }
    private val cuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FBBF24")
        style = Paint.Style.STROKE
        strokeWidth = 6f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val circleTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#BFFBBF24")
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        pathEffect = DashPathEffect(floatArrayOf(8f * density, 7f * density), 0f)
    }
    private val circleTargetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FBBF24")
        style = Paint.Style.FILL
    }
    private val circleProgressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4ADE80")
        style = Paint.Style.STROKE
        strokeWidth = 7f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val alertPanelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E6B91C1C")
        style = Paint.Style.FILL
    }
    private val alertTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 13f * scaledDensity
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        letterSpacing = 0.08f
    }

    fun update(result: FaceFrameResult, progress: LivenessProgress) {
        frame = result
        instruction = progress.instruction
        livenessComplete = progress.isComplete
        cueAction = progress.cueAction
        currentAction = progress.currentAction
        circleStage = progress.circleStage
        circleProgress = progress.circleProgress
        circleCompleted = progress.completedActions.contains(LivenessAction.CIRCLE)
        postInvalidate()
    }

    fun reset() {
        frame = FaceFrameResult(null, null, 1, 1)
        instruction = "Keep your face centered"
        livenessComplete = false
        cueAction = null
        currentAction = null
        circleStage = 0
        circleProgress = 0f
        circleCompleted = false
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val viewWidth = width.toFloat()
        val viewHeight = height.toFloat()
        if (viewWidth <= 0f || viewHeight <= 0f) return

        canvas.drawRect(0f, 0f, viewWidth, viewHeight, scrimPaint)
        // Use the largest circle that fits this camera view while preserving
        // room below it for the instruction panel. This scales naturally from
        // compact phones to large screens instead of imposing a small frame.
        val circleDiameter = minOf(
            viewWidth - 32f * density,
            viewHeight - 88f * density
        ).coerceAtLeast(0f)
        if (circleDiameter <= 0f) return
        val centerX = viewWidth / 2f
        val centerY = 12f * density + circleDiameter / 2f
        val guide = RectF(
            centerX - circleDiameter / 2f,
            centerY - circleDiameter / 2f,
            centerX + circleDiameter / 2f,
            centerY + circleDiameter / 2f
        )

        val color = when {
            frame.hasMultipleFaces -> Color.parseColor("#EF4444")
            livenessComplete -> Color.parseColor("#4ADE80")
            !frame.hasFace -> Color.parseColor("#EF4444")
            !frame.isPositioned -> Color.parseColor("#F59E0B")
            else -> Color.parseColor("#22C55E")
        }
        if (frame.hasMultipleFaces) drawMultipleFacesAlert(canvas, guide)
        if (currentAction == LivenessAction.CIRCLE && cueAction != LivenessAction.CIRCLE) {
            drawCircleRing(canvas, guide, circleProgress)
        }
        if (circleCompleted && cueAction != LivenessAction.CIRCLE) {
            drawCircleRing(canvas, guide, 1f)
        }
        cueAction?.let { drawActionCue(canvas, guide, it) }
        drawInstructionPanel(canvas, guide, color)
    }

    private fun drawMultipleFacesAlert(canvas: Canvas, guide: RectF) {
        val panelHeight = 38f * density
        val panelWidth = minOf(width * 0.86f, 290f * density)
        val bottom = maxOf(panelHeight + 8f * density, guide.top - 12f * density)
        val panel = RectF(
            (width - panelWidth) / 2f,
            bottom - panelHeight,
            (width + panelWidth) / 2f,
            bottom
        )
        canvas.drawRoundRect(panel, 19f * density, 19f * density, alertPanelPaint)
        val baseline = panel.centerY() - (alertTextPaint.ascent() + alertTextPaint.descent()) / 2f
        canvas.drawText(
            "${frame.faceCount} FACES DETECTED — ONLY ONE ALLOWED",
            panel.centerX(),
            baseline,
            alertTextPaint
        )
    }

    private fun drawActionCue(canvas: Canvas, guide: RectF, action: LivenessAction) {
        if (action == LivenessAction.CIRCLE) {
            drawCircleCue(canvas, guide)
            return
        }
        val centerX = guide.centerX()
        val centerY = guide.top + 48f * density
        val radius = 31f * density
        canvas.drawCircle(centerX, centerY, radius, cueBackgroundPaint)

        when (action) {
            LivenessAction.CIRCLE -> Unit
            LivenessAction.LEFT -> drawArrow(canvas, centerX, centerY, -1f, 0f)
            LivenessAction.RIGHT -> drawArrow(canvas, centerX, centerY, 1f, 0f)
            LivenessAction.UP -> drawArrow(canvas, centerX, centerY, 0f, -1f)
            LivenessAction.DOWN -> drawArrow(canvas, centerX, centerY, 0f, 1f)
            LivenessAction.BLINK -> drawBlinkCue(canvas, centerX, centerY)
        }
    }

    private fun drawCircleCue(canvas: Canvas, guide: RectF) {
        drawCircleRing(canvas, guide, circleProgress)
        val radius = minOf(guide.width(), guide.height()) / 2f
        val targetRadius = radius * 0.78f
        val centerX = guide.centerX()
        val centerY = guide.centerY()

        // Clockwise checkpoints: top, right, bottom, left, top, then center.
        val target = when (circleStage) {
            0, 4 -> Pair(centerX, centerY - targetRadius)
            1 -> Pair(centerX + targetRadius, centerY)
            2 -> Pair(centerX, centerY + targetRadius)
            3 -> Pair(centerX - targetRadius, centerY)
            else -> Pair(centerX, centerY)
        }
        canvas.drawCircle(target.first, target.second, 10f * density, cueBackgroundPaint)
        canvas.drawCircle(target.first, target.second, 6f * density, circleTargetPaint)
    }

    private fun drawCircleRing(canvas: Canvas, guide: RectF, progress: Float) {
        val radius = minOf(guide.width(), guide.height()) / 2f
        val centerX = guide.centerX()
        val centerY = guide.centerY()
        canvas.drawCircle(centerX, centerY, radius, circleTrackPaint)
        if (progress <= 0f) return
        val ring = RectF(
            centerX - radius,
            centerY - radius,
            centerX + radius,
            centerY + radius
        )
        canvas.drawArc(
            ring,
            -90f,
            360f * progress.coerceIn(0f, 1f),
            false,
            circleProgressPaint
        )
    }

    private fun drawArrow(canvas: Canvas, centerX: Float, centerY: Float, dx: Float, dy: Float) {
        val length = 34f * density
        val head = 13f * density
        val tipX = centerX + dx * length / 2f
        val tipY = centerY + dy * length / 2f
        val tailX = centerX - dx * length / 2f
        val tailY = centerY - dy * length / 2f
        val baseX = tipX - dx * head
        val baseY = tipY - dy * head
        val perpendicularX = -dy * head * 0.72f
        val perpendicularY = dx * head * 0.72f

        canvas.drawLine(tailX, tailY, tipX, tipY, cuePaint)
        canvas.drawLine(tipX, tipY, baseX + perpendicularX, baseY + perpendicularY, cuePaint)
        canvas.drawLine(tipX, tipY, baseX - perpendicularX, baseY - perpendicularY, cuePaint)
    }

    private fun drawBlinkCue(canvas: Canvas, centerX: Float, centerY: Float) {
        val eyeWidth = 20f * density
        val eyeHeight = 11f * density
        val gap = 3f * density
        canvas.drawOval(
            centerX - gap - eyeWidth,
            centerY - eyeHeight / 2f,
            centerX - gap,
            centerY + eyeHeight / 2f,
            cuePaint
        )
        canvas.drawOval(
            centerX + gap,
            centerY - eyeHeight / 2f,
            centerX + gap + eyeWidth,
            centerY + eyeHeight / 2f,
            cuePaint
        )
    }

    private fun drawInstructionPanel(canvas: Canvas, guide: RectF, accentColor: Int) {
        val lines = instruction.split("•", limit = 2).map { it.trim() }
        val panelWidth = width * 0.90f
        val panelHeight = (if (lines.size == 2) 66f else 52f) * density
        val panelCenterY = minOf(
            height - panelHeight / 2f - 10f * density,
            guide.bottom + panelHeight / 2f + 12f * density
        )
        val panel = RectF(
            (width - panelWidth) / 2f,
            panelCenterY - panelHeight / 2f,
            (width + panelWidth) / 2f,
            panelCenterY + panelHeight / 2f
        )

        instructionBorderPaint.color = if (livenessComplete) Color.parseColor("#4ADE80") else accentColor
        canvas.drawRoundRect(panel, 14f * density, 14f * density, instructionPanelPaint)
        canvas.drawRoundRect(panel, 14f * density, 14f * density, instructionBorderPaint)

        textPaint.textSize = 16f * scaledDensity
        val lineHeight = 23f * density
        val firstBaseline = panel.centerY() - ((lines.size - 1) * lineHeight / 2f) -
            (textPaint.ascent() + textPaint.descent()) / 2f
        lines.forEachIndexed { index, line ->
            fitTextToPanel(line, panel.width() - 24f * density)
            canvas.drawText(line, panel.centerX(), firstBaseline + index * lineHeight, textPaint)
        }
    }

    private fun fitTextToPanel(text: String, maximumWidth: Float) {
        textPaint.textSize = 16f * scaledDensity
        val minimumSize = 12f * scaledDensity
        while (textPaint.measureText(text) > maximumWidth && textPaint.textSize > minimumSize) {
            textPaint.textSize -= scaledDensity
        }
    }

}

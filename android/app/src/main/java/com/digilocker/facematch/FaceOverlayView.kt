package com.digilocker.facematch

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View

/**
 * Transparent overlay drawn on top of the CameraX PreviewView.
 *
 * State colours:
 *   NO FACE  — guide box RED  + "No face detected" warning
 *   BAD POSE — guide box RED  + face bbox RED (tilted / outside guide)
 *   GOOD     — guide box GREEN + face bbox GREEN
 *
 * Coordinate mapping:
 *   Analysis image is already upright (toBitmap() applies rotation).
 *   Front camera preview is mirrored on X, so X coords are flipped.
 */
class FaceOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    // -----------------------------------------------------------------------
    // State  (volatile — written on camera executor, read on UI thread)
    // -----------------------------------------------------------------------
    @Volatile private var faceRect:   RectF?  = null
    @Volatile private var isGoodPose: Boolean = false
    @Volatile private var hasAnyFace: Boolean = false
    @Volatile private var analysisW:  Int     = 1
    @Volatile private var analysisH:  Int     = 1

    // -----------------------------------------------------------------------
    // Dimensions
    // -----------------------------------------------------------------------
    private val dp = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity

    // -----------------------------------------------------------------------
    // Paints
    // -----------------------------------------------------------------------
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style       = Paint.Style.STROKE
        strokeWidth = 2f * dp
        pathEffect  = DashPathEffect(floatArrayOf(12f * dp, 6f * dp), 0f)
    }
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style       = Paint.Style.STROKE
        strokeWidth = 4f * dp
        strokeCap   = Paint.Cap.ROUND
        strokeJoin  = Paint.Join.ROUND
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize  = 13f * sp
        textAlign = Paint.Align.CENTER
        typeface  = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setShadowLayer(4f * dp, 0f, 2f * dp, Color.BLACK)
    }

    // -----------------------------------------------------------------------
    // Colours
    // -----------------------------------------------------------------------
    private val GREEN_BRIGHT = Color.parseColor("#4ADE80")
    private val GREEN_BOX    = Color.parseColor("#28A745")
    private val WHITE_BOX    = Color.parseColor("#FFFFFF")
    private val WHITE_DIM    = Color.parseColor("#CCFFFFFF")

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }

    // -----------------------------------------------------------------------
    // Public API
    // -----------------------------------------------------------------------

    fun update(
        rect:     RectF?,
        lm:       FloatArray?,   // kept for API compatibility, not drawn
        goodPose: Boolean,
        imgW:     Int,
        imgH:     Int
    ) {
        faceRect   = rect
        isGoodPose = goodPose
        hasAnyFace = rect != null
        analysisW  = imgW.coerceAtLeast(1)
        analysisH  = imgH.coerceAtLeast(1)
        postInvalidate()
    }

    fun reset() {
        faceRect   = null
        isGoodPose = false
        hasAnyFace = false
        postInvalidate()
    }

    // -----------------------------------------------------------------------
    // Drawing
    // -----------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val vw = width.toFloat()
        val vh = height.toFloat()
        if (vw == 0f || vh == 0f) return

        // Single centred guide box — 72% of view width
        val guideSize = vw * 0.72f
        val cx        = vw / 2f
        val cy        = vh * 0.43f
        val guide     = RectF(
            cx - guideSize / 2f, cy - guideSize / 2f,
            cx + guideSize / 2f, cy + guideSize / 2f
        )

        // Spatial overlap check using mapped face rect
        val mappedFace: RectF? = faceRect?.let { src ->
            val scX = vw / analysisW
            val scY = vh / analysisH
            RectF(
                vw - src.right * scX, src.top    * scY,
                vw - src.left  * scX, src.bottom * scY
            )
        }
        val isSpatiallyAligned: Boolean = mappedFace?.let { mf ->
            val overlapL    = maxOf(mf.left,   guide.left)
            val overlapT    = maxOf(mf.top,    guide.top)
            val overlapR    = minOf(mf.right,  guide.right)
            val overlapB    = minOf(mf.bottom, guide.bottom)
            val overlapArea = maxOf(0f, overlapR - overlapL) * maxOf(0f, overlapB - overlapT)
            val faceArea    = mf.width() * mf.height()
            faceArea > 0f && (overlapArea / faceArea) >= 0.75f && mf.width() >= guideSize * 0.35f
        } ?: false

        val isActuallyGood = hasAnyFace && isGoodPose && isSpatiallyAligned
        val boxColor = if (isActuallyGood) GREEN_BOX   else WHITE_BOX
        val txtColor = if (isActuallyGood) GREEN_BRIGHT else WHITE_DIM

        // ── Guide box (dashed outline) ────────────────────────────────────
        guidePaint.color = boxColor
        canvas.drawRect(guide, guidePaint)

        // ── Corner brackets ───────────────────────────────────────────────
        cornerPaint.color = boxColor
        drawCornerBrackets(canvas, guide, 22f * dp)

        // ── Hint text ─────────────────────────────────────────────────────
        val hint = if (isActuallyGood)
            "\u2705 Face detected \u2014 capture image"
        else
            "Align your face fully inside the box"
        hintPaint.color = txtColor
        canvas.drawText(hint, cx, guide.bottom + 30f * dp, hintPaint)
    }

    // -----------------------------------------------------------------------

    private fun drawCornerBrackets(canvas: Canvas, r: RectF, arm: Float) {
        val p = cornerPaint
        canvas.drawLine(r.left,         r.top + arm,    r.left,        r.top,          p)
        canvas.drawLine(r.left,         r.top,          r.left + arm,  r.top,          p)
        canvas.drawLine(r.right - arm,  r.top,          r.right,       r.top,          p)
        canvas.drawLine(r.right,        r.top,          r.right,       r.top + arm,    p)
        canvas.drawLine(r.left,         r.bottom - arm, r.left,        r.bottom,       p)
        canvas.drawLine(r.left,         r.bottom,       r.left + arm,  r.bottom,       p)
        canvas.drawLine(r.right - arm,  r.bottom,       r.right,       r.bottom,       p)
        canvas.drawLine(r.right,        r.bottom,       r.right,       r.bottom - arm, p)
    }
}

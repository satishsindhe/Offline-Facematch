package com.digilocker.facematch

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.PointF
import android.graphics.drawable.BitmapDrawable
import android.util.AttributeSet
import android.view.MotionEvent
import androidx.appcompat.widget.AppCompatImageView
import kotlin.math.sqrt

/**
 * An ImageView that supports:
 *  - Pinch-to-zoom  (up to 5× the fit scale)
 *  - Drag to pan    (clamped so the image never leaves the viewport)
 *  - [getVisibleBitmap] — crops and returns the region currently on screen,
 *    so face detection operates only on the visible area the user selected.
 */
class TouchImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : AppCompatImageView(context, attrs, defStyle) {

    private val drawMatrix = Matrix()
    private val savedMatrix = Matrix()

    private val startPoint = PointF()
    private val midPoint   = PointF()
    private var oldDist    = 1f

    private var touchMode  = NONE
    private var fitScale   = 1f          // scale when image just-fits the view
    private val maxScale   get() = fitScale * 5f

    companion object {
        private const val NONE = 0
        private const val DRAG = 1
        private const val ZOOM = 2
    }

    init {
        scaleType = ScaleType.MATRIX
    }

    // -----------------------------------------------------------------------
    // Public API
    // -----------------------------------------------------------------------

    /** Load [bitmap] and auto-fit it to fill the view (letterboxed). */
    fun setImageBitmapAndFit(bitmap: Bitmap) {
        setImageBitmap(bitmap)
        // post ensures the view has been measured before we fit
        post { fitImageToView() }
    }

    /**
     * Returns a Bitmap representing only the pixels currently visible inside
     * this view.  If the user has zoomed in, only the zoomed-in region is
     * returned — ideal for tight face detection + alignment.
     */
    fun getVisibleBitmap(): Bitmap? {
        val src = (drawable as? BitmapDrawable)?.bitmap ?: return null

        val vals = FloatArray(9)
        drawMatrix.getValues(vals)

        val scale = vals[Matrix.MSCALE_X]
        val tx    = vals[Matrix.MTRANS_X]
        val ty    = vals[Matrix.MTRANS_Y]

        // Convert view-space origin (0,0) → source bitmap coordinates
        val srcX = (-tx / scale).coerceIn(0f, src.width.toFloat())
        val srcY = (-ty / scale).coerceIn(0f, src.height.toFloat())
        val srcW = (width  / scale).coerceAtMost(src.width  - srcX)
        val srcH = (height / scale).coerceAtMost(src.height - srcY)

        if (srcW <= 0 || srcH <= 0) return src
        return Bitmap.createBitmap(src, srcX.toInt(), srcY.toInt(), srcW.toInt(), srcH.toInt())
    }

    // -----------------------------------------------------------------------
    // Fit on size change
    // -----------------------------------------------------------------------

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (drawable != null) fitImageToView()
    }

    private fun fitImageToView() {
        val d  = drawable ?: return
        val dw = d.intrinsicWidth.toFloat()
        val dh = d.intrinsicHeight.toFloat()
        val vw = width.toFloat()
        val vh = height.toFloat()
        if (vw == 0f || vh == 0f || dw == 0f || dh == 0f) return

        fitScale = minOf(vw / dw, vh / dh)
        val dx = (vw - dw * fitScale) / 2f
        val dy = (vh - dh * fitScale) / 2f

        drawMatrix.setScale(fitScale, fitScale)
        drawMatrix.postTranslate(dx, dy)
        imageMatrix = drawMatrix
    }

    // -----------------------------------------------------------------------
    // Touch handling
    // -----------------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (drawable == null) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                savedMatrix.set(drawMatrix)
                startPoint.set(event.x, event.y)
                touchMode = DRAG
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                oldDist = fingerSpacing(event)
                if (oldDist > 10f) {
                    savedMatrix.set(drawMatrix)
                    fingerMidPoint(midPoint, event)
                    touchMode = ZOOM
                }
            }
            MotionEvent.ACTION_MOVE -> {
                when (touchMode) {
                    DRAG -> {
                        drawMatrix.set(savedMatrix)
                        drawMatrix.postTranslate(
                            event.x - startPoint.x,
                            event.y - startPoint.y
                        )
                    }
                    ZOOM -> {
                        val newDist = fingerSpacing(event)
                        if (newDist > 10f) {
                            drawMatrix.set(savedMatrix)
                            val scaleFactor = newDist / oldDist
                            drawMatrix.postScale(scaleFactor, scaleFactor, midPoint.x, midPoint.y)
                        }
                    }
                }
                clampMatrix()
                imageMatrix = drawMatrix
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                touchMode = NONE
            }
        }
        return true
    }

    // -----------------------------------------------------------------------
    // Clamp — keep scale in [fitScale, maxScale] and image inside viewport
    // -----------------------------------------------------------------------

    private fun clampMatrix() {
        val d  = drawable ?: return
        val dw = d.intrinsicWidth.toFloat()
        val dh = d.intrinsicHeight.toFloat()
        val vw = width.toFloat()
        val vh = height.toFloat()

        val vals = FloatArray(9)
        drawMatrix.getValues(vals)

        var scale = vals[Matrix.MSCALE_X].coerceIn(fitScale, maxScale)
        var tx    = vals[Matrix.MTRANS_X]
        var ty    = vals[Matrix.MTRANS_Y]

        val scaledW = dw * scale
        val scaledH = dh * scale

        // Centre when smaller than viewport; clamp edges otherwise
        tx = if (scaledW <= vw) (vw - scaledW) / 2f else tx.coerceIn(vw - scaledW, 0f)
        ty = if (scaledH <= vh) (vh - scaledH) / 2f else ty.coerceIn(vh - scaledH, 0f)

        vals[Matrix.MSCALE_X] = scale
        vals[Matrix.MSCALE_Y] = scale
        vals[Matrix.MTRANS_X] = tx
        vals[Matrix.MTRANS_Y] = ty
        drawMatrix.setValues(vals)
    }

    // -----------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------

    private fun fingerSpacing(e: MotionEvent): Float {
        val dx = e.getX(0) - e.getX(1)
        val dy = e.getY(0) - e.getY(1)
        return sqrt(dx * dx + dy * dy)
    }

    private fun fingerMidPoint(p: PointF, e: MotionEvent) {
        p.x = (e.getX(0) + e.getX(1)) / 2f
        p.y = (e.getY(0) + e.getY(1)) / 2f
    }
}

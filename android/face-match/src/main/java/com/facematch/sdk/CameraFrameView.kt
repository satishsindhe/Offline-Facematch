package com.facematch.sdk

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Looper
import android.view.View
import kotlin.math.roundToInt

/**
 * Displays the upright frames used by face analysis.
 *
 * Some Android vendors fail to compose CameraX's PreviewView when it is nested
 * in a React Native scrolling/clipping container. Rendering the already-local
 * analysis frame keeps the preview visible without adding another camera feed.
 */
class CameraFrameView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var frame: Bitmap? = null

    fun update(bitmap: Bitmap) {
        runOnUiThread {
            val previous = frame
            frame = bitmap
            invalidate()
            if (previous !== bitmap && previous?.isRecycled == false) previous.recycle()
        }
    }

    fun clear() {
        runOnUiThread {
            val previous = frame
            frame = null
            invalidate()
            if (previous?.isRecycled == false) previous.recycle()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bitmap = frame ?: return
        if (bitmap.isRecycled || width <= 0 || height <= 0) return

        val source = centerCrop(bitmap.width, bitmap.height, width, height)
        val destination = RectF(0f, 0f, width.toFloat(), height.toFloat())

        // Match the usual front-camera preview rather than showing an
        // unexpectedly reversed image to the person completing liveness.
        canvas.save()
        canvas.scale(-1f, 1f, width / 2f, height / 2f)
        canvas.drawBitmap(bitmap, source, destination, paint)
        canvas.restore()
    }

    private fun centerCrop(sourceWidth: Int, sourceHeight: Int, targetWidth: Int, targetHeight: Int): Rect {
        val sourceAspect = sourceWidth.toFloat() / sourceHeight
        val targetAspect = targetWidth.toFloat() / targetHeight
        return if (sourceAspect > targetAspect) {
            val cropWidth = (sourceHeight * targetAspect).roundToInt().coerceAtMost(sourceWidth)
            val left = (sourceWidth - cropWidth) / 2
            Rect(left, 0, left + cropWidth, sourceHeight)
        } else {
            val cropHeight = (sourceWidth / targetAspect).roundToInt().coerceAtMost(sourceHeight)
            val top = (sourceHeight - cropHeight) / 2
            Rect(0, top, sourceWidth, top + cropHeight)
        }
    }

    private fun runOnUiThread(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else if (!post { action() }) action()
    }
}

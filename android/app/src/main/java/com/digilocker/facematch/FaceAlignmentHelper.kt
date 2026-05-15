package com.digilocker.facematch

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.sqrt

/**
 * Aligns a detected face to the InsightFace standard 112×112 crop using a
 * 5-point similarity transform (Umeyama algorithm).
 *
 * The reference landmarks match those used by the Python backend's buffalo_sc
 * model, so embeddings produced here are directly comparable to server-side ones.
 *
 * Landmark order: left_eye, right_eye, nose_tip, left_mouth_corner, right_mouth_corner
 */
object FaceAlignmentHelper {

    const val FACE_SIZE = 112

    /**
     * InsightFace reference 5-point positions for a 112×112 aligned crop.
     * Stored as [x0,y0, x1,y1, …] flat array.
     */
    private val REFERENCE_LANDMARKS = floatArrayOf(
        38.2946f, 51.6963f,  // left  eye
        73.5318f, 51.5014f,  // right eye
        56.0252f, 71.7366f,  // nose  tip
        41.5493f, 92.3655f,  // left  mouth corner
        70.7299f, 92.2041f   // right mouth corner
    )

    /**
     * Tightly crops the face region from [bitmap] using [face]'s bounding box
     * plus a [marginFraction] margin on each side (default 30%).
     *
     * Why crop first?
     *   Giving the Umeyama transform a tight face region rather than the whole
     *   image avoids floating-point precision loss and guarantees the 112×112
     *   output is filled by the face, not by surrounding background.
     *
     * @return Pair of (cropped bitmap, landmarks translated into cropped coords)
     */
    fun cropFaceRegion(
        bitmap: Bitmap,
        face: DetectedFace,
        marginFraction: Float = 0.30f
    ): Pair<Bitmap, FloatArray> {
        val bw = face.boundingBox.width()
        val bh = face.boundingBox.height()
        val mx = bw * marginFraction
        val my = bh * marginFraction

        val x0 = (face.boundingBox.left   - mx).coerceAtLeast(0f).toInt()
        val y0 = (face.boundingBox.top    - my).coerceAtLeast(0f).toInt()
        val x1 = (face.boundingBox.right  + mx).coerceAtMost(bitmap.width.toFloat()).toInt()
        val y1 = (face.boundingBox.bottom + my).coerceAtMost(bitmap.height.toFloat()).toInt()

        val cropW = (x1 - x0).coerceAtLeast(1)
        val cropH = (y1 - y0).coerceAtLeast(1)

        val cropped = Bitmap.createBitmap(bitmap, x0, y0, cropW, cropH)

        // Translate landmark coordinates into the cropped image's coordinate space
        val adjustedLandmarks = face.landmarks.copyOf()
        for (i in adjustedLandmarks.indices) {
            adjustedLandmarks[i] -= if (i % 2 == 0) x0.toFloat() else y0.toFloat()
        }

        return Pair(cropped, adjustedLandmarks)
    }

    /**
     * Warp [bitmap] so that [srcLandmarks] (flat x,y pairs in bitmap pixel space)
     * align to the reference 112×112 positions.
     *
     * @param bitmap       Full-resolution source image (BGR/ARGB does not matter here;
     *                     colour conversion to RGB is done in FaceEmbeddingHelper).
     * @param srcLandmarks Flat float array [lx,ly, rx,ry, nx,ny, lmx,lmy, rmx,rmy]
     *                     in bitmap pixel coordinates.
     * @return             ARGB_8888 bitmap of size 112×112.
     */
    fun alignFace(bitmap: Bitmap, srcLandmarks: FloatArray): Bitmap {
        require(srcLandmarks.size == 10) { "Need 5 landmarks (10 floats), got ${srcLandmarks.size}" }
        val matrix = estimateSimilarityTransform(srcLandmarks, REFERENCE_LANDMARKS)
        val output = Bitmap.createBitmap(FACE_SIZE, FACE_SIZE, Bitmap.Config.ARGB_8888)
        // Use bilinear filtering for a smoother, higher-quality warped crop
        val paint = Paint().also {
            it.isFilterBitmap = true
            it.isAntiAlias    = true
        }
        Canvas(output).drawBitmap(bitmap, matrix, paint)
        return output
    }

    // -----------------------------------------------------------------------
    // Umeyama similarity-transform estimation
    // -----------------------------------------------------------------------
    // For 2D correspondences the optimal similarity transform (rotation, uniform
    // scale, translation — no reflection) has a closed-form solution:
    //
    //   a = Σ(sx·dx + sy·dy) / Σ(sx²+sy²)
    //   b = Σ(sx·dy − sy·dx) / Σ(sx²+sy²)
    //
    // where (sx,sy) = src point − src centroid, (dx,dy) = dst point − dst centroid.
    //
    // The resulting 2×3 affine matrix is:  [ a −b tx ]
    //                                       [ b  a ty ]
    //
    // which encodes:  scale = √(a²+b²),  angle = atan2(b,a)
    // -----------------------------------------------------------------------

    private fun estimateSimilarityTransform(src: FloatArray, dst: FloatArray): Matrix {
        val n = src.size / 2

        var srcMx = 0.0; var srcMy = 0.0
        var dstMx = 0.0; var dstMy = 0.0
        for (i in 0 until n) {
            srcMx += src[2 * i];  srcMy += src[2 * i + 1]
            dstMx += dst[2 * i];  dstMy += dst[2 * i + 1]
        }
        srcMx /= n; srcMy /= n; dstMx /= n; dstMy /= n

        var a = 0.0; var b = 0.0; var srcVar = 0.0
        for (i in 0 until n) {
            val sx = src[2 * i] - srcMx;  val sy = src[2 * i + 1] - srcMy
            val dx = dst[2 * i] - dstMx;  val dy = dst[2 * i + 1] - dstMy
            a += sx * dx + sy * dy
            b += sx * dy - sy * dx
            srcVar += sx * sx + sy * sy
        }

        // Degenerate case: all source points are identical
        if (srcVar < 1e-10) return Matrix()

        a /= srcVar; b /= srcVar

        val tx = dstMx - a * srcMx + b * srcMy
        val ty = dstMy - b * srcMx - a * srcMy

        // Android Matrix is row-major 3×3.  Index mapping:
        //   MSCALE_X=0  MSKEW_X=1  MTRANS_X=2
        //   MSKEW_Y=3   MSCALE_Y=4  MTRANS_Y=5
        //   MPERSP_0=6  MPERSP_1=7  MPERSP_2=8
        return Matrix().also { m ->
            m.setValues(
                floatArrayOf(
                    a.toFloat(),  (-b).toFloat(), tx.toFloat(),
                    b.toFloat(),   a.toFloat(),   ty.toFloat(),
                    0f,            0f,             1f
                )
            )
        }
    }
}

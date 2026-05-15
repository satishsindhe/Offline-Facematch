package com.digilocker.facematch

import android.graphics.Bitmap
import android.graphics.RectF
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Detected face with 5-point landmarks in source-image pixel coordinates.
 *
 * Landmark order matches InsightFace convention:
 *   left_eye, right_eye, nose_tip, left_mouth, right_mouth
 *
 * @param landmarks     Flat [x0,y0, x1,y1, …] array (10 floats).
 * @param boundingBox   Axis-aligned bounding box in source-image pixels.
 * @param hasFullSet    True when all 5 ML Kit landmarks were present;
 *                      False means some positions were estimated from the bbox.
 */
data class DetectedFace(
    val landmarks: FloatArray,
    val boundingBox: RectF,
    val hasFullSet: Boolean
) {
    val bboxArea: Float get() = boundingBox.width() * boundingBox.height()

    /** Minimum side length in pixels — faces smaller than 80px produce poor embeddings. */
    val minSide: Float get() = minOf(boundingBox.width(), boundingBox.height())

    override fun equals(other: Any?) = other is DetectedFace &&
            landmarks.contentEquals(other.landmarks) && boundingBox == other.boundingBox

    override fun hashCode() = 31 * landmarks.contentHashCode() + boundingBox.hashCode()
}

/**
 * Wraps ML Kit Face Detection as a Kotlin suspend function.
 *
 * Uses PERFORMANCE_MODE_ACCURATE with all landmarks enabled so we always
 * obtain the 5 points needed for InsightFace-style alignment.
 *
 * The model runs entirely on-device via Google Play Services — no network
 * calls are made.
 */
class FaceDetectionHelper {

    companion object {
        /** Reject faces smaller than this — 50px is the practical minimum for
         *  MobileFaceNet to produce a useful embedding.  ID document photos
         *  often have faces occupying only a small portion of the image. */
        private const val MIN_FACE_PX = 50f

        /** Upscale images whose longest side is smaller than this before
         *  detection — ensures tiny faces in ID/passport photos are found. */
        private const val DETECT_MIN_SIDE = 480

        /** Downscale images whose longest side exceeds this — avoids wasted
         *  computation and OOM on very large photos. */
        private const val DETECT_MAX_SIDE = 1920

        /**
         * Resize [bitmap] so its longest side falls within
         * [DETECT_MIN_SIDE]..[DETECT_MAX_SIDE].  Returns the original
         * bitmap unchanged when already in range.
         */
        fun prepareForDetection(bitmap: Bitmap): Bitmap {
            val longest = maxOf(bitmap.width, bitmap.height)
            val scale = when {
                longest < DETECT_MIN_SIDE -> DETECT_MIN_SIDE.toFloat() / longest
                longest > DETECT_MAX_SIDE -> DETECT_MAX_SIDE.toFloat() / longest
                else                      -> return bitmap
            }
            val nw = maxOf(1, (bitmap.width  * scale).toInt())
            val nh = maxOf(1, (bitmap.height * scale).toInt())
            return Bitmap.createScaledBitmap(bitmap, nw, nh, true)
        }
    }

    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setMinFaceSize(0.05f)   // 5% — handles faces in ID/passport documents
            .build()
    )

    /**
     * Detect all faces in [bitmap] and return them sorted largest-first.
     * Each [DetectedFace] carries 5-point landmarks suitable for alignment.
     *
     * The bitmap is first resized to the optimal detection range
     * [DETECT_MIN_SIDE, DETECT_MAX_SIDE] so that faces in tiny ID photos
     * are reliably found without sacrificing performance on large images.
     *
     * Returns an empty list when no face is found.
     */
    suspend fun detectFaces(bitmap: Bitmap): List<DetectedFace> {
        val prepared = prepareForDetection(bitmap)
        // Scale factor to map detected landmarks/boxes back to original coordinates
        val scaleX = bitmap.width.toFloat()  / prepared.width.toFloat()
        val scaleY = bitmap.height.toFloat() / prepared.height.toFloat()

        return suspendCancellableCoroutine { cont ->
            val image = InputImage.fromBitmap(prepared, 0)
            detector.process(image)
                .addOnSuccessListener { faces ->
                    val result = faces
                        .map { it.toDetectedFace(scaleX, scaleY) }
                        .filter { it.minSide >= MIN_FACE_PX }
                        .sortedByDescending { it.bboxArea }
                    cont.resume(result)
                }
                .addOnFailureListener { e ->
                    cont.resumeWithException(e)
                }
        }
    }

    /** Release detector resources. Call from Activity.onDestroy(). */
    fun close() = detector.close()

    // -----------------------------------------------------------------------
    // ML Kit Face → DetectedFace
    // -----------------------------------------------------------------------

    private fun Face.toDetectedFace(scaleX: Float = 1f, scaleY: Float = 1f): DetectedFace {
        // Attempt to read all 5 ML Kit landmarks
        val leftEye   = getLandmark(FaceLandmark.LEFT_EYE)?.position
        val rightEye  = getLandmark(FaceLandmark.RIGHT_EYE)?.position
        val noseTip   = getLandmark(FaceLandmark.NOSE_BASE)?.position
        val leftMouth = getLandmark(FaceLandmark.MOUTH_LEFT)?.position
        val rightMouth= getLandmark(FaceLandmark.MOUTH_RIGHT)?.position

        val hasAll = leftEye != null && rightEye != null && noseTip != null &&
                leftMouth != null && rightMouth != null

        // Fall back to geometric estimates from the bounding box when a
        // landmark is missing (rare but can happen with partially occluded faces).
        val cx = boundingBox.exactCenterX()
        val cy = boundingBox.exactCenterY()
        val w  = boundingBox.width()
        val h  = boundingBox.height()

        val lx  = leftEye?.x   ?: (cx - w * 0.15f)
        val ly  = leftEye?.y   ?: (cy - h * 0.10f)
        val rx  = rightEye?.x  ?: (cx + w * 0.15f)
        val ry  = rightEye?.y  ?: (cy - h * 0.10f)
        val nx  = noseTip?.x   ?: cx
        val ny  = noseTip?.y   ?: cy
        val lmx = leftMouth?.x ?: (cx - w * 0.10f)
        val lmy = leftMouth?.y ?: (cy + h * 0.20f)
        val rmx = rightMouth?.x?: (cx + w * 0.10f)
        val rmy = rightMouth?.y?: (cy + h * 0.20f)

        // Scale all coordinates back to original (pre-resize) bitmap space
        return DetectedFace(
            landmarks    = floatArrayOf(
                lx * scaleX, ly * scaleY,
                rx * scaleX, ry * scaleY,
                nx * scaleX, ny * scaleY,
                lmx * scaleX, lmy * scaleY,
                rmx * scaleX, rmy * scaleY
            ),
            boundingBox  = RectF(
                boundingBox.left   * scaleX,
                boundingBox.top    * scaleY,
                boundingBox.right  * scaleX,
                boundingBox.bottom * scaleY
            ),
            hasFullSet   = hasAll
        )
    }
}

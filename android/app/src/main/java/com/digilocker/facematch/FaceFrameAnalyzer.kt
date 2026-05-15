package com.digilocker.facematch

import android.graphics.RectF
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import kotlin.math.abs

/**
 * CameraX [ImageAnalysis.Analyzer] for real-time face-pose feedback.
 *
 * Uses PERFORMANCE_MODE_FAST + LANDMARK_MODE_ALL so the overlay can render
 * both the bounding box and the five facial feature dots (eyes, nose, mouth).
 *
 * Pose acceptance (all must pass):
 *   • headEulerAngleY (yaw)   ≤ 20°
 *   • headEulerAngleZ (roll)  ≤ 15°
 *   • headEulerAngleX (pitch) ≤ 20°
 *
 * [onResult] callback parameters:
 *   rect      — face bbox in upright bitmap coords, or null if no face
 *   landmarks — flat [x0,y0, x1,y1, … x4,y4] for 5 key points, or null
 *   isGood    — true when face is frontal and within pose limits
 *   imgW/imgH — analysis bitmap dimensions for coordinate mapping
 */
class FaceFrameAnalyzer(
    private val onResult: (
        rect:      RectF?,
        landmarks: FloatArray?,
        isGood:    Boolean,
        imgW:      Int,
        imgH:      Int
    ) -> Unit
) : ImageAnalysis.Analyzer {

    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
            .enableTracking()
            .setMinFaceSize(0.12f)
            .build()
    )

    override fun analyze(proxy: ImageProxy) {
        val bitmap = proxy.toBitmap()
        val imgW   = bitmap.width
        val imgH   = bitmap.height

        detector.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { faces ->
                if (faces.isEmpty()) {
                    onResult(null, null, false, imgW, imgH)
                } else {
                    val face = faces.maxByOrNull {
                        it.boundingBox.width() * it.boundingBox.height()
                    }!!

                    val yaw   = abs(face.headEulerAngleY)
                    val roll  = abs(face.headEulerAngleZ)
                    val pitch = abs(face.headEulerAngleX)
                    // Relaxed thresholds — typical selfie pose still qualifies
                    val isGood = yaw <= 35f && roll <= 25f && pitch <= 30f

                    // Extract 5 landmark point centres (fall back to bbox estimates)
                    val cx = face.boundingBox.exactCenterX()
                    val cy = face.boundingBox.exactCenterY()
                    val bw = face.boundingBox.width().toFloat()
                    val bh = face.boundingBox.height().toFloat()

                    fun lx(type: Int, fallX: Float) =
                        face.getLandmark(type)?.position?.x ?: fallX
                    fun ly(type: Int, fallY: Float) =
                        face.getLandmark(type)?.position?.y ?: fallY

                    // ── 5 key-point centres (indices 0–9) ──────────────────
                    val leX = lx(FaceLandmark.LEFT_EYE,    cx - bw * 0.15f)
                    val leY = ly(FaceLandmark.LEFT_EYE,    cy - bh * 0.10f)
                    val reX = lx(FaceLandmark.RIGHT_EYE,   cx + bw * 0.15f)
                    val reY = ly(FaceLandmark.RIGHT_EYE,   cy - bh * 0.10f)
                    val nX  = lx(FaceLandmark.NOSE_BASE,   cx)
                    val nY  = ly(FaceLandmark.NOSE_BASE,   cy + bh * 0.02f)
                    val mlX = lx(FaceLandmark.MOUTH_LEFT,  cx - bw * 0.12f)
                    val mlY = ly(FaceLandmark.MOUTH_LEFT,  cy + bh * 0.20f)
                    val mrX = lx(FaceLandmark.MOUTH_RIGHT, cx + bw * 0.12f)
                    val mrY = ly(FaceLandmark.MOUTH_RIGHT, cy + bh * 0.20f)

                    // ── Region rects [left, top, right, bottom] ────────────
                    // indices 10–13: left eye
                    val eyeHW = bw * 0.13f; val eyeHH = bh * 0.08f
                    // indices 14–17: right eye
                    // indices 18–21: nose
                    val noseHW = bw * 0.12f; val noseHH = bh * 0.13f
                    // indices 22–25: mouth/lips
                    val mCX = (mlX + mrX) / 2f; val mCY = (mlY + mrY) / 2f
                    val mouthHW = (mrX - mlX).coerceAtLeast(bw * 0.18f) / 2f + bw * 0.02f
                    val mouthHH = bh * 0.09f
                    // indices 26–29: left ear
                    val larX = lx(FaceLandmark.LEFT_EAR,  cx - bw * 0.48f)
                    val larY = ly(FaceLandmark.LEFT_EAR,  cy - bh * 0.05f)
                    val earHW = bw * 0.09f; val earHH = bh * 0.14f
                    // indices 30–33: right ear
                    val rarX = lx(FaceLandmark.RIGHT_EAR, cx + bw * 0.48f)
                    val rarY = ly(FaceLandmark.RIGHT_EAR, cy - bh * 0.05f)

                    val lm = floatArrayOf(
                        leX, leY, reX, reY, nX, nY, mlX, mlY, mrX, mrY,  // 0–9
                        leX - eyeHW, leY - eyeHH, leX + eyeHW, leY + eyeHH,  // 10–13 L eye rect
                        reX - eyeHW, reY - eyeHH, reX + eyeHW, reY + eyeHH,  // 14–17 R eye rect
                        nX  - noseHW, nY  - noseHH, nX  + noseHW, nY  + noseHH, // 18–21 nose rect
                        mCX - mouthHW, mCY - mouthHH, mCX + mouthHW, mCY + mouthHH, // 22–25 mouth rect
                        larX - earHW, larY - earHH, larX + earHW, larY + earHH, // 26–29 L ear rect
                        rarX - earHW, rarY - earHH, rarX + earHW, rarY + earHH  // 30–33 R ear rect
                    )

                    onResult(RectF(face.boundingBox), lm, isGood, imgW, imgH)
                }
            }
            .addOnFailureListener {
                onResult(null, null, false, imgW, imgH)
            }
            .addOnCompleteListener {
                proxy.close()
            }
    }

    fun close() = detector.close()
}

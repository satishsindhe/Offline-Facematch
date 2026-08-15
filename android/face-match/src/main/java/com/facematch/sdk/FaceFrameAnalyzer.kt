package com.facematch.sdk

import android.graphics.RectF
import android.graphics.Bitmap
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import kotlin.math.abs

/** A single, upright camera-frame result used by guidance and liveness. */
data class FaceFrameResult(
    val rect: RectF?,
    val landmarks: FloatArray?,
    val imageWidth: Int,
    val imageHeight: Int,
    val yaw: Float = 0f,
    val pitch: Float = 0f,
    val roll: Float = 0f,
    val leftEyeOpenProbability: Float? = null,
    val rightEyeOpenProbability: Float? = null,
    val antiSpoof: AntiSpoofResult? = null,
    val faceCount: Int = if (rect == null) 0 else 1
) {
    val hasFace: Boolean get() = rect != null
    val hasMultipleFaces: Boolean get() = faceCount > 1
    val isGoodPose: Boolean
        get() = hasFace && abs(yaw) <= 12f && abs(roll) <= 15f && abs(pitch) <= 12f

    val isPositioned: Boolean
        get() {
            val box = rect ?: return false
            if (imageWidth <= 0 || imageHeight <= 0) return false
            val centerX = box.centerX() / imageWidth
            val centerY = box.centerY() / imageHeight
            val widthRatio = box.width() / imageWidth
            return centerX in 0.25f..0.75f &&
                centerY in 0.20f..0.72f &&
                widthRatio in 0.20f..0.72f
        }
}

/** CameraX analyzer backed by the bundled, on-device ML Kit face detector. */
class FaceFrameAnalyzer(
    private val onResult: (FaceFrameResult) -> Unit,
    private val onPreviewFrame: (Bitmap) -> Unit,
    private val classifyAntiSpoof: (Bitmap, RectF, Float) -> AntiSpoofResult
) : ImageAnalysis.Analyzer {

    @Volatile
    private var antiSpoofThreshold = AntiSpoofHelper.DEFAULT_THRESHOLD

    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .enableTracking()
            .setMinFaceSize(0.12f)
            .build()
    )

    override fun analyze(proxy: ImageProxy) {
        val bitmap = try {
            BitmapUtils.rotateDegrees(proxy.toBitmap(), proxy.imageInfo.rotationDegrees)
        } catch (_: Throwable) {
            proxy.close()
            return
        }
        val imageWidth = bitmap.width
        val imageHeight = bitmap.height

        detector.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { faces ->
                val significantFaces = FaceCandidateFilter.significant(
                    faces,
                    bounds = { RectF(it.boundingBox) },
                    hasFullLandmarks = { it.hasRequiredLandmarks() }
                )
                val face = significantFaces.firstOrNull()
                val faceCount = significantFaces.size
                val frame = face?.toFrameResult(imageWidth, imageHeight, faceCount)
                    ?: FaceFrameResult(null, null, imageWidth, imageHeight)
                // Passive anti-spoofing is deliberately evaluated after ML Kit
                // face detection and before the active-liveness state machine.
                // More than one face fails closed before any identity inference.
                onResult(if (face == null || faceCount != 1) frame else frame.copy(
                    antiSpoof = classifyAntiSpoof(
                        bitmap,
                        RectF(face.boundingBox),
                        antiSpoofThreshold
                    )
                ))
            }
            .addOnFailureListener {
                onResult(FaceFrameResult(null, null, imageWidth, imageHeight))
            }
            .addOnCompleteListener {
                // ML Kit has finished reading this bitmap. Transfer ownership
                // to the preview renderer, which recycles it when replaced.
                try {
                    onPreviewFrame(bitmap)
                } catch (_: Throwable) {
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
                proxy.close()
            }
    }

    fun setAntiSpoofThreshold(value: Float) {
        antiSpoofThreshold = AntiSpoofHelper.sanitizeThreshold(value)
    }

    private fun Face.hasRequiredLandmarks(): Boolean =
        getLandmark(FaceLandmark.LEFT_EYE) != null &&
            getLandmark(FaceLandmark.RIGHT_EYE) != null &&
            getLandmark(FaceLandmark.NOSE_BASE) != null &&
            getLandmark(FaceLandmark.MOUTH_LEFT) != null &&
            getLandmark(FaceLandmark.MOUTH_RIGHT) != null

    private fun Face.toFrameResult(
        imageWidth: Int,
        imageHeight: Int,
        detectedFaceCount: Int
    ): FaceFrameResult {
        val cx = boundingBox.exactCenterX()
        val cy = boundingBox.exactCenterY()
        val width = boundingBox.width().toFloat()
        val height = boundingBox.height().toFloat()

        fun x(type: Int, fallback: Float) = getLandmark(type)?.position?.x ?: fallback
        fun y(type: Int, fallback: Float) = getLandmark(type)?.position?.y ?: fallback

        val leftEyeX = x(FaceLandmark.LEFT_EYE, cx - width * 0.15f)
        val leftEyeY = y(FaceLandmark.LEFT_EYE, cy - height * 0.10f)
        val rightEyeX = x(FaceLandmark.RIGHT_EYE, cx + width * 0.15f)
        val rightEyeY = y(FaceLandmark.RIGHT_EYE, cy - height * 0.10f)
        val noseX = x(FaceLandmark.NOSE_BASE, cx)
        val noseY = y(FaceLandmark.NOSE_BASE, cy + height * 0.02f)
        val mouthLeftX = x(FaceLandmark.MOUTH_LEFT, cx - width * 0.12f)
        val mouthLeftY = y(FaceLandmark.MOUTH_LEFT, cy + height * 0.20f)
        val mouthRightX = x(FaceLandmark.MOUTH_RIGHT, cx + width * 0.12f)
        val mouthRightY = y(FaceLandmark.MOUTH_RIGHT, cy + height * 0.20f)

        return FaceFrameResult(
            rect = RectF(boundingBox),
            landmarks = floatArrayOf(
                leftEyeX, leftEyeY,
                rightEyeX, rightEyeY,
                noseX, noseY,
                mouthLeftX, mouthLeftY,
                mouthRightX, mouthRightY
            ),
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            yaw = headEulerAngleY,
            pitch = headEulerAngleX,
            roll = headEulerAngleZ,
            leftEyeOpenProbability = leftEyeOpenProbability,
            rightEyeOpenProbability = rightEyeOpenProbability,
            faceCount = detectedFaceCount
        )
    }

    fun close() = detector.close()
}

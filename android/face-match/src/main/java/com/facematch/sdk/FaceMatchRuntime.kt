package com.facematch.sdk

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class FaceExtraction(val embedding: FloatArray, val faceCount: Int)

class FaceMatchException(val errorCode: String, message: String, cause: Throwable? = null) :
    Exception(message, cause)

/** Shared application-lifetime inference engine used by both the module and camera view. */
class FaceMatchEngine(context: Context) {
    private val detector = FaceDetectionHelper()
    private val embedder = FaceEmbeddingHelper(context.applicationContext)
    private val antiSpoof = AntiSpoofHelper(context.applicationContext)
    private val inferenceMutex = Mutex()

    val isReady: Boolean get() = antiSpoof.isReady

    fun classifyAntiSpoof(
        bitmap: Bitmap,
        faceBounds: RectF,
        threshold: Float
    ): AntiSpoofResult = antiSpoof.classify(bitmap, faceBounds, threshold)

    suspend fun detect(bitmap: Bitmap): List<DetectedFace> = inferenceMutex.withLock {
        significantFaces(detector.detectFaces(bitmap))
    }

    suspend fun extract(bitmap: Bitmap): FaceExtraction = inferenceMutex.withLock {
        val faces = significantFaces(detector.detectFaces(bitmap))
        extractDetectedFace(bitmap, faces, isReference = false)
    }

    /** Enhanced template path for old, printed or scanned identity photos. */
    suspend fun extractReference(bitmap: Bitmap): FaceExtraction = inferenceMutex.withLock {
        val faces = significantFaces(detector.detectFaces(bitmap))
        extractDetectedFace(bitmap, faces, isReference = true)
    }

    /** Apply the same face-selection policy to uploads and camera captures. */
    private fun significantFaces(detected: List<DetectedFace>): List<DetectedFace> =
        FaceCandidateFilter.significant(
            detected,
            bounds = DetectedFace::boundingBox,
            hasFullLandmarks = DetectedFace::hasFullSet
        )

    /** Fail-closed extraction path for live selfies and face comparison. */
    suspend fun extractLive(
        bitmap: Bitmap,
        threshold: Float = AntiSpoofHelper.DEFAULT_THRESHOLD
    ): FaceExtraction = inferenceMutex.withLock {
        val faces = significantFaces(detector.detectFaces(bitmap))
        if (faces.isEmpty()) {
            throw FaceMatchException("E_NO_FACE", "No face detected in the image")
        }
        if (faces.size > 1) {
            throw FaceMatchException(
                "E_MULTIPLE_FACES",
                "Multiple faces detected. Only one person is allowed"
            )
        }
        val passiveResult = antiSpoof.classify(bitmap, faces.first().boundingBox, threshold)
        when (passiveResult.status) {
            AntiSpoofStatus.REAL -> Unit
            AntiSpoofStatus.SPOOF -> throw FaceMatchException(
                "E_ANTI_SPOOF",
                "We could not confirm a live face. Please try again in clear, even lighting."
            )
            AntiSpoofStatus.ERROR -> throw FaceMatchException(
                "E_ANTI_SPOOF_MODEL",
                passiveResult.errorMessage ?: "Passive anti-spoofing is unavailable"
            )
        }
        extractDetectedFace(bitmap, faces, isReference = false)
    }

    private fun extractDetectedFace(
        bitmap: Bitmap,
        faces: List<DetectedFace>,
        isReference: Boolean
    ): FaceExtraction {
        if (faces.isEmpty()) {
            throw FaceMatchException("E_NO_FACE", "No face detected in the image")
        }
        if (faces.size > 1) {
            throw FaceMatchException(
                "E_MULTIPLE_FACES",
                "Multiple faces detected. Choose an image containing one person."
            )
        }
        val (cropped, landmarks) = FaceAlignmentHelper.cropFaceRegion(bitmap, faces.first())
        val aligned = try {
            FaceAlignmentHelper.alignFace(cropped, landmarks)
        } finally {
            if (cropped !== bitmap && !cropped.isRecycled) cropped.recycle()
        }
        return try {
            val embedding = if (isReference) {
                embedder.getReferenceEmbedding(aligned)
            } else {
                embedder.getEmbedding(aligned)
            }
                ?: throw FaceMatchException("E_EMBEDDING", "Could not generate a face embedding")
            FaceExtraction(embedding, faces.size)
        } finally {
            if (!aligned.isRecycled) aligned.recycle()
        }
    }

    suspend fun compare(
        reference: Bitmap,
        selfie: Bitmap,
        antiSpoofThreshold: Float = AntiSpoofHelper.DEFAULT_THRESHOLD
    ): FaceMatcherHelper.MatchResult {
        val referenceEmbedding = extractReference(reference).embedding
        val selfieEmbedding = extractLive(selfie, antiSpoofThreshold).embedding
        return FaceMatcherHelper.compare(referenceEmbedding, selfieEmbedding)
    }

}

object FaceMatchRuntime {
    @Volatile private var instance: FaceMatchEngine? = null

    fun get(context: Context): FaceMatchEngine {
        instance?.let { return it }
        return synchronized(this) {
            instance ?: FaceMatchEngine(context.applicationContext).also { instance = it }
        }
    }

    fun isReady(context: Context): Boolean = runCatching { get(context).isReady }.getOrDefault(false)
}

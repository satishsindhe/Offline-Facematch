package com.facematch.sdk

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class FaceExtraction(val embedding: FloatArray, val faceCount: Int)

class FaceMatchException(val errorCode: String, message: String, cause: Throwable? = null) :
    Exception(message, cause)

/** Shared application-lifetime inference engine used by both the module and camera view. */
class FaceMatchEngine(context: Context) {
    private val detector = FaceDetectionHelper()
    private val embedder = FaceEmbeddingHelper(context.applicationContext)
    private val inferenceMutex = Mutex()

    suspend fun detect(bitmap: Bitmap): List<DetectedFace> = inferenceMutex.withLock {
        detector.detectFaces(bitmap)
    }

    suspend fun extract(bitmap: Bitmap): FaceExtraction = inferenceMutex.withLock {
        val faces = detector.detectFaces(bitmap)
        if (faces.isEmpty()) {
            throw FaceMatchException("E_NO_FACE", "No face detected in the image")
        }
        val (cropped, landmarks) = FaceAlignmentHelper.cropFaceRegion(bitmap, faces.first())
        val aligned = try {
            FaceAlignmentHelper.alignFace(cropped, landmarks)
        } finally {
            if (cropped !== bitmap && !cropped.isRecycled) cropped.recycle()
        }
        try {
            val embedding = embedder.getEmbedding(aligned)
                ?: throw FaceMatchException("E_EMBEDDING", "Could not generate a face embedding")
            FaceExtraction(embedding, faces.size)
        } finally {
            if (!aligned.isRecycled) aligned.recycle()
        }
    }

    suspend fun compare(reference: Bitmap, selfie: Bitmap): FaceMatcherHelper.MatchResult {
        val referenceEmbedding = extract(reference).embedding
        val selfieEmbedding = extract(selfie).embedding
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

    fun isReady(context: Context): Boolean = runCatching { get(context) }.isSuccess
}

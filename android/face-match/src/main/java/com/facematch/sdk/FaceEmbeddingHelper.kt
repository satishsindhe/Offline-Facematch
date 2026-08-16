package com.facematch.sdk

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import java.io.Closeable
import java.nio.FloatBuffer
import kotlin.math.sqrt

/**
 * Offline 512-dimensional MobileFaceNet/ArcFace embedding inference.
 *
 * Input images are already aligned to the InsightFace 112x112 template. The
 * model receives natural RGB normalised by `(pixel - 127.5) / 128`, matching
 * its standard training and export preprocessing.
 */
class FaceEmbeddingHelper(context: Context) : Closeable {
    companion object {
        private const val MODEL_FILE = "w600k_mbf.onnx"
        private const val INPUT_SIZE = FaceAlignmentHelper.FACE_SIZE
        private const val MEAN = 127.5f
        private const val STD = 128.0f
    }

    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession

    init {
        require(context.assets.list("")?.contains(MODEL_FILE) == true) {
            "Model not found in assets. Copy $MODEL_FILE to app/src/main/assets and rebuild."
        }
        val modelBytes = context.assets.open(MODEL_FILE).use { it.readBytes() }
        session = env.createSession(modelBytes, OrtSession.SessionOptions())
    }

    /**
     * Produces one L2-normalised identity embedding. Normal and mirrored
     * inference results are fused to reduce sensitivity to minor pose,
     * illumination and landmark differences between reference and live images.
     */
    fun getEmbedding(face: Bitmap): FloatArray? {
        return getAugmentedEmbedding(face, includeDocumentNormalization = false)
    }

    /**
     * Produces a reference template that is less sensitive to faded prints,
     * scanner contrast and colour ageing in identity-document photographs.
     * The ordinary and gently tone-normalised templates are fused on the unit
     * hypersphere; neither template can independently force a match.
     */
    fun getReferenceEmbedding(face: Bitmap): FloatArray? {
        return getAugmentedEmbedding(face, includeDocumentNormalization = true)
    }

    private fun getAugmentedEmbedding(
        face: Bitmap,
        includeDocumentNormalization: Boolean
    ): FloatArray? {
        val primary = runEmbedding(face) ?: return null
        val embeddings = mutableListOf(primary)
        flippedEmbedding(face)?.let(embeddings::add)

        if (includeDocumentNormalization) {
            val normalised = normalizeDocumentTone(face)
            try {
                runEmbedding(normalised)?.let(embeddings::add)
                flippedEmbedding(normalised)?.let(embeddings::add)
            } finally {
                if (normalised !== face && !normalised.isRecycled) normalised.recycle()
            }
        }

        return fuse(embeddings) ?: primary
    }

    private fun flippedEmbedding(face: Bitmap): FloatArray? {
        // Horizontal-flip test-time augmentation is standard for ArcFace.
        val matrix = Matrix().apply { preScale(-1f, 1f) }
        val mirrored = Bitmap.createBitmap(
            face,
            0,
            0,
            face.width,
            face.height,
            matrix,
            true
        )
        return try {
            runEmbedding(mirrored)
        } finally {
            if (mirrored !== face && !mirrored.isRecycled) mirrored.recycle()
        }
    }

    private fun fuse(embeddings: List<FloatArray>): FloatArray? {
        if (embeddings.isEmpty()) return null
        val sum = FloatArray(embeddings.first().size)
        embeddings.forEach { embedding ->
            if (embedding.size != sum.size) return null
            embedding.forEachIndexed { index, value -> sum[index] += value }
        }
        return l2Normalize(sum)
    }

    /**
     * Applies a restrained luminance percentile stretch. Blending only 35% of
     * the correction preserves identity texture while reducing the domain gap
     * between an old printed/scanned document and a current camera image.
     */
    private fun normalizeDocumentTone(source: Bitmap): Bitmap {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)

        val histogram = IntArray(256)
        pixels.forEach { pixel ->
            val red = (pixel shr 16) and 0xFF
            val green = (pixel shr 8) and 0xFF
            val blue = pixel and 0xFF
            histogram[(77 * red + 150 * green + 29 * blue) shr 8]++
        }

        val lowTarget = (pixels.size * 0.02f).toInt()
        val highTarget = (pixels.size * 0.98f).toInt()
        var cumulative = 0
        var low = 0
        var high = 255
        for (level in histogram.indices) {
            cumulative += histogram[level]
            if (cumulative >= lowTarget) {
                low = level
                break
            }
        }
        cumulative = 0
        for (level in histogram.indices) {
            cumulative += histogram[level]
            if (cumulative >= highTarget) {
                high = level
                break
            }
        }
        if (high - low < 32) return source

        val range = (high - low).toFloat()
        pixels.indices.forEach { index ->
            val pixel = pixels[index]
            val alpha = (pixel ushr 24) and 0xFF
            val red = (pixel shr 16) and 0xFF
            val green = (pixel shr 8) and 0xFF
            val blue = pixel and 0xFF
            val luminance = (77 * red + 150 * green + 29 * blue) shr 8
            val stretched = ((luminance - low) * 255f / range).coerceIn(0f, 255f)
            val delta = ((stretched - luminance) * 0.35f).toInt()
            pixels[index] = (alpha shl 24) or
                ((red + delta).coerceIn(0, 255) shl 16) or
                ((green + delta).coerceIn(0, 255) shl 8) or
                (blue + delta).coerceIn(0, 255)
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun runEmbedding(face: Bitmap): FloatArray? = try {
        buildTensor(face).use { tensor ->
            val inputName = session.inputNames.first()
            session.run(mapOf(inputName to tensor)).use { result ->
                extractEmbedding(result)?.let(::l2Normalize)
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun buildTensor(bitmap: Bitmap): OnnxTensor {
        val scaledRaw = if (bitmap.width != INPUT_SIZE || bitmap.height != INPUT_SIZE) {
            Bitmap.createScaledBitmap(bitmap, INPUT_SIZE, INPUT_SIZE, true)
        } else {
            bitmap
        }
        val scaled = if (scaledRaw.config == Bitmap.Config.ARGB_8888) {
            scaledRaw
        } else {
            scaledRaw.copy(Bitmap.Config.ARGB_8888, false)
        }

        try {
            val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
            scaled.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)

            val buffer = FloatBuffer.allocate(3 * INPUT_SIZE * INPUT_SIZE)
            for (channelIndex in 0..2) {
                for (pixel in pixels) {
                    val channel = when (channelIndex) {
                        0 -> (pixel shr 16) and 0xFF
                        1 -> (pixel shr 8) and 0xFF
                        else -> pixel and 0xFF
                    }
                    buffer.put((channel.toFloat() - MEAN) / STD)
                }
            }
            buffer.rewind()
            return OnnxTensor.createTensor(
                env,
                buffer,
                longArrayOf(1L, 3L, INPUT_SIZE.toLong(), INPUT_SIZE.toLong())
            )
        } finally {
            if (scaled !== bitmap && !scaled.isRecycled) scaled.recycle()
            if (scaledRaw !== bitmap && scaledRaw !== scaled && !scaledRaw.isRecycled) {
                scaledRaw.recycle()
            }
        }
    }

    private fun extractEmbedding(result: OrtSession.Result): FloatArray? {
        val outputName = session.outputNames.first()
        val tensor = result.get(outputName).orElse(null) as? OnnxTensor ?: return null
        return when (val value = tensor.value) {
            is Array<*> -> @Suppress("UNCHECKED_CAST")
                (value as? Array<FloatArray>)?.firstOrNull()
            is FloatArray -> value
            else -> null
        }
    }

    private fun l2Normalize(embedding: FloatArray): FloatArray? {
        val squaredNorm = embedding.fold(0.0) { sum, value ->
            sum + value.toDouble() * value
        }
        val norm = sqrt(squaredNorm).toFloat()
        if (!norm.isFinite() || norm < 1e-6f) return null
        return FloatArray(embedding.size) { embedding[it] / norm }
    }

    override fun close() {
        session.close()
    }
}

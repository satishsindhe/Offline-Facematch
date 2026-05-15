package com.digilocker.facematch

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import java.io.Closeable
import java.nio.FloatBuffer
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Loads [MODEL_FILE] from assets and extracts L2-normalised 512-d face
 * embeddings using ONNX Runtime (CPU, fully on-device).
 *
 * Model: w600k_mbf.onnx  (MobileFaceNet trained on MS1M-RetinaFace-v3)
 *   Input  : float32[1, 3, 112, 112] — RGB, normalised (pixel − 127.5) / 128.0
 *   Output : float32[1, 512]         — raw embedding (L2-normalised here)
 *
 * IMPORTANT: Copy w600k_mbf.onnx to app/src/main/assets/ before building.
 */
class FaceEmbeddingHelper(context: Context) : Closeable {

    companion object {
        private const val TAG          = "FaceEmbeddingHelper"
        private const val MODEL_FILE   = "w600k_mbf.onnx"
        private const val INPUT_SIZE   = FaceAlignmentHelper.FACE_SIZE   // 112
        private const val MEAN         = 127.5f
        private const val STD          = 128.0f
    }

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val session: OrtSession

    init {
        require(context.assets.list("")?.contains(MODEL_FILE) == true) {
            "Model not found in assets. Copy $MODEL_FILE to app/src/main/assets/ and rebuild."
        }
        val modelBytes = context.assets.open(MODEL_FILE).use { it.readBytes() }
        session = env.createSession(modelBytes, OrtSession.SessionOptions())
        Log.i(TAG, "ONNX model loaded — inputs=${session.inputNames}, outputs=${session.outputNames}")
    }

    /**
     * Run inference on an already-aligned 112×112 [face] bitmap.
     * Returns L2-normalised float array of length 512, or null on failure.
     */
    fun getEmbedding(face: Bitmap): FloatArray? {
        return try {
            val tensor    = buildTensor(face)
            val inputName = session.inputNames.first()

            session.run(mapOf(inputName to tensor)).use { result ->
                val raw = extractEmbedding(result) ?: return null
                l2Normalize(raw)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Embedding inference failed", e)
            null
        }
    }

    // -----------------------------------------------------------------------
    // Preprocessing — bitmap → CHW float tensor
    // -----------------------------------------------------------------------

    /**
     * CLAHE (Contrast Limited Adaptive Histogram Equalisation) on a single
     * grayscale tile of [pixels].  Applied per-tile (8×8 grid) on the
     * luminance channel before building the RGB tensor, exactly mirroring the
     * Python backend's cv2.createCLAHE(clipLimit=2.0, tileGridSize=(8,8)).
     *
     * Returns a new IntArray with the L-channel replaced; R/G/B are passed
     * through unchanged (we equalise only luminance to avoid colour shift).
     */
    private fun applyClahe(
        pixels: IntArray,
        width: Int,
        height: Int,
        tileRows: Int = 8,
        tileCols: Int = 8,
        clipLimit: Float = 2.0f
    ): IntArray {
        val out = pixels.copyOf()
        val tileW = width  / tileCols
        val tileH = height / tileRows
        if (tileW < 1 || tileH < 1) return out   // image too small — skip

        for (tr in 0 until tileRows) {
            for (tc in 0 until tileCols) {
                val x0 = tc * tileW
                val y0 = tr * tileH
                val x1 = if (tc == tileCols - 1) width  else x0 + tileW
                val y1 = if (tr == tileRows - 1) height else y0 + tileH

                // Build luminance histogram for this tile
                val hist = IntArray(256)
                for (y in y0 until y1) {
                    for (x in x0 until x1) {
                        val p = pixels[y * width + x]
                        val r = (p shr 16) and 0xFF
                        val g = (p shr  8) and 0xFF
                        val b =  p         and 0xFF
                        val lum = (0.299 * r + 0.587 * g + 0.114 * b).toInt().coerceIn(0, 255)
                        hist[lum]++
                    }
                }

                // Clip histogram
                val actualTile  = (x1 - x0) * (y1 - y0)
                val clip        = (clipLimit * actualTile / 256f).toInt().coerceAtLeast(1)
                var excess = 0
                for (i in 0..255) {
                    if (hist[i] > clip) { excess += hist[i] - clip; hist[i] = clip }
                }
                val redistribute = excess / 256
                val remainder    = excess % 256
                for (i in 0..255) {
                    hist[i] += redistribute
                    if (i < remainder) hist[i]++
                }

                // Build CDF-based mapping table
                val lut = IntArray(256)
                var cumulative = 0
                for (i in 0..255) {
                    cumulative += hist[i]
                    lut[i] = (cumulative * 255 / actualTile).coerceIn(0, 255)
                }

                // Apply LUT: remap each pixel's luminance, keep chroma
                for (y in y0 until y1) {
                    for (x in x0 until x1) {
                        val p   = pixels[y * width + x]
                        val r   = (p shr 16) and 0xFF
                        val g   = (p shr  8) and 0xFF
                        val b   =  p         and 0xFF
                        val lum = (0.299 * r + 0.587 * g + 0.114 * b).toInt().coerceIn(0, 255)
                        val scale = if (lum > 0) lut[lum].toFloat() / lum else 1f
                        val nr = min(255, (r * scale).toInt())
                        val ng = min(255, (g * scale).toInt())
                        val nb = min(255, (b * scale).toInt())
                        out[y * width + x] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
                    }
                }
            }
        }
        return out
    }

    private fun buildTensor(bitmap: Bitmap): OnnxTensor {
        // Scale to 112×112 with high-quality bilinear filter
        val scaledRaw = if (bitmap.width != INPUT_SIZE || bitmap.height != INPUT_SIZE) {
            Bitmap.createScaledBitmap(bitmap, INPUT_SIZE, INPUT_SIZE, true)
        } else bitmap

        // Guarantee ARGB_8888 so getPixels() always gives (A<<24|R<<16|G<<8|B)
        val scaled = if (scaledRaw.config == Bitmap.Config.ARGB_8888) scaledRaw
                     else scaledRaw.copy(Bitmap.Config.ARGB_8888, false)

        // Read ARGB pixels into a flat IntArray
        val rawPixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        scaled.getPixels(rawPixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)

        // Apply CLAHE contrast enhancement (mirrors Python backend behaviour)
        val pixels = applyClahe(rawPixels, INPUT_SIZE, INPUT_SIZE)

        // Convert to CHW float buffer: R-plane, then G-plane, then B-plane
        val buffer = FloatBuffer.allocate(3 * INPUT_SIZE * INPUT_SIZE)
        for (c in 0..2) {
            for (px in pixels) {
                val channel = when (c) {
                    0 -> (px shr 16) and 0xFF  // R
                    1 -> (px shr  8) and 0xFF  // G
                    else -> px and 0xFF         // B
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
    }

    // -----------------------------------------------------------------------
    // Output extraction — handles both Array<FloatArray> and flat FloatArray
    // -----------------------------------------------------------------------

    private fun extractEmbedding(result: OrtSession.Result): FloatArray? {
        val outputName = session.outputNames.first()
        val tensor = result.get(outputName).orElse(null) as? OnnxTensor ?: return null

        return when (val value = tensor.value) {
            is Array<*> -> {
                // shape [1, 512] → Array<FloatArray>
                @Suppress("UNCHECKED_CAST")
                (value as? Array<FloatArray>)?.firstOrNull()
            }
            is FloatArray -> value   // flat output
            else -> {
                Log.e(TAG, "Unexpected tensor value type: ${value?.javaClass}")
                null
            }
        }
    }

    // -----------------------------------------------------------------------
    // L2 normalisation
    // -----------------------------------------------------------------------

    private fun l2Normalize(embedding: FloatArray): FloatArray? {
        val norm = sqrt(embedding.fold(0.0) { acc, v -> acc + v.toDouble() * v }.toFloat())
        if (norm < 1e-6f) {
            Log.w(TAG, "Zero-norm embedding — skipping")
            return null
        }
        return FloatArray(embedding.size) { embedding[it] / norm }
    }

    override fun close() {
        session.close()
        env.close()
    }
}

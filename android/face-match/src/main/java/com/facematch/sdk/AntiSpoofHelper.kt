package com.facematch.sdk

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.util.Log
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor

enum class AntiSpoofStatus(val wireName: String) {
    REAL("real"),
    SPOOF("spoof"),
    ERROR("error")
}

data class AntiSpoofResult(
    val status: AntiSpoofStatus,
    val realScore: Float?,
    val threshold: Float,
    val errorMessage: String? = null
)

/**
 * Offline MiniFASNetV2 inference using MiniVision's official
 * 2.7_80x80_MiniFASNetV2 checkpoint converted to ONNX.
 *
 * The model expects a 2.7x expanded face crop as raw BGR float32 CHW data and
 * emits three logits. Upstream class index 1 is REAL; indices 0 and 2 are
 * presentation attacks.
 */
class AntiSpoofHelper(context: Context) {
    companion object {
        // Active head-motion + blink liveness is already mandatory. A 0.60
        // passive threshold keeps the second, complementary check enabled
        // without rejecting genuine captures for ordinary lighting variation.
        const val DEFAULT_THRESHOLD = 0.60f
        private const val TAG = "FaceMatchAntiSpoof"
        private const val MODEL_FILE = "anti_spoof_minifasnet_v2.onnx"
        private const val INPUT_SIZE = 80
        private const val CROP_SCALE = 2.7f
        private const val REAL_CLASS_INDEX = 1

        fun sanitizeThreshold(value: Float): Float =
            if (value.isFinite()) value.coerceIn(0f, 1f) else DEFAULT_THRESHOLD
    }

    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession?
    private val initializationError: String?

    val isReady: Boolean get() = session != null

    init {
        var loadedSession: OrtSession? = null
        var loadError: String? = null
        try {
            require(context.assets.list("")?.contains(MODEL_FILE) == true) {
                "Anti-spoof model is missing from Android assets: $MODEL_FILE"
            }
            val bytes = context.assets.open(MODEL_FILE).use { it.readBytes() }
            loadedSession = env.createSession(bytes, OrtSession.SessionOptions())
            if (BuildConfig.DEBUG) {
                Log.i(TAG, "Initialized $MODEL_FILE (${bytes.size} bytes, CPU ONNX Runtime)")
            }
        } catch (error: Throwable) {
            loadError = error.message ?: "Unable to initialize passive anti-spoof model"
            if (BuildConfig.DEBUG) {
                Log.e(TAG, loadError, error)
            } else {
                Log.e(TAG, "Passive anti-spoof model initialization failed")
            }
        }
        session = loadedSession
        initializationError = loadError
    }

    @Synchronized
    fun classify(bitmap: Bitmap, faceBounds: RectF, requestedThreshold: Float): AntiSpoofResult {
        val threshold = sanitizeThreshold(requestedThreshold)
        val activeSession = session ?: return AntiSpoofResult(
            AntiSpoofStatus.ERROR,
            null,
            threshold,
            initializationError ?: "Passive anti-spoof model is unavailable"
        )

        return try {
            buildTensor(bitmap, faceBounds).use { tensor ->
                val inputName = activeSession.inputNames.first()
                activeSession.run(mapOf(inputName to tensor)).use { output ->
                    val logits = extractLogits(activeSession, output)
                        ?: throw IllegalStateException("MiniFASNetV2 returned an invalid output")
                    require(logits.size > REAL_CLASS_INDEX) {
                        "MiniFASNetV2 output has ${logits.size} classes; expected 3"
                    }
                    val realScore = softmax(logits)[REAL_CLASS_INDEX]
                    val status = if (realScore >= threshold) {
                        AntiSpoofStatus.REAL
                    } else {
                        AntiSpoofStatus.SPOOF
                    }
                    if (BuildConfig.DEBUG) {
                        if (status == AntiSpoofStatus.SPOOF) {
                            Log.w(TAG, "SPOOF rejected: realScore=$realScore threshold=$threshold")
                        } else {
                            Log.d(TAG, "REAL accepted: realScore=$realScore threshold=$threshold")
                        }
                    }
                    AntiSpoofResult(status, realScore, threshold)
                }
            }
        } catch (error: Throwable) {
            val message = error.message ?: "Passive anti-spoof inference failed"
            if (BuildConfig.DEBUG) {
                Log.e(TAG, message, error)
            } else {
                Log.e(TAG, "Passive anti-spoof inference failed")
            }
            AntiSpoofResult(AntiSpoofStatus.ERROR, null, threshold, message)
        }
    }

    private fun buildTensor(bitmap: Bitmap, bounds: RectF): OnnxTensor {
        require(bitmap.width > 1 && bitmap.height > 1) { "Camera frame is too small" }
        require(bounds.width() > 1f && bounds.height() > 1f) { "Detected face bounds are invalid" }

        val crop = expandedCrop(bitmap, bounds)
        val resized = Bitmap.createScaledBitmap(crop, INPUT_SIZE, INPUT_SIZE, true)
        if (resized !== crop && !crop.isRecycled) crop.recycle()

        try {
            val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
            resized.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
            val buffer = FloatBuffer.allocate(3 * INPUT_SIZE * INPUT_SIZE)

            // Upstream images are read by OpenCV, so preserve its BGR channel order.
            for (channel in 0..2) {
                for (pixel in pixels) {
                    val value = when (channel) {
                        0 -> pixel and 0xFF
                        1 -> (pixel shr 8) and 0xFF
                        else -> (pixel shr 16) and 0xFF
                    }
                    buffer.put(value.toFloat())
                }
            }
            buffer.rewind()
            return OnnxTensor.createTensor(
                env,
                buffer,
                longArrayOf(1L, 3L, INPUT_SIZE.toLong(), INPUT_SIZE.toLong())
            )
        } finally {
            if (!resized.isRecycled) resized.recycle()
        }
    }

    private fun expandedCrop(bitmap: Bitmap, bounds: RectF): Bitmap {
        val scale = minOf(
            (bitmap.height - 1f) / bounds.height(),
            (bitmap.width - 1f) / bounds.width(),
            CROP_SCALE
        )
        val width = bounds.width() * scale
        val height = bounds.height() * scale
        val centerX = bounds.centerX()
        val centerY = bounds.centerY()

        var left = centerX - width / 2f
        var top = centerY - height / 2f
        var right = centerX + width / 2f
        var bottom = centerY + height / 2f

        if (left < 0f) { right -= left; left = 0f }
        if (top < 0f) { bottom -= top; top = 0f }
        if (right > bitmap.width - 1f) {
            left -= right - bitmap.width + 1f
            right = bitmap.width - 1f
        }
        if (bottom > bitmap.height - 1f) {
            top -= bottom - bitmap.height + 1f
            bottom = bitmap.height - 1f
        }

        val x0 = floor(left).toInt().coerceIn(0, bitmap.width - 1)
        val y0 = floor(top).toInt().coerceIn(0, bitmap.height - 1)
        val x1 = ceil(right).toInt().coerceIn(x0, bitmap.width - 1)
        val y1 = ceil(bottom).toInt().coerceIn(y0, bitmap.height - 1)
        return Bitmap.createBitmap(bitmap, x0, y0, x1 - x0 + 1, y1 - y0 + 1)
    }

    private fun extractLogits(session: OrtSession, result: OrtSession.Result): FloatArray? {
        val tensor = result.get(session.outputNames.first()).orElse(null) as? OnnxTensor ?: return null
        return when (val value = tensor.value) {
            is Array<*> -> @Suppress("UNCHECKED_CAST")
                (value as? Array<FloatArray>)?.firstOrNull()
            is FloatArray -> value
            else -> null
        }
    }

    private fun softmax(logits: FloatArray): FloatArray {
        val max = logits.maxOrNull() ?: return FloatArray(0)
        val exponentials = DoubleArray(logits.size) { exp((logits[it] - max).toDouble()) }
        val sum = exponentials.sum()
        require(sum > 0.0 && sum.isFinite()) { "MiniFASNetV2 produced non-finite logits" }
        return FloatArray(logits.size) { (exponentials[it] / sum).toFloat() }
    }
}

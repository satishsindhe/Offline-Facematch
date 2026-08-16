package com.facematch.sdk

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import com.facebook.react.bridge.ActivityEventListener
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.bridge.ReadableArray
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Promise-based React Native bridge for offline image detection and matching. */
class FaceMatchModule(private val reactContext: ReactApplicationContext) :
    ReactContextBaseJavaModule(reactContext), ActivityEventListener {

    companion object {
        const val NAME = "FaceMatch"
        private const val PICK_IMAGE_REQUEST = 48127
        private const val EMBEDDING_SIZE = 512
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var imagePickerPromise: Promise? = null

    init {
        reactContext.addActivityEventListener(this)
    }

    override fun getName(): String = NAME

    @ReactMethod
    fun isModelReady(promise: Promise) {
        scope.launch {
            runCatching { FaceMatchRuntime.isReady(reactContext) }
                .onSuccess { promise.resolve(it) }
                .onFailure { promise.reject("E_MODEL", it.message, it) }
        }
    }

    @ReactMethod
    fun pickImage(promise: Promise) {
        val activity = currentActivity
        if (activity == null) {
            promise.reject("E_NO_ACTIVITY", "No foreground Activity is available")
            return
        }
        if (imagePickerPromise != null) {
            promise.reject("E_PICKER_BUSY", "An image picker is already open")
            return
        }
        imagePickerPromise = promise
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            // Keep access scoped to this foreground task. The SDK does not
            // retain a long-lived grant to the user's photo provider.
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { activity.startActivityForResult(intent, PICK_IMAGE_REQUEST) }
            .onFailure {
                imagePickerPromise = null
                promise.reject("E_PICKER", it.message, it)
            }
    }

    @ReactMethod
    fun detectFaces(uri: String, promise: Promise) = withBitmap(uri, promise) { bitmap ->
        val faces = FaceMatchRuntime.get(reactContext).detect(bitmap)
        val result = Arguments.createMap().apply {
            putInt("faceCount", faces.size)
            putArray("faces", Arguments.createArray().also { array ->
                faces.forEach { face ->
                    array.pushMap(Arguments.createMap().apply {
                        putDouble("left", face.boundingBox.left.toDouble())
                        putDouble("top", face.boundingBox.top.toDouble())
                        putDouble("right", face.boundingBox.right.toDouble())
                        putDouble("bottom", face.boundingBox.bottom.toDouble())
                        putBoolean("hasFullLandmarkSet", face.hasFullSet)
                    })
                }
            })
        }
        result
    }

    @ReactMethod
    fun generateEmbedding(uri: String, promise: Promise) = withBitmap(uri, promise) { bitmap ->
        val extraction = FaceMatchRuntime.get(reactContext).extract(bitmap)
        Arguments.createMap().apply {
            putInt("faceCount", extraction.faceCount)
            putArray("embedding", extraction.embedding.toWritableArray())
        }
    }

    @ReactMethod
    fun generateReferenceEmbedding(uri: String, promise: Promise) = withBitmap(uri, promise) { bitmap ->
        val extraction = FaceMatchRuntime.get(reactContext).extractReference(bitmap)
        Arguments.createMap().apply {
            putInt("faceCount", extraction.faceCount)
            putArray("embedding", extraction.embedding.toWritableArray())
        }
    }

    @ReactMethod
    fun compareFaces(referenceUri: String, selfieUri: String, promise: Promise) {
        compareFacesInternal(
            referenceUri,
            selfieUri,
            AntiSpoofHelper.DEFAULT_THRESHOLD,
            promise
        )
    }

    @ReactMethod
    fun compareFacesWithThreshold(
        referenceUri: String,
        selfieUri: String,
        antiSpoofThreshold: Double,
        promise: Promise
    ) {
        compareFacesInternal(referenceUri, selfieUri, antiSpoofThreshold.toFloat(), promise)
    }

    private fun compareFacesInternal(
        referenceUri: String,
        selfieUri: String,
        antiSpoofThreshold: Float,
        promise: Promise
    ) {
        scope.launch {
            var reference: Bitmap? = null
            var selfie: Bitmap? = null
            try {
                reference = BitmapUtils.decode(reactContext, referenceUri)
                selfie = BitmapUtils.decode(reactContext, selfieUri)
                val result = FaceMatchRuntime.get(reactContext).compare(
                    reference,
                    selfie,
                    AntiSpoofHelper.sanitizeThreshold(antiSpoofThreshold)
                )
                promise.resolve(result.toWritableMap())
            } catch (error: Throwable) {
                reject(promise, error)
            } finally {
                reference?.takeUnless { it.isRecycled }?.recycle()
                selfie?.takeUnless { it.isRecycled }?.recycle()
            }
        }
    }

    @ReactMethod
    fun compareEmbeddings(first: ReadableArray, second: ReadableArray, promise: Promise) {
        scope.launch {
            try {
                require(first.size() == EMBEDDING_SIZE && second.size() == EMBEDDING_SIZE) {
                    "Embedding arrays must each contain exactly $EMBEDDING_SIZE values"
                }
                val a = FloatArray(EMBEDDING_SIZE) { index ->
                    first.getDouble(index)
                        .also { require(it.isFinite()) { "Embedding values must be finite" } }
                        .toFloat()
                }
                val b = FloatArray(EMBEDDING_SIZE) { index ->
                    second.getDouble(index)
                        .also { require(it.isFinite()) { "Embedding values must be finite" } }
                        .toFloat()
                }
                promise.resolve(FaceMatcherHelper.compare(a, b).toWritableMap())
            } catch (error: Throwable) {
                reject(promise, error)
            }
        }
    }

    /** Deletes only camera captures created inside this SDK's private cache. */
    @ReactMethod
    fun discardCapture(uri: String, promise: Promise) {
        scope.launch {
            runCatching { PrivateCaptureStore.deleteIfOwned(reactContext, uri) }
                .onSuccess { promise.resolve(it) }
                .onFailure { promise.reject("E_CAPTURE_CLEANUP", "Unable to remove private capture") }
        }
    }

    private fun withBitmap(
        uri: String,
        promise: Promise,
        operation: suspend (Bitmap) -> Any
    ) {
        scope.launch {
            var bitmap: Bitmap? = null
            try {
                bitmap = BitmapUtils.decode(reactContext, uri)
                promise.resolve(operation(bitmap))
            } catch (error: Throwable) {
                reject(promise, error)
            } finally {
                bitmap?.takeUnless { it.isRecycled }?.recycle()
            }
        }
    }

    private fun reject(promise: Promise, error: Throwable) {
        val code = (error as? FaceMatchException)?.errorCode ?: "E_FACE_MATCH"
        promise.reject(code, error.message ?: "Face matching failed", error)
    }

    override fun onActivityResult(activity: Activity, requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != PICK_IMAGE_REQUEST) return
        val promise = imagePickerPromise ?: return
        imagePickerPromise = null
        if (resultCode != Activity.RESULT_OK || data?.data == null) {
            promise.resolve(null)
            return
        }
        promise.resolve(requireNotNull(data.data).toString())
    }

    override fun onNewIntent(intent: Intent) = Unit

    override fun invalidate() {
        imagePickerPromise?.reject("E_INVALIDATED", "FaceMatch module was invalidated")
        imagePickerPromise = null
        scope.cancel()
        reactContext.removeActivityEventListener(this)
        super.invalidate()
    }

    private fun FloatArray.toWritableArray() = Arguments.createArray().also { array ->
        forEach { array.pushDouble(it.toDouble()) }
    }

    private fun FaceMatcherHelper.MatchResult.toWritableMap() = Arguments.createMap().apply {
        putDouble("similarityScore", faceSimilarityScore.toDouble())
        putString("status", matchStatus.name.lowercase())
        putString("label", matchStatus.label)
        putBoolean("isMatch", isMatch)
    }
}

package com.facematch.sdk

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.view.Surface
import android.widget.FrameLayout
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.LifecycleEventListener
import com.facebook.react.bridge.WritableMap
import com.facebook.react.uimanager.ThemedReactContext
import com.facebook.react.uimanager.events.RCTEventEmitter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.sqrt

@Suppress("DEPRECATION")
class FaceCameraView(private val reactContext: ThemedReactContext) :
    FrameLayout(reactContext), LifecycleEventListener {

    private companion object {
        // Averaging a short burst reduces capture-to-capture variation from
        // sensor noise, expression changes and small landmark shifts.
        const val IDENTITY_CAPTURE_BURST_SIZE = 3
    }

    private data class CaptureBurstState(
        var sampleCount: Int = 0,
        var embeddingSum: FloatArray? = null,
        var captureFile: File? = null,
        var width: Int = 0,
        var height: Int = 0,
        var faceCount: Int = 0
    )

    private val previewView = PreviewView(reactContext).apply {
        // TextureView composes reliably inside React Native views, including
        // clipped/scrolling containers where MIUI may not create a SurfaceView.
        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        scaleType = PreviewView.ScaleType.FILL_CENTER
        visibility = VISIBLE
        alpha = 1f
    }
    private val cameraFrameView = CameraFrameView(reactContext)
    private val overlayView = FaceOverlayView(reactContext)
    private val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val livenessDetector = LivenessDetector()
    private val faceMatchEngine = FaceMatchRuntime.get(reactContext)
    private val analyzer = FaceFrameAnalyzer(
        ::onFaceFrame,
        cameraFrameView::update,
        faceMatchEngine::classifyAntiSpoof
    )

    private var cameraProvider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var imageCapture: ImageCapture? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var requestedStart = false
    private var cameraStartPending = false
    private var cameraStartGeneration = 0L
    private var cameraStarted = false
    private var requireLiveness = true
    private var autoCaptureOnLiveness = false
    private var autoCaptureTriggered = false
    private var captureInProgress = false
    @Volatile private var antiSpoofThreshold = AntiSpoofHelper.DEFAULT_THRESHOLD
    @Volatile private var lastAntiSpoofStatus: AntiSpoofStatus? = null
    @Volatile private var lastFaceCount = 0
    private var livenessProgress = livenessDetector.reset()
    private var lastLivenessSignature = ""
    private var lastAntiSpoofErrorSignature = ""
    private var lastFaceEmitAt = 0L

    init {
        addView(previewView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(cameraFrameView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(overlayView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        reactContext.addLifecycleEventListener(this)
    }

    fun setRequireLiveness(value: Boolean) {
        requireLiveness = value
    }

    fun setAutoCaptureOnLiveness(value: Boolean) {
        autoCaptureOnLiveness = value
    }

    fun setAntiSpoofThreshold(value: Float) {
        antiSpoofThreshold = AntiSpoofHelper.sanitizeThreshold(value)
        analyzer.setAntiSpoofThreshold(antiSpoofThreshold)
    }

    fun setAutoStart(value: Boolean) {
        if (value) startCamera() else stopCamera()
    }

    fun startCamera() {
        requestedStart = true
        // ProcessCameraProvider is obtained asynchronously. React may request a
        // start from both the autoStart prop and the imperative command (or a
        // lifecycle resume) before that future completes. Without a pending
        // guard, every callback binds another Preview/Capture/Analysis trio and
        // CameraX rejects the second trio as an unsupported surface combination.
        if (cameraStarted || cameraStartPending) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            emitError("E_CAMERA_PERMISSION", "Camera permission has not been granted")
            return
        }
        val lifecycleOwner = reactContext.currentActivity as? LifecycleOwner
        if (lifecycleOwner == null) {
            emitError("E_NO_ACTIVITY", "The current Activity is not a LifecycleOwner")
            return
        }

        cameraStartPending = true
        val startGeneration = ++cameraStartGeneration
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            // A stop/pause/dispose invalidates callbacks that were queued while
            // the provider was loading. A later start gets its own generation.
            if (startGeneration != cameraStartGeneration) return@addListener
            cameraStartPending = false
            if (!requestedStart || cameraStarted) return@addListener

            try {
                val provider = future.get()
                val newPreview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .setTargetRotation(display?.rotation ?: Surface.ROTATION_0)
                    .build()
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setTargetRotation(display?.rotation ?: Surface.ROTATION_0)
                    .build()
                    .also { it.setAnalyzer(cameraExecutor, analyzer) }

                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    newPreview,
                    capture,
                    analysis
                )
                cameraProvider = provider
                preview = newPreview
                imageCapture = capture
                imageAnalysis = analysis
                cameraStarted = true
                previewView.visibility = VISIBLE
                previewView.alpha = 1f
                previewView.requestLayout()
                overlayView.visibility = VISIBLE
                overlayView.bringToFront()
                emitCameraState("started")
            } catch (error: Throwable) {
                cameraStartPending = false
                emitError("E_CAMERA_START", error.message ?: "Unable to start the front camera")
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun stopCamera() {
        requestedStart = false
        stopCameraUseCases()
    }

    private fun stopCameraUseCases() {
        // Invalidate any ProcessCameraProvider callback that has not run yet.
        cameraStartGeneration++
        cameraStartPending = false
        val useCases = listOfNotNull(preview, imageCapture, imageAnalysis).toTypedArray()
        if (useCases.isNotEmpty()) runCatching { cameraProvider?.unbind(*useCases) }
        preview = null
        imageCapture = null
        imageAnalysis = null
        if (cameraStarted) emitCameraState("stopped")
        cameraStarted = false
        captureInProgress = false
        lastAntiSpoofStatus = null
        lastFaceCount = 0
        cameraFrameView.clear()
        overlayView.reset()
    }

    fun startLiveness(actions: List<String>?) {
        livenessProgress = livenessDetector.reset(actions)
        lastLivenessSignature = ""
        autoCaptureTriggered = false
        lastAntiSpoofStatus = null
        lastFaceCount = 0
        lastAntiSpoofErrorSignature = ""
        overlayView.reset()
        emitLiveness(livenessProgress)
    }

    fun capture() {
        if (captureInProgress) return
        val capture = imageCapture
        if (!cameraStarted || capture == null) {
            emitError("E_CAMERA_NOT_READY", "Camera is not ready")
            return
        }
        if (lastFaceCount > 1) {
            emitError("E_MULTIPLE_FACES", "Multiple faces detected. Only one person is allowed")
            return
        }
        if (requireLiveness && !livenessDetector.isComplete()) {
            emitError("E_LIVENESS_REQUIRED", "Complete all liveness actions before capture")
            return
        }
        when (lastAntiSpoofStatus) {
            // A preview-frame score may fluctuate during the blink itself.
            // Always take the photo after a valid blink and let extractLive()
            // perform the definitive anti-spoof check on that exact image.
            AntiSpoofStatus.SPOOF -> Unit
            AntiSpoofStatus.ERROR -> {
                emitError("E_ANTI_SPOOF_MODEL", "Passive anti-spoofing is unavailable")
                return
            }
            else -> Unit // The captured high-resolution image is checked again below.
        }
        captureInProgress = true
        captureBurst(capture, CaptureBurstState())
    }

    private fun captureBurst(capture: ImageCapture, state: CaptureBurstState) {
        capture.takePicture(
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val bitmap = try {
                        // Keep the saved/inference image in the camera sensor's
                        // natural orientation. CameraFrameView mirrors only the
                        // on-screen preview; mirroring the captured pixels made
                        // them less comparable with ordinary reference photos.
                        BitmapUtils.rotateDegrees(image.toBitmap(), image.imageInfo.rotationDegrees)
                    } catch (error: Throwable) {
                        captureInProgress = false
                        cleanupFailedBurst(state)
                        emitError("E_CAPTURE", error.message ?: "Unable to read captured image")
                        image.close()
                        return
                    }
                    image.close()
                    processCaptureSample(capture, bitmap, state)
                }

                override fun onError(exception: ImageCaptureException) {
                    captureInProgress = false
                    cleanupFailedBurst(state)
                    emitError("E_CAPTURE", exception.message ?: "Image capture failed")
                }
            }
        )
    }

    private fun processCaptureSample(
        capture: ImageCapture,
        bitmap: Bitmap,
        state: CaptureBurstState
    ) {
        scope.launch {
            try {
                // Re-check the exact first image for liveness. The remaining
                // images are taken immediately in the same verified burst and
                // contribute identity embeddings only.
                val extraction = if (state.sampleCount == 0) {
                    faceMatchEngine.extractLive(bitmap, antiSpoofThreshold)
                } else {
                    faceMatchEngine.extract(bitmap)
                }
                if (state.sampleCount == 0) {
                    val file = PrivateCaptureStore.create(context)
                    FileOutputStream(file).use { stream ->
                        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 95, stream)) {
                            throw FaceMatchException(
                                "E_CAPTURE_FILE",
                                "Unable to encode the captured image"
                            )
                        }
                    }
                    state.captureFile = file
                    state.width = bitmap.width
                    state.height = bitmap.height
                    state.faceCount = extraction.faceCount
                    state.embeddingSum = extraction.embedding.copyOf()
                } else {
                    val sum = requireNotNull(state.embeddingSum)
                    extraction.embedding.forEachIndexed { index, value -> sum[index] += value }
                }
                state.sampleCount++

                if (state.sampleCount < IDENTITY_CAPTURE_BURST_SIZE) {
                    withContext(Dispatchers.Main) {
                        if (!cameraStarted || imageCapture !== capture) {
                            throw FaceMatchException("E_CAMERA_NOT_READY", "Camera stopped during capture")
                        }
                        captureBurst(capture, state)
                    }
                    return@launch
                }

                val identityEmbedding = normalizeSum(requireNotNull(state.embeddingSum))
                val file = state.captureFile
                    ?: throw FaceMatchException("E_CAPTURE_FILE", "Capture file is unavailable")
                val event = Arguments.createMap().apply {
                    putString("uri", Uri.fromFile(file).toString())
                    putInt("width", state.width)
                    putInt("height", state.height)
                    putInt("faceCount", state.faceCount)
                    putArray("embedding", Arguments.createArray().also { array ->
                        identityEmbedding.forEach { array.pushDouble(it.toDouble()) }
                    })
                }
                withContext(Dispatchers.Main) {
                    emit("topCapture", event)
                    requestedStart = false
                    stopCameraUseCases()
                }
            } catch (error: Throwable) {
                cleanupFailedBurst(state)
                withContext(Dispatchers.Main) {
                    captureInProgress = false
                    emitError((error as? FaceMatchException)?.errorCode ?: "E_CAPTURE_PROCESSING",
                        error.message ?: "Unable to process capture")
                }
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }
    }

    private fun normalizeSum(sum: FloatArray): FloatArray {
        val norm = sqrt(sum.fold(0.0) { total, value ->
            total + value.toDouble() * value
        }).toFloat()
        if (!norm.isFinite() || norm < 1e-6f) {
            throw FaceMatchException("E_EMBEDDING", "Could not aggregate face embeddings")
        }
        return FloatArray(sum.size) { sum[it] / norm }
    }

    private fun cleanupFailedBurst(state: CaptureBurstState) {
        state.captureFile?.let { file ->
            runCatching { if (file.isFile) file.delete() }
        }
        state.captureFile = null
    }

    private fun onFaceFrame(frame: FaceFrameResult) {
        lastFaceCount = frame.faceCount
        lastAntiSpoofStatus = frame.antiSpoof?.status
        val wasComplete = livenessProgress.isComplete
        val progress = livenessDetector.update(frame)
        livenessProgress = progress
        overlayView.update(frame, progress)

        val now = System.currentTimeMillis()
        if (now - lastFaceEmitAt >= 200L) {
            lastFaceEmitAt = now
            emit("topFaceState", Arguments.createMap().apply {
                putBoolean("hasFace", frame.hasFace)
                putInt("faceCount", frame.faceCount)
                putBoolean("hasMultipleFaces", frame.hasMultipleFaces)
                putBoolean("isPositioned", frame.isPositioned)
                putBoolean("isGoodPose", frame.isGoodPose)
                putDouble("yaw", frame.yaw.toDouble())
                putDouble("pitch", frame.pitch.toDouble())
                putDouble("roll", frame.roll.toDouble())
                frame.leftEyeOpenProbability?.let { putDouble("leftEyeOpenProbability", it.toDouble()) }
                frame.rightEyeOpenProbability?.let { putDouble("rightEyeOpenProbability", it.toDouble()) }
                frame.antiSpoof?.let { antiSpoof ->
                    putString("antiSpoofStatus", antiSpoof.status.wireName)
                    antiSpoof.realScore?.let { putDouble("antiSpoofRealScore", it.toDouble()) }
                    putDouble("antiSpoofThreshold", antiSpoof.threshold.toDouble())
                }
            })
        }

        frame.antiSpoof?.let { antiSpoof ->
            val errorSignature = "${antiSpoof.status}|${antiSpoof.errorMessage.orEmpty()}"
            when (antiSpoof.status) {
                AntiSpoofStatus.REAL -> Unit
                // Motion and lighting can make individual analysis frames
                // fluctuate. Liveness pauses through its one guidance message;
                // the exact captured image remains fail-closed below.
                AntiSpoofStatus.SPOOF -> Unit
                AntiSpoofStatus.ERROR -> if (errorSignature != lastAntiSpoofErrorSignature) {
                    lastAntiSpoofErrorSignature = errorSignature
                    emitError(
                        "E_ANTI_SPOOF_MODEL",
                        antiSpoof.errorMessage ?: "Passive anti-spoofing is unavailable"
                    )
                }
            }
        }

        val signature = "${progress.currentAction?.wireName}|${progress.completedActions.size}|${progress.isComplete}|${progress.instruction}"
        if (signature != lastLivenessSignature) {
            lastLivenessSignature = signature
            emitLiveness(progress)
        }

        if (!wasComplete && progress.isComplete && autoCaptureOnLiveness && !autoCaptureTriggered) {
            autoCaptureTriggered = true
            post { capture() }
        }
    }

    private fun emitLiveness(progress: LivenessProgress) {
        emit("topLiveness", Arguments.createMap().apply {
            progress.currentAction?.let { putString("currentAction", it.wireName) }
            putString("instruction", progress.instruction)
            putBoolean("isComplete", progress.isComplete)
            putArray("completedActions", Arguments.createArray().also { array ->
                progress.completedActions.forEach { array.pushString(it.wireName) }
            })
        })
    }

    private fun emitCameraState(state: String) {
        emit("topCameraState", Arguments.createMap().apply { putString("state", state) })
    }

    private fun emitError(code: String, message: String) {
        emit("topError", Arguments.createMap().apply {
            putString("code", code)
            putString("message", message)
        })
    }

    private fun emit(eventName: String, payload: WritableMap) {
        post {
            if (id != NO_ID) {
                reactContext.getJSModule(RCTEventEmitter::class.java).receiveEvent(id, eventName, payload)
            }
        }
    }

    override fun onHostResume() {
        if (requestedStart) startCamera()
    }

    override fun onHostPause() {
        stopCameraUseCases()
    }

    override fun onHostDestroy() {
        dispose()
    }

    fun dispose() {
        requestedStart = false
        stopCameraUseCases()
        analyzer.close()
        cameraExecutor.shutdown()
        scope.cancel()
        reactContext.removeLifecycleEventListener(this)
    }
}

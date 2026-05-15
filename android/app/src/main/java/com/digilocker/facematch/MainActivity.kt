package com.digilocker.facematch

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.lifecycleScope
import com.digilocker.facematch.FaceMatcherHelper.MatchResult
import com.digilocker.facematch.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    // -----------------------------------------------------------------------
    // State
    // -----------------------------------------------------------------------
    private lateinit var binding: ActivityMainBinding
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var faceDetectionHelper: FaceDetectionHelper
    private lateinit var faceEmbeddingHelper: FaceEmbeddingHelper

    private var referenceImage: Bitmap?      = null
    private var capturedImage: Bitmap?       = null
    private var selfieEmbedding: FloatArray? = null
    private var imageCapture: ImageCapture?  = null
    private lateinit var faceFrameAnalyzer: FaceFrameAnalyzer

    companion object {
        private const val TAG = "MainActivity"
    }

    // -----------------------------------------------------------------------
    // Activity-result launchers
    // -----------------------------------------------------------------------

    private val pickImageLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            uri?.let { loadReferenceFromUri(it) }
        }

    private val pickSelfieImageLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            uri?.let { loadSelfieFromUri(it) }
        }

    private val cameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera()
            else showError(getString(R.string.err_camera_denied))
        }

    // -----------------------------------------------------------------------
    // Lifecycle
    // -----------------------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        cameraExecutor = Executors.newSingleThreadExecutor()
        faceDetectionHelper = FaceDetectionHelper()
        faceFrameAnalyzer = FaceFrameAnalyzer { rect, lm, isGood, imgW, imgH ->
            binding.faceOverlayView.update(rect, lm, isGood, imgW, imgH)
        }

        // Initialise the ONNX helper on a background thread to avoid blocking the UI
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                faceEmbeddingHelper = FaceEmbeddingHelper(applicationContext)
            } catch (e: IllegalArgumentException) {
                withContext(Dispatchers.Main) {
                    showError(getString(R.string.err_model_missing))
                }
            }
        }

        setupListeners()
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
        faceDetectionHelper.close()
        if (::faceEmbeddingHelper.isInitialized) faceEmbeddingHelper.close()
        faceFrameAnalyzer.close()
    }

    // -----------------------------------------------------------------------
    // UI wiring
    // -----------------------------------------------------------------------

    private fun setupListeners() {
        // Reference image picker
        binding.btnChooseImage.setOnClickListener {
            pickImageLauncher.launch("image/*")
        }
        binding.btnClearImage.setOnClickListener {
            referenceImage = null
            binding.imgReference.setImageDrawable(null)
            binding.tvReferencePlaceholder.visibility = View.VISIBLE
            binding.tvZoomHint.visibility    = View.GONE

            updateVerifyButton()
        }

        // Camera controls
        binding.btnStartCamera.setOnClickListener {
            if (hasCameraPermission()) startCamera()
            else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
        binding.btnUploadSelfie.setOnClickListener {
            pickSelfieImageLauncher.launch("image/*")
        }
        binding.btnStopCamera.setOnClickListener { stopCamera() }
        binding.btnCapture.setOnClickListener { capturePhoto() }
        binding.btnRetake.setOnClickListener {
            capturedImage    = null
            selfieEmbedding  = null
            binding.imgCaptured.setImageDrawable(null)
            binding.imgCaptured.visibility         = View.GONE
            binding.tvCameraPlaceholder.visibility = View.VISIBLE
            binding.btnRetake.visibility           = View.GONE
            binding.tvSelfieZoomHint.visibility    = View.GONE
            binding.btnStartCamera.visibility      = View.VISIBLE
            binding.btnUploadSelfie.visibility     = View.VISIBLE
            updateVerifyButton()
        }

        // Verify button
        binding.btnVerify.setOnClickListener { runVerification() }
    }

    // -----------------------------------------------------------------------
    // Reference image loading
    // -----------------------------------------------------------------------

    private fun loadReferenceFromUri(uri: Uri) {
        lifecycleScope.launch(Dispatchers.IO) {
            val bitmap = decodeBitmapFromUri(uri)
            withContext(Dispatchers.Main) {
                if (bitmap != null) {
                    referenceImage = bitmap
                    binding.imgReference.setImageBitmapAndFit(bitmap)
                    binding.tvReferencePlaceholder.visibility = View.GONE
                    binding.tvZoomHint.visibility    = View.VISIBLE
                    hideError()
                    updateVerifyButton()
                } else {
                    showError("Failed to load image. Please try a JPEG or PNG file.")
                }
            }
        }
    }

    private fun loadSelfieFromUri(uri: Uri) {
        hideError()
        lifecycleScope.launch(Dispatchers.IO) {
            val bitmap = decodeBitmapFromUri(uri)
            withContext(Dispatchers.Main) {
                if (bitmap != null) {
                    capturedImage = bitmap
                    selfieEmbedding = null          // computed at verify-time
                    binding.imgCaptured.setImageBitmapAndFit(bitmap)
                    binding.imgCaptured.visibility         = View.VISIBLE
                    binding.tvCameraPlaceholder.visibility = View.GONE
                    binding.tvSelfieZoomHint.visibility    = View.VISIBLE
                    binding.btnStartCamera.visibility      = View.GONE
                    binding.btnUploadSelfie.visibility     = View.GONE
                    binding.btnRetake.visibility           = View.VISIBLE
                    hideError()
                    updateVerifyButton()
                } else {
                    showError("Failed to load image. Please try a JPEG or PNG file.")
                }
            }
        }
    }

    /** Decode and EXIF-rotate a URI into an upright Bitmap. */
    private fun decodeBitmapFromUri(uri: Uri): Bitmap? {
        return try {
            val inputStream: InputStream = contentResolver.openInputStream(uri) ?: return null
            val raw = BitmapFactory.decodeStream(inputStream)
            inputStream.close()

            // Read EXIF rotation
            val exifStream = contentResolver.openInputStream(uri)
            val rotation = exifStream?.let { s ->
                ExifInterface(s).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                ).also { s.close() }
            } ?: ExifInterface.ORIENTATION_NORMAL

            rotateBitmap(raw, rotation)
        } catch (e: Exception) {
            null
        }
    }

    private fun rotateBitmap(bitmap: Bitmap, orientation: Int): Bitmap {
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90  -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return bitmap
        }
        val matrix = android.graphics.Matrix().also { it.postRotate(degrees) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    // -----------------------------------------------------------------------
    // CameraX
    // -----------------------------------------------------------------------

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()

            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(binding.previewView.surfaceProvider)
            }
            imageCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .build()

            try {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    preview,
                    imageCapture,
                    ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                        .also { it.setAnalyzer(cameraExecutor, faceFrameAnalyzer) }
                )
                binding.previewView.visibility       = View.VISIBLE
                binding.imgCaptured.visibility       = View.GONE
                binding.tvCameraPlaceholder.visibility = View.GONE
                binding.btnStartCamera.visibility    = View.GONE
                binding.btnUploadSelfie.visibility   = View.GONE
                binding.btnStopCamera.visibility     = View.VISIBLE
                binding.btnCapture.visibility        = View.VISIBLE
                binding.faceOverlayView.visibility   = View.VISIBLE
                binding.faceOverlayView.reset()
                hideError()
            } catch (e: Exception) {
                showError("Could not start camera: ${e.message}")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun stopCamera() {
        ProcessCameraProvider.getInstance(this).addListener({
            ProcessCameraProvider.getInstance(this).get().unbindAll()
            binding.previewView.visibility         = View.GONE
            binding.tvCameraPlaceholder.visibility = View.VISIBLE
            binding.btnStartCamera.visibility      = View.VISIBLE
            binding.btnUploadSelfie.visibility     = View.VISIBLE
            binding.btnStopCamera.visibility       = View.GONE
            binding.btnCapture.visibility          = View.GONE
            binding.faceOverlayView.visibility     = View.GONE
            binding.faceOverlayView.reset()
        }, ContextCompat.getMainExecutor(this))
    }

    private fun capturePhoto() {
        val capture = imageCapture ?: run {
            Toast.makeText(this, "Camera not ready", Toast.LENGTH_SHORT).show()
            return
        }
        if (!::faceEmbeddingHelper.isInitialized) {
            showError(getString(R.string.err_model_missing))
            return
        }

        binding.btnCapture.isEnabled = false
        hideError()

        capture.takePicture(
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(proxy: ImageProxy) {
                    val frame = mirrorBitmap(proxy.toBitmap())
                    proxy.close()
                    binding.btnCapture.isEnabled = true

                    lifecycleScope.launch(Dispatchers.IO) {
                        try {
                            val faces = faceDetectionHelper.detectFaces(frame)
                            if (faces.isEmpty()) {
                                withContext(Dispatchers.Main) {
                                    showError(getString(R.string.err_no_face_selfie))
                                }
                                return@launch
                            }
                            val (cropped, adjLandmarks) = FaceAlignmentHelper.cropFaceRegion(frame, faces.first())
                            val aligned = FaceAlignmentHelper.alignFace(cropped, adjLandmarks)
                            val emb     = faceEmbeddingHelper.getEmbedding(aligned)

                            withContext(Dispatchers.Main) {
                                if (emb == null) {
                                    showError(getString(R.string.err_embedding_selfie))
                                    return@withContext
                                }
                                selfieEmbedding = emb
                                capturedImage   = frame

                                binding.imgCaptured.setImageBitmapAndFit(frame)
                                binding.imgCaptured.visibility   = View.VISIBLE
                                binding.previewView.visibility   = View.GONE
                                binding.btnCapture.visibility    = View.GONE
                                binding.btnStopCamera.visibility = View.GONE
                                binding.btnRetake.visibility     = View.VISIBLE
                                binding.faceOverlayView.visibility = View.GONE
                                binding.faceOverlayView.reset()

                                ProcessCameraProvider.getInstance(this@MainActivity).addListener({
                                    ProcessCameraProvider.getInstance(this@MainActivity).get().unbindAll()
                                }, ContextCompat.getMainExecutor(this@MainActivity))

                                hideError()
                                updateVerifyButton()
                            }
                        } catch (e: Exception) {
                            withContext(Dispatchers.Main) { showError("Capture failed: ${e.message}") }
                        }
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    binding.btnCapture.isEnabled = true
                    showError("Capture failed: ${exception.message}")
                }
            }
        )
    }

    private fun mirrorBitmap(src: Bitmap): Bitmap {
        val matrix = android.graphics.Matrix().also { it.preScale(-1f, 1f) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, false)
    }

    // -----------------------------------------------------------------------
    // Face verification pipeline
    // -----------------------------------------------------------------------

    private fun runVerification() {
        val ref = referenceImage ?: return
        if (capturedImage == null && selfieEmbedding == null) {
            showError("No selfie yet. Please capture or upload a photo first.")
            return
        }
        if (!::faceEmbeddingHelper.isInitialized) {
            showError(getString(R.string.err_model_missing))
            return
        }

        hideError()
        binding.cardResults.visibility = View.GONE
        setLoadingVisible(true)
        binding.btnVerify.isEnabled = false

        // Reference: use visible crop if user has zoomed in
        val fullArea   = ref.width.toLong() * ref.height
        val visibleRef = binding.imgReference.getVisibleBitmap() ?: ref
        val refToUse   = if (visibleRef.width.toLong() * visibleRef.height < fullArea * 0.9) visibleRef else ref

        // Selfie: use pre-computed embedding (camera) or visible crop (upload)
        val preComputedEmb = selfieEmbedding

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val selfieEmb: FloatArray = if (preComputedEmb != null) {
                    preComputedEmb
                } else {
                    // Uploaded selfie — run detection on the visible crop now
                    val selfieBitmap = binding.imgCaptured.getVisibleBitmap()
                        ?: capturedImage
                        ?: throw Exception("No selfie image available")
                    val faces = faceDetectionHelper.detectFaces(selfieBitmap)
                    if (faces.isEmpty()) throw Exception(getString(R.string.err_no_face_selfie))
                    val (cropped, adjLm) = FaceAlignmentHelper.cropFaceRegion(selfieBitmap, faces.first())
                    val aligned = FaceAlignmentHelper.alignFace(cropped, adjLm)
                    faceEmbeddingHelper.getEmbedding(aligned)
                        ?: throw Exception(getString(R.string.err_embedding_selfie))
                }

                val result = extractRefAndMatch(refToUse, selfieEmb)
                withContext(Dispatchers.Main) { displayResults(result) }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { showError(e.message ?: "Verification failed") }
            } finally {
                withContext(Dispatchers.Main) {
                    setLoadingVisible(false)
                    binding.btnVerify.isEnabled = true
                }
            }
        }
    }

    /**
     * Extract embedding from reference image then compare against the
     * pre-computed [selfieEmb] (already averaged over multiple frames).
     */
    private suspend fun extractRefAndMatch(
        ref:       Bitmap,
        selfieEmb: FloatArray
    ): FaceMatcherHelper.MatchResult {
        val refFaces = faceDetectionHelper.detectFaces(ref)
        if (refFaces.isEmpty()) throw Exception(getString(R.string.err_no_face_ref))

        val (cropped, adjLandmarks) = FaceAlignmentHelper.cropFaceRegion(ref, refFaces.first())
        val alignedRef = FaceAlignmentHelper.alignFace(cropped, adjLandmarks)
        val refEmb     = faceEmbeddingHelper.getEmbedding(alignedRef)
            ?: throw Exception(getString(R.string.err_embedding_ref))

        return FaceMatcherHelper.compare(refEmb, selfieEmb)
    }

    // -----------------------------------------------------------------------
    // Results display
    // -----------------------------------------------------------------------

    private fun displayResults(result: FaceMatcherHelper.MatchResult) {
        binding.cardResults.visibility = View.VISIBLE

        val statusColor = when (result.matchStatus) {
            FaceMatcherHelper.MatchStatus.MATCH          -> getColor(R.color.match_green)
            FaceMatcherHelper.MatchStatus.POSSIBLE_MATCH -> getColor(R.color.digilocker_gold)
            FaceMatcherHelper.MatchStatus.NO_MATCH       -> getColor(R.color.no_match_red)
        }
        binding.tvMatchStatus.text = when (result.matchStatus) {
            FaceMatcherHelper.MatchStatus.MATCH          -> "✅ IDENTITY VERIFIED"
            FaceMatcherHelper.MatchStatus.POSSIBLE_MATCH -> "⚠️ POSSIBLE MATCH"
            FaceMatcherHelper.MatchStatus.NO_MATCH       -> "❌ IDENTITY NOT VERIFIED"
        }
        binding.tvMatchStatus.setTextColor(statusColor)

        // Progress bar driven by face similarity score
        val simPct = result.faceSimilarityScore.toInt().coerceIn(1, 100)
        binding.progressSimilarity.progress = simPct
        binding.tvSimilarityBar.text =
            "Similarity: ${"%.1f".format(result.faceSimilarityScore)}%  " +
            "|  Match ≥ 80%  |  Possible ≥ 65%"

        // Match Status tile
        binding.tvMatchValue.text = "${result.matchStatus.emoji} ${result.matchStatus.label}"
        binding.tvMatchValue.setTextColor(statusColor)

        // Confidence tile
        binding.tvConfidenceValue.text = "${result.matchStatus.emoji} ${result.matchStatus.label}"
        binding.tvConfidenceValue.setTextColor(statusColor)

        // Similarity Score tile
        binding.tvSimilarityScoreValue.text = "${"%.1f".format(result.faceSimilarityScore)}%"
        binding.tvSimilarityScoreValue.setTextColor(statusColor)

        // Model Accuracy tile — hidden (removed)
        binding.tvModelAccuracyValue.visibility = View.GONE
        binding.tvModelAccuracyDesc.visibility  = View.GONE
    }

    // -----------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------

    private fun updateVerifyButton() {
        binding.btnVerify.isEnabled = referenceImage != null && (selfieEmbedding != null || capturedImage != null)
    }

    private fun setLoadingVisible(visible: Boolean) {
        val v = if (visible) View.VISIBLE else View.GONE
        binding.progressLoading.visibility = v
        binding.tvLoadingText.visibility   = v
    }

    private fun showError(message: String) {
        binding.tvError.text       = message
        binding.tvError.visibility = View.VISIBLE
    }

    private fun hideError() {
        binding.tvError.visibility = View.GONE
    }

    private fun hasCameraPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
}

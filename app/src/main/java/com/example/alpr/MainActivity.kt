package com.example.alpr

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.alpr.platesdk.AlprSdk
import com.alpr.platesdk.AlprSdkConfig
import com.alpr.platesdk.GccCountry
import com.alpr.platesdk.PlateResult
import com.alpr.platesdk.PlateRecognitionSdk
import com.alpr.platesdk.TflitePlateDetector
import com.alpr.platesdk.TflitePlateDetectorConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

class MainActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var overlayView: PlateOverlayView
    private lateinit var statusTextView: TextView
    private lateinit var resultTextView: TextView
    private lateinit var detailTextView: TextView

    private lateinit var cameraExecutor: ExecutorService
    private lateinit var sdk: PlateRecognitionSdk

    private var detectorCloseable: AutoCloseable? = null
    private var detectorModeNote: String = ""
    private var lastFrameWidth: Int = 0
    private var lastFrameHeight: Int = 0
    private val isProcessingFrame = AtomicBoolean(false)

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startCamera()
        } else {
            statusTextView.text = getString(R.string.alpr_status_camera_permission_denied)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        previewView = findViewById(R.id.previewView)
        overlayView = findViewById(R.id.overlayView)
        statusTextView = findViewById(R.id.statusTextView)
        resultTextView = findViewById(R.id.resultTextView)
        detailTextView = findViewById(R.id.detailTextView)
        cameraExecutor = Executors.newSingleThreadExecutor()
        sdk = createSdk()

        checkCameraPermissionAndStart()
    }

    override fun onDestroy() {
        super.onDestroy()
        detectorCloseable?.close()
        cameraExecutor.shutdown()
    }

    private fun checkCameraPermissionAndStart() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener(
            {
                try {
                    val cameraProvider = cameraProviderFuture.get()
                    bindUseCases(cameraProvider)
                } catch (e: Exception) {
                    statusTextView.text = getString(R.string.alpr_status_camera_failed, e.message ?: "unknown error")
                }
            },
            ContextCompat.getMainExecutor(this)
        )
    }

    private fun bindUseCases(cameraProvider: ProcessCameraProvider) {
        val preview = Preview.Builder()
            .build()
            .also { it.surfaceProvider = previewView.surfaceProvider }

        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .build()

        analysis.setAnalyzer(cameraExecutor) { imageProxy ->
            val bitmap = imageProxy.toBitmapOrNull()
            imageProxy.close()

            if (bitmap == null) return@setAnalyzer
            if (isProcessingFrame.getAndSet(true)) {
                bitmap.recycle()
                return@setAnalyzer
            }
            lastFrameWidth = bitmap.width
            lastFrameHeight = bitmap.height

            lifecycleScope.launch {
                try {
                    val result = withContext(Dispatchers.Default) {
                        sdk.recognize(bitmap)
                    }
                    updateResultUi(result)
                } catch (_: Throwable) {
                    resultTextView.text = getString(R.string.alpr_result_no_plate)
                    detailTextView.text = getString(R.string.alpr_result_meta_waiting)
                    overlayView.setDetection(null, false)
                } finally {
                    bitmap.recycle()
                    isProcessingFrame.set(false)
                }
            }
        }

        cameraProvider.unbindAll()
        cameraProvider.bindToLifecycle(
            this,
            CameraSelector.DEFAULT_BACK_CAMERA,
            preview,
            analysis
        )

        statusTextView.text = getString(R.string.alpr_status_detector_mode, detectorModeNote)
    }

    private fun updateResultUi(result: PlateResult) {
        updateOverlay(result)

        if (result.readable && !result.plateNumber.isNullOrBlank()) {
            resultTextView.text = getString(
                R.string.alpr_result_plate,
                result.plateNumber,
                result.confidence
            )
        } else if (!result.rawText.isNullOrBlank()) {
            resultTextView.text = getString(
                R.string.alpr_result_raw,
                result.rawText,
                result.confidence
            )
        } else {
            resultTextView.text = getString(R.string.alpr_result_no_plate)
        }

        val color = result.plateColor?.name?.toReadableLabel() ?: "Unknown"
        val type = result.categoryType?.name?.toReadableLabel() ?: "Unknown"
        val country = result.country?.name?.toReadableLabel() ?: "Unknown"
        val variants = result.normalizedVariants.take(3).joinToString(" | ").ifBlank { "-" }

        detailTextView.text = buildString {
            append(getString(R.string.alpr_result_meta, color, type, country))
            append('\n')
            append(getString(R.string.alpr_result_variants, variants))
        }
    }

    private fun updateOverlay(result: PlateResult) {
        val mappedRect = mapToPreview(result.boundingBox)
        overlayView.setDetection(mappedRect, result.readable)
    }

    private fun mapToPreview(rect: Rect?): RectF? {
        if (rect == null) return null
        if (previewView.width == 0 || previewView.height == 0) return null
        if (lastFrameWidth <= 0 || lastFrameHeight <= 0) return null

        val previewW = previewView.width.toFloat()
        val previewH = previewView.height.toFloat()
        val frameW = lastFrameWidth.toFloat()
        val frameH = lastFrameHeight.toFloat()
        val scale = min(previewW / frameW, previewH / frameH)
        val dx = (previewW - frameW * scale) / 2f
        val dy = (previewH - frameH * scale) / 2f

        return RectF(
            rect.left * scale + dx,
            rect.top * scale + dy,
            rect.right * scale + dx,
            rect.bottom * scale + dy
        )
    }

    private fun createSdk(): PlateRecognitionSdk {
        val detector = createDetectorOrNull()
        detectorCloseable = detector as? AutoCloseable
        return AlprSdk.create(
            AlprSdkConfig(
                supportedCountries = setOf(GccCountry.KUWAIT),
                minConfidence = 0.50f,
                rejectUnreadable = false,
                detector = detector
            )
        )
    }

    private fun createDetectorOrNull(): TflitePlateDetector? {
        val modelAssetPath = "models/plate_detector.tflite"
        return runCatching {
            assets.openFd(modelAssetPath).close()
            detectorModeNote = "TFLite detector active"
            TflitePlateDetector(
                context = this,
                config = TflitePlateDetectorConfig(
                    modelAssetPath = modelAssetPath,
                    inputWidth = 320,
                    inputHeight = 320,
                    outputTensorShape = intArrayOf(1, 100, 6),
                    scoreThreshold = 0.45f
                )
            )
        }.getOrElse {
            detectorModeNote = "No detector model found, using OCR fallback"
            null
        }
    }
}

private fun androidx.camera.core.ImageProxy.toBitmapOrNull(): Bitmap? {
    if (planes.isEmpty()) return null
    val planeBuffer = planes[0].buffer
    val rowStride = planes[0].rowStride
    val expectedRowStride = width * 4

    val packedBuffer = if (rowStride == expectedRowStride) {
        planeBuffer.rewind()
        planeBuffer
    } else {
        planeBuffer.rewind()
        val packed = ByteBuffer.allocateDirect(expectedRowStride * height)
        val row = ByteArray(rowStride)
        for (y in 0 until height) {
            planeBuffer.position(y * rowStride)
            planeBuffer.get(row, 0, rowStride)
            packed.put(row, 0, expectedRowStride)
        }
        packed.rewind()
        packed
    }

    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    bitmap.copyPixelsFromBuffer(packedBuffer)

    val rotation = imageInfo.rotationDegrees
    if (rotation == 0) return bitmap

    val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
        bitmap.recycle()
    }
}

private fun String.toReadableLabel(): String {
    return lowercase()
        .split('_')
        .joinToString(" ") { part ->
            part.replaceFirstChar { ch ->
                if (ch.isLowerCase()) ch.titlecase() else ch.toString()
            }
        }
}

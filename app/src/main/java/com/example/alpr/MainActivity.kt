package com.example.alpr

import android.Manifest
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.RectF
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.alpr.platesdk.AlprSdk
import com.alpr.platesdk.AlprSdkConfig
import com.alpr.platesdk.PlateCategoryType
import com.alpr.platesdk.PlateColor
import com.alpr.platesdk.PlateType
import com.alpr.platesdk.GccCountry
import com.alpr.platesdk.LocalizationSource
import com.alpr.platesdk.PlateResult
import com.alpr.platesdk.PlateBox
import com.alpr.platesdk.PlateDebugSink
import com.alpr.platesdk.PrefixStatus
import com.alpr.platesdk.PlateFormatter
import com.alpr.platesdk.PlateRecognitionSdk
import com.alpr.platesdk.SsdTfliteOutputConfig
import com.alpr.platesdk.TflitePlateDetector
import com.alpr.platesdk.TflitePlateDetectorConfig
import com.alpr.platesdk.YoloOutputConfig
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.io.File
import java.util.ArrayDeque
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var overlayView: PlateOverlayView
    private lateinit var statusTextView: TextView
    private lateinit var resultTextView: TextView
    private lateinit var detailTextView: TextView
    private lateinit var scanButton: MaterialButton
    private lateinit var scanProgress: View

    private lateinit var cameraExecutor: ExecutorService
    private lateinit var sdk: PlateRecognitionSdk

    private var detectorCloseable: AutoCloseable? = null
    private var detectorModeNote: String = ""
    private var lastFrameWidth: Int = 0
    private var lastFrameHeight: Int = 0
    private var observedFrames: Long = 0L
    private var lastProcessUptimeMs: Long = 0L
    private var lastStableSeenAtMs: Long = 0L
    private var lastLoggedStablePlate: String? = null
    private var lastConfirmedPlate: String? = null
    private var lastConfirmedAtMs: Long = 0L
    private val recentPlateCandidates = ArrayDeque<String>()
    private val isProcessingFrame = AtomicBoolean(false)
    private val scanRequested = AtomicBoolean(false)
    private var scanTimeoutJob: Job? = null
    private val scanFramesLeft = AtomicInteger(0)
    private var resultDialog: AlertDialog? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var scanSession = 0
    private var scanStartedAtMs = 0L
    private val scanResults = ArrayList<PlateResult>()
    private var bestResult: PlateResult? = null
    private var bestFrame: Bitmap? = null

    @Volatile
    private var resultDialogShowing = false

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startCamera()
        } else {
            statusTextView.text = getString(R.string.alpr_status_camera_permission_denied)
        }
    }

    private val galleryLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            lifecycleScope.launch(Dispatchers.IO) {
                val bitmap = runCatching {
                    contentResolver.decodeUprightBitmap(uri)
                }.getOrNull()

                if (bitmap != null) {
                    var result: PlateResult? = null
                    try {
                        val recognized = sdk.recognize(bitmap)
                        result = recognized
                        withContext(Dispatchers.Main) {
                            if (isFinishing || isDestroyed) return@withContext
                            // The preview overlay only makes sense for camera frames.
                            updateResultUi(recognized, requireStable = false, showOverlay = false)
                            statusTextView.text = getString(R.string.alpr_status_detector_mode, "Gallery image analyzed")
                        }
                    } finally {
                        result?.croppedPlate?.takeIf { it !== bitmap }?.recycle()
                        bitmap.recycle()
                    }
                }
            }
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
        scanButton = findViewById(R.id.scanButton)
        scanProgress = findViewById(R.id.scanProgress)
        scanButton.setOnClickListener { startScan() }
        val galleryFab = findViewById<com.google.android.material.floatingactionbutton.FloatingActionButton>(R.id.galleryFab)
        galleryFab.setOnClickListener {
            galleryLauncher.launch("image/*")
        }

        cameraExecutor = Executors.newSingleThreadExecutor()
        sdk = createSdk()

        checkCameraPermissionAndStart()
    }

    override fun onDestroy() {
        // Dismiss before the window is torn down, otherwise Android logs WindowLeaked.
        scanRequested.set(false)
        scanSession += 1
        imageAnalysis?.clearAnalyzer()
        scanTimeoutJob?.cancel()
        recycleBest()
        resultDialog?.dismiss()
        resultDialog = null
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

        // No analyzer is attached while idle: the SDK sees no frames until Scan Plate is pressed.
        imageAnalysis = analysis

        // One viewport for both use cases: analysis frames are cropped to exactly what the preview shows,
        // which is what mapToPreview() assumes.
        val useCases = UseCaseGroup.Builder()
            .addUseCase(preview)
            .addUseCase(analysis)
            .apply { previewView.viewPort?.let { setViewPort(it) } }
            .build()
        cameraProvider.unbindAll()
        cameraProvider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, useCases)

        statusTextView.text = getString(R.string.alpr_status_detector_mode, detectorModeNote)
    }

    private fun updateResultUi(
        result: PlateResult,
        requireStable: Boolean = true,
        showOverlay: Boolean = true,
        frameWidth: Int = lastFrameWidth,
        frameHeight: Int = lastFrameHeight
    ) {
        recordDebugResult(result)
        if (showOverlay) updateOverlay(result, frameWidth, frameHeight) else overlayView.setDetection(null, false)
        val stablePlate = if (requireStable && result.readable) observeStablePlate(result.plateNumber) else null
        val plateForDisplay = if (requireStable) stablePlate else result.plateNumber

        if (result.readable && !plateForDisplay.isNullOrBlank()) {
            // Stabilizer works on the canonical number; show it as printed (e.g. 10-23456).
            val shownPlate = if (plateForDisplay == result.plateNumber) {
                result.displayText ?: plateForDisplay
            } else {
                PlateFormatter.format(plateForDisplay, null, result.detectedCountry.takeIf { it != GccCountry.UNKNOWN })
            }
            resultTextView.text = getString(
                R.string.alpr_result_plate,
                shownPlate,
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
        val country = result.detectedCountry.label()
        val variants = result.normalizedVariants.take(3).joinToString(" | ").ifBlank { "-" }

        detailTextView.text = buildString {
            append(getString(R.string.alpr_result_meta, color, type, country))
            append('\n')
            append(getString(R.string.alpr_result_variants, variants))
            if (result.ocrFallback && !result.rawText.isNullOrBlank()) {
                append('\n')
                append(getString(R.string.alpr_result_fallback))
            }
        }
        if (!stablePlate.isNullOrBlank()) {
            lastStableSeenAtMs = SystemClock.elapsedRealtime()
        }
        if (isDebuggableApp() && !stablePlate.isNullOrBlank() && stablePlate != lastLoggedStablePlate) {
            lastLoggedStablePlate = stablePlate
            Log.d(
                TAG,
                "read#$observedFrames: plate='$stablePlate' raw='${result.rawText}' " +
                    "color=${result.plateColor} type=${result.categoryType} country=${result.detectedCountry} conf=${result.confidence}"
            )
        }
    }

    private fun startScan() {
        if (isFinishing || isDestroyed || resultDialog?.isShowing == true) return
        if (!scanRequested.compareAndSet(false, true)) return
        val analysis = imageAnalysis
        if (analysis == null) {
            scanRequested.set(false)
            Toast.makeText(this, R.string.alpr_scan_failed, Toast.LENGTH_SHORT).show()
            return
        }
        scanSession += 1
        scanFramesLeft.set(SCAN_MAX_FRAMES)
        scanStartedAtMs = SystemClock.elapsedRealtime()
        scanResults.clear()
        recycleBest()
        Log.i(TAG, "scan#$scanSession started (max $SCAN_MAX_FRAMES fresh frames)")
        setScanning(true)
        scanTimeoutJob?.cancel()
        val session = scanSession
        scanTimeoutJob = lifecycleScope.launch {
            delay(SCAN_TIMEOUT_MS)
            if (session == scanSession && scanRequested.get()) {
                Log.w(TAG, "scan#$session timed out after ${SCAN_TIMEOUT_MS}ms with ${scanResults.size} frame result(s)")
                finishScan(session, failed = true)
            }
        }
        // Frames arrive only from now on, so every frame analysed belongs to this scan.
        analysis.setAnalyzer(cameraExecutor) { imageProxy -> analyzeScanFrame(imageProxy, session) }
    }

    private fun analyzeScanFrame(imageProxy: androidx.camera.core.ImageProxy, session: Int) {
        if (session != scanSession || !scanRequested.get() || isProcessingFrame.get()) {
            imageProxy.close()
            return
        }
        val bitmap = try {
            imageProxy.toBitmapOrNull()
        } finally {
            imageProxy.close()
        }
        if (bitmap == null) return
        if (!isProcessingFrame.compareAndSet(false, true)) {
            bitmap.recycle()
            return
        }
        lifecycleScope.launch {
            var keep = false
            try {
                val result = withContext(Dispatchers.Default) { sdk.recognize(bitmap) }
                result.croppedPlate?.takeIf { it !== bitmap }?.recycle()
                if (session != scanSession || !scanRequested.get()) return@launch // stale: scan already finished or cancelled
                scanResults += result
                val left = scanFramesLeft.decrementAndGet()
                Log.i(TAG, "scan#$session frame ${scanResults.size}: plate=${result.displayText} country=${result.detectedCountry} complete=${result.isComplete()}")
                if (bestFrame == null || result.scanScore() > (bestResult?.scanScore() ?: -1)) {
                    recycleBest()
                    bestFrame = bitmap
                    bestResult = result
                    keep = true
                }
                if (result.isComplete() || left <= 0) finishScan(session, failed = false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Log.e(TAG, "scan#$session frame failed", error)
                if (session == scanSession && scanRequested.get() && scanFramesLeft.decrementAndGet() <= 0) {
                    finishScan(session, failed = scanResults.isEmpty())
                }
            } finally {
                if (!keep) bitmap.recycle()
                isProcessingFrame.set(false)
            }
        }
    }

    /** Stops all recognition, picks the best frame and shows it. Runs on the main thread, once per session. */
    private fun finishScan(session: Int, failed: Boolean) {
        if (session != scanSession || !scanRequested.compareAndSet(true, false)) return
        imageAnalysis?.clearAnalyzer()
        scanTimeoutJob?.cancel()
        val chosen = selectBestResult(scanResults)
        val elapsed = SystemClock.elapsedRealtime() - scanStartedAtMs
        if (chosen == null) {
            Log.w(TAG, "scan#$session failed after ${elapsed}ms (no frame was processed, failed=$failed)")
            setScanning(false)
            recycleBest()
            Toast.makeText(this, R.string.alpr_scan_failed, Toast.LENGTH_SHORT).show()
            return
        }
        Log.i(
            TAG,
            "scan#$session completed in ${elapsed}ms: plate=${chosen.displayText} country=${chosen.detectedCountry} " +
                "prefix=${chosen.platePrefix}(${chosen.platePrefixStatus}) registration=${chosen.registrationNumber} " +
                "type=${chosen.plateType} category=${chosen.categoryType} bg=${chosen.plateColor} text=${chosen.plateTextColor}"
        )
        // The kept frame is the one the best-scoring result came from; save it only when that is also the chosen one.
        if (bestResult === chosen) bestFrame?.let { saveScanSample(it, chosen) }
        recycleBest()
        showScanResult(chosen)
    }

    private fun recycleBest() {
        bestFrame?.recycle()
        bestFrame = null
        bestResult = null
    }

    /**
     * Frames are never merged. Readable results are grouped by plate number and the number seen in most frames wins
     * (these frames show the same plate); within it the most complete frame is shown. No readable frame: most complete one.
     */
    private fun selectBestResult(results: List<PlateResult>): PlateResult? {
        val readable = results.filter { it.readable && !it.plateNumber.isNullOrBlank() }
        if (readable.isEmpty()) return results.maxByOrNull { it.scanScore() }
        val group = readable.groupBy { it.plateNumber }.values
            .maxWithOrNull(compareBy<List<PlateResult>> { it.size }.thenBy { g -> g.maxOf { it.scanScore() } })!!
        return group.maxByOrNull { it.scanScore() }
    }

    private fun setScanning(scanning: Boolean) {
        scanButton.isEnabled = !scanning
        scanButton.setText(if (scanning) R.string.alpr_scan_button_busy else R.string.alpr_scan_button)
        scanProgress.visibility = if (scanning) View.VISIBLE else View.GONE
        if (!scanning) scanTimeoutJob?.cancel()
    }

    /** Debug builds only: keep the scanned frame and a CSV row so accuracy can be scored offline (training/scripts/score_scans.py). */
    private fun saveScanSample(bitmap: Bitmap, result: PlateResult) {
        if (!isDebuggableApp()) return
        runCatching {
            val dir = File(getExternalFilesDir(null) ?: filesDir, "scans").apply { mkdirs() }
            val stamp = System.currentTimeMillis()
            val name = "scan_$stamp.jpg"
            File(dir, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            val log = File(dir, "scan-log.csv")
            if (!log.exists()) {
                log.writeText("file,timestamp,plate,display,type,category,color,detection_conf,fallback,box,country,text_color,classification_conf,localization,localization_quality,prefix,prefix_status,registration,country_confidence,country_evidence\n")
            }
            val plate = result.plateNumber.orEmpty()
            val box = result.boundingBox?.let { "${it.left}:${it.top}:${it.right}:${it.bottom}" }.orEmpty()
            log.appendText(
                listOf(
                    name, stamp, plate, result.displayText ?: plate, result.plateType.label(),
                    result.categoryType.label(), result.plateColor.label(),
                    result.detectionConfidence?.toString().orEmpty(), result.ocrFallback, box,
                    result.detectedCountry.label(), result.plateTextColor.label(), result.classificationConfidence?.toString().orEmpty(),
                    result.localizationSource, result.localizationQuality?.toString().orEmpty(),
                    result.platePrefix.orEmpty(), result.platePrefixStatus, result.registrationNumber.orEmpty(),
                    result.countryConfidence?.toString().orEmpty(), result.countryEvidence.joinToString(" / ").replace(",", ";")
                ).joinToString(",") + "\n"
            )
        }.onFailure { Log.w(TAG, "Unable to save scan sample", it) }
    }

    /** Debug builds: every crop the OCR sees is saved under scans/debug so the prefix ROI and preprocessing can be inspected. */
    private fun debugCropSink() = PlateDebugSink { name, bitmap ->
        runCatching {
            val dir = File(getExternalFilesDir(null) ?: filesDir, "scans/debug").apply { mkdirs() }
            File(dir, "$name.jpg").outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        }.onFailure { Log.w(TAG, "Unable to save debug crop $name", it) }
    }

    private fun showScanResult(result: PlateResult) {
        setScanning(false)
        // Late camera callbacks must never open a window on a dead Activity or stack a second dialog.
        if (isFinishing || isDestroyed || resultDialog?.isShowing == true) return
        val content = layoutInflater.inflate(R.layout.dialog_scan_result, null)
        val plateNumber = result.displayText ?: result.plateNumber
        val recognized = result.readable && !plateNumber.isNullOrBlank()

        content.findViewById<TextView>(R.id.dialogTitle).setText(
            if (recognized) R.string.alpr_dialog_title else R.string.alpr_dialog_title_failed
        )
        content.findViewById<View>(R.id.resultContent).visibility = if (recognized) View.VISIBLE else View.GONE
        content.findViewById<View>(R.id.noPlateMessage).visibility = if (recognized) View.GONE else View.VISIBLE
        if (recognized) {
            content.findViewById<TextView>(R.id.plateNumberValue).text = plateNumber
            content.findViewById<TextView>(R.id.platePrefixValue).text = when {
                result.platePrefix == null -> "Unknown"
                result.platePrefixStatus == PrefixStatus.VERIFIED -> result.platePrefix
                else -> "${result.platePrefix} (unverified)"
            }
            content.findViewById<TextView>(R.id.registrationValue).text = result.registrationNumber ?: "Unknown"
            content.findViewById<TextView>(R.id.plateTypeValue).text = result.plateType.label()
            content.findViewById<TextView>(R.id.plateCategoryValue).text = result.categoryType.label()
            content.findViewById<TextView>(R.id.plateColorValue).text = result.plateColor.label()
            content.findViewById<TextView>(R.id.plateTextColorValue).text = result.plateTextColor.label()
            Log.i(TAG, "popup country: sdk=${result.detectedCountry} conf=${result.countryConfidence} legacy=${result.country} evidence=${result.countryEvidence}")
            content.findViewById<TextView>(R.id.plateCountryValue).text = buildString {
                append(result.detectedCountry.label())
                result.countryConfidence?.let { append(" (%.2f)".format(it)) }
                // Evidence that identifies the country; format-only entries are shown too so nothing is hidden.
                if (result.countryEvidence.isNotEmpty()) append("\n").append(result.countryEvidence.joinToString("\n"))
                else append("\nno country text or model evidence")
            }
            content.findViewById<TextView>(R.id.localizationValue).text = when (result.localizationSource) {
                LocalizationSource.MODEL -> "Model"
                LocalizationSource.IMAGE_PROCESSING ->
                    "Image processing" + (result.localizationQuality?.let { " (${(it * 100).roundToInt()}%)" } ?: "")
                LocalizationSource.NONE -> "None"
            }
            content.findViewById<TextView>(R.id.detectionConfidenceValue).text =
                result.detectionConfidence?.let { "${(it * 100).roundToInt()}%" } ?: "Unknown"
            content.findViewById<View>(R.id.fallbackNote).visibility = if (result.ocrFallback) View.VISIBLE else View.GONE
        }

        resultDialogShowing = true
        resultDialog = MaterialAlertDialogBuilder(this)
            .setView(content)
            .setPositiveButton(R.string.alpr_scan_again) { dialog, _ ->
                // Dismiss first so startScan() does not see a visible dialog and refuse.
                dialog.dismiss()
                startScan()
            }
            .setNegativeButton(R.string.alpr_close, null)
            .setOnDismissListener {
                resultDialogShowing = false
                resultDialog = null
            }
            .show()
    }

    private fun observeStablePlate(candidate: String?): String? {
        if (candidate.isNullOrBlank()) return null
        val now = SystemClock.elapsedRealtime()
        val preferredCandidate = preferCompletePlateCandidate(
            previous = lastConfirmedPlate?.takeIf { now - lastConfirmedAtMs <= CONFIRMED_PLATE_RETENTION_MS },
            candidate = candidate
        )
        recentPlateCandidates.addLast(preferredCandidate)
        while (recentPlateCandidates.size > STABLE_WINDOW_SIZE) {
            recentPlateCandidates.removeFirst()
        }

        val counts = mutableMapOf<String, Int>()
        var bestPlate = ""
        var bestCount = 0
        recentPlateCandidates.forEach { plate ->
            val updated = (counts[plate] ?: 0) + 1
            counts[plate] = updated
            if (updated > bestCount || (updated == bestCount && plate.length > bestPlate.length)) {
                bestCount = updated
                bestPlate = plate
            }
        }
        return if (bestCount >= STABLE_MIN_HITS) {
            recentPlateCandidates.clear()
            lastConfirmedPlate = bestPlate
            lastConfirmedAtMs = now
            bestPlate
        } else {
            null
        }
    }

    private fun isDebuggableApp(): Boolean {
        return (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }

    private fun recordDebugResult(result: PlateResult) {
        if (!isDebuggableApp()) return
        Log.d(
            TAG,
            "frame#$observedFrames box=${result.boundingBox} raw='${result.rawText}' " +
                "plate='${result.plateNumber}' confidence=${result.confidence} readable=${result.readable}"
        )
        result.croppedPlate?.let { crop ->
            runCatching {
                File(externalCacheDir ?: cacheDir, "last-plate-crop.png").outputStream().use { output ->
                    crop.compress(Bitmap.CompressFormat.PNG, 100, output)
                }
            }.onFailure { error -> Log.w(TAG, "Unable to save debug crop", error) }
        }
    }

    private fun updateOverlay(result: PlateResult, frameWidth: Int, frameHeight: Int) {
        // result.boundingBox is only ever a detector box (null in OCR fallback), so this draws detections only.
        overlayView.setDetection(mapToPreview(result.boundingBox, frameWidth, frameHeight), true)
    }

    private fun mapToPreview(rect: PlateBox?, frameWidth: Int, frameHeight: Int): RectF? {
        if (rect == null) return null
        if (previewView.width == 0 || previewView.height == 0) return null
        if (frameWidth <= 0 || frameHeight <= 0) return null

        val previewW = previewView.width.toFloat()
        val previewH = previewView.height.toFloat()
        val frameW = frameWidth.toFloat()
        val frameH = frameHeight.toFloat()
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
        val fallbackMode = detector == null
        detectorCloseable = detector as? AutoCloseable
        return AlprSdk.create(
            AlprSdkConfig(
                // Search every known country; the country itself is read from the plate, never taken from this list.
                supportedCountries = GccCountry.values().toSet() - GccCountry.UNKNOWN,
                minConfidence = if (fallbackMode) 0.52f else 0.50f,
                rejectUnreadable = false,
                detector = detector,
                debugSink = if (isDebuggableApp()) debugCropSink() else null
            )
        )
    }

    private fun createDetectorOrNull(): TflitePlateDetector? {
        // A bundled YOLO model replaces the SSD baseline; delete the asset to go back to SSD.
        return loadDetector(YOLO_MODEL_ASSET, "YOLO detector active") {
            TflitePlateDetectorConfig(
                modelAssetPath = YOLO_MODEL_ASSET,
                scoreThreshold = 0.35f,
                // Defaults fit a raw Ultralytics export; check the real model's output shape before trusting them.
                // Class 0 = plate_long, class 1 = plate_small (training/scripts/common.py CLASSES).
                yoloOutputConfig = YoloOutputConfig(classPlateTypes = listOf(PlateType.LONG, PlateType.STANDARD, PlateType.SMALL, PlateType.MOTORCYCLE))
            )
        } ?: loadDetector(SSD_MODEL_ASSET, "TFLite detector active") {
            TflitePlateDetectorConfig(
                modelAssetPath = SSD_MODEL_ASSET,
                inputWidth = 256,
                inputHeight = 256,
                scoreThreshold = 0.40f,
                ssdOutputConfig = SsdTfliteOutputConfig(
                    boxesOutputIndex = 2,
                    classesOutputIndex = 0,
                    scoresOutputIndex = 3,
                    countOutputIndex = 1,
                    targetClassIndex = 1
                )
            )
        } ?: run {
            detectorModeNote = "No detector model found, using OCR fallback"
            null
        }
    }

    private fun loadDetector(
        asset: String,
        note: String,
        config: () -> TflitePlateDetectorConfig
    ): TflitePlateDetector? = runCatching {
        assets.openFd(asset).close()
        TflitePlateDetector(context = this, config = config()).also { detectorModeNote = note }
    }.onFailure { Log.i(TAG, "Detector $asset not used: ${it.message}") }.getOrNull()

    private companion object {
        private const val TAG = "AlprMainActivity"
        private const val YOLO_MODEL_ASSET = "models/plate_detector_yolo.tflite"
        private const val SSD_MODEL_ASSET = "models/plate_detector.tflite"
        private const val STABLE_WINDOW_SIZE = 4
        private const val STABLE_MIN_HITS = 2
        private const val PROCESS_INTERVAL_MS = 600L
        private const val SCAN_TIMEOUT_MS = 8000L
        private const val SCAN_MAX_FRAMES = 3
        private const val HOLD_AFTER_DETECTION_MS = 2000L
        private const val CONFIRMED_PLATE_RETENTION_MS = 8000L
    }
}

private fun PlateResult.isComplete() = readable && platePrefixStatus == PrefixStatus.VERIFIED &&
    registrationNumber != null && detectedCountry != GccCountry.UNKNOWN

/** Completeness of a frame's reading (how many parts were actually read); not a recognition accuracy. */
private fun PlateResult.scanScore(): Int =
    (if (readable) 8 else 0) +
        (if (platePrefixStatus == PrefixStatus.VERIFIED) 4 else if (platePrefix != null) 1 else 0) +
        (if (registrationNumber != null) 4 else 0) +
        (if (detectedCountry != GccCountry.UNKNOWN) 2 else 0) +
        (if (plateType != PlateType.UNKNOWN) 1 else 0) +
        (if (plateColor != null && plateColor != PlateColor.UNKNOWN) 1 else 0) +
        (if (plateTextColor != null && plateTextColor != PlateColor.UNKNOWN) 1 else 0) +
        (if (categoryType != null && categoryType != PlateCategoryType.UNKNOWN) 1 else 0)

internal fun preferCompletePlateCandidate(previous: String?, candidate: String): String {
    if (previous.isNullOrBlank()) return candidate
    val isTruncatedPrefix = previous.startsWith(candidate) && previous.length - candidate.length in 1..2
    val isTruncatedSuffix = previous.endsWith(candidate) && previous.length - candidate.length in 1..2
    return if (isTruncatedPrefix || isTruncatedSuffix) previous else candidate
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

    // cropRect is in the unrotated buffer; it is the region the shared viewport shows in the preview.
    val crop = cropRect.takeIf { it.width() > 0 && it.height() > 0 && it.right <= bitmap.width && it.bottom <= bitmap.height }
        ?: android.graphics.Rect(0, 0, bitmap.width, bitmap.height)
    val rotation = imageInfo.rotationDegrees
    val isFullFrame = crop.left == 0 && crop.top == 0 && crop.width() == bitmap.width && crop.height() == bitmap.height
    if (rotation == 0 && isFullFrame) return bitmap

    val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
    return Bitmap.createBitmap(bitmap, crop.left, crop.top, crop.width(), crop.height(), matrix, true).also {
        bitmap.recycle()
    }
}

/** Decodes an image and applies its EXIF orientation so gallery photos reach the SDK upright. */
private fun android.content.ContentResolver.decodeUprightBitmap(uri: Uri): Bitmap? {
    val bitmap = openInputStream(uri)?.use(BitmapFactory::decodeStream) ?: return null
    val orientation = runCatching {
        openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
    }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> matrix.postRotate(90f).also { matrix.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_TRANSVERSE -> matrix.postRotate(270f).also { matrix.postScale(-1f, 1f) }
        else -> return bitmap
    }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also { bitmap.recycle() }
}

private fun PlateType.label() = when (this) {
    PlateType.LONG -> "Long"
    PlateType.STANDARD -> "Standard"
    PlateType.SMALL -> "Small"
    PlateType.MOTORCYCLE -> "Motorcycle"
    PlateType.UNKNOWN -> "Unknown"
}

private fun PlateCategoryType?.label() = when (this) {
    PlateCategoryType.PRIVATE -> "Private"
    PlateCategoryType.PUBLIC -> "Public"
    PlateCategoryType.COMMERCIAL -> "Commercial"
    PlateCategoryType.GOVERNMENT -> "Government"
    PlateCategoryType.POLICE -> "Police"
    PlateCategoryType.DIPLOMATIC -> "Diplomatic"
    PlateCategoryType.TAXI -> "Taxi"
    PlateCategoryType.OTHER -> "Other"
    PlateCategoryType.MOTORCYCLE -> "Motorcycle"
    PlateCategoryType.POLICE_MOTORCYCLE -> "Police Motorcycle"
    PlateCategoryType.PUBLIC_TRANSPORT -> "Public Transport"
    PlateCategoryType.PUBLIC_BUS -> "Public Bus"
    PlateCategoryType.PUBLIC_GOODS_EXPORT -> "Goods Exportation"
    PlateCategoryType.ARMY -> "Army"
    PlateCategoryType.TEMPORARY_CUSTOMS -> "Temporary Customs"
    PlateCategoryType.CONSTRUCTION -> "Construction"
    PlateCategoryType.NATIONAL_GUARD -> "National Guard"
    PlateCategoryType.EMIRI_BUREAU -> "Emiri Bureau"
    PlateCategoryType.EXPORT -> "Export"
    PlateCategoryType.EMIRI_GUARD -> "Emiri Guard"
    PlateCategoryType.FIRE_SERVICE -> "General Firefighting"
    PlateCategoryType.UNKNOWN, null -> "Unknown"
}

private fun GccCountry?.label() = when (this) {
    GccCountry.KUWAIT -> "Kuwait"
    GccCountry.SAUDI_ARABIA -> "Saudi Arabia"
    GccCountry.UAE -> "UAE"
    GccCountry.QATAR -> "Qatar"
    GccCountry.BAHRAIN -> "Bahrain"
    GccCountry.OMAN -> "Oman"
    GccCountry.UNKNOWN, null -> "Unknown"
}

private fun PlateColor?.label() = when (this) {
    PlateColor.WHITE -> "White"
    PlateColor.YELLOW -> "Yellow"
    PlateColor.PINK -> "Pink"
    PlateColor.BLUE -> "Blue"
    PlateColor.BLACK -> "Black"
    PlateColor.RED -> "Red"
    PlateColor.GREEN -> "Green"
    PlateColor.BEIGE -> "Beige"
    PlateColor.PURPLE -> "Purple"
    PlateColor.ORANGE -> "Orange"
    PlateColor.UNKNOWN, null -> "Unknown"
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

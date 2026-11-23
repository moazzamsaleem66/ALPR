package com.alpr.platesdk

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.Tensor
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class TflitePlateDetectorConfig(
    val modelAssetPath: String,
    val inputWidth: Int = 320,
    val inputHeight: Int = 320,
    val outputTensorShape: IntArray = intArrayOf(1, 100, 6),
    val scoreThreshold: Float = 0.45f,
    val inputMean: Float = 0f,
    val inputStd: Float = 255f,
    val numThreads: Int = 4,
    val coordinatesAreNormalized: Boolean = true,
    val ssdOutputConfig: SsdTfliteOutputConfig? = null,
    /** When set, the model is treated as YOLO: letterboxed NHWC input, input size read from the model. */
    val yoloOutputConfig: YoloOutputConfig? = null
)

data class SsdTfliteOutputConfig(
    val boxesOutputIndex: Int,
    val classesOutputIndex: Int,
    val scoresOutputIndex: Int,
    val countOutputIndex: Int,
    val targetClassIndex: Int
)

interface TfliteOutputParser {
    fun parse(
        rawOutput: FloatArray,
        outputTensorShape: IntArray,
        imageWidth: Int,
        imageHeight: Int,
        scoreThreshold: Float
    ): PlateDetection?
}

class DefaultTfliteOutputParser(
    private val coordinatesAreNormalized: Boolean = true
) : TfliteOutputParser {

    override fun parse(
        rawOutput: FloatArray,
        outputTensorShape: IntArray,
        imageWidth: Int,
        imageHeight: Int,
        scoreThreshold: Float
    ): PlateDetection? {
        val valuesPerDetection = if (outputTensorShape.isNotEmpty()) outputTensorShape[outputTensorShape.size - 1] else return null
        if (valuesPerDetection < 5) return null

        val detectionCount = rawOutput.size / valuesPerDetection
        var bestDetection: PlateDetection? = null

        for (index in 0 until detectionCount) {
            val base = index * valuesPerDetection
            val left = rawOutput[base]
            val top = rawOutput[base + 1]
            val right = rawOutput[base + 2]
            val bottom = rawOutput[base + 3]
            val score = rawOutput[base + 4]

            if (score < scoreThreshold) continue
            val box = toPlateBox(left, top, right, bottom, imageWidth, imageHeight) ?: continue

            if (bestDetection == null || score >= bestDetection.confidence) {
                bestDetection = PlateDetection(
                    boundingBox = box,
                    confidence = score.coerceIn(0f, 1f)
                )
            }
        }

        return bestDetection
    }

    private fun toPlateBox(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        imageWidth: Int,
        imageHeight: Int
    ): PlateBox? {
        val l = scaleX(left, imageWidth)
        val t = scaleY(top, imageHeight)
        val r = scaleX(right, imageWidth)
        val b = scaleY(bottom, imageHeight)

        val safeLeft = min(l, r).coerceIn(0, imageWidth)
        val safeTop = min(t, b).coerceIn(0, imageHeight)
        val safeRight = max(l, r).coerceIn(0, imageWidth)
        val safeBottom = max(t, b).coerceIn(0, imageHeight)

        if (safeRight <= safeLeft || safeBottom <= safeTop) return null

        return PlateBox(safeLeft, safeTop, safeRight, safeBottom)
    }

    private fun scaleX(x: Float, imageWidth: Int): Int {
        val value = if (coordinatesAreNormalized) x * imageWidth else x
        return value.roundToInt()
    }

    private fun scaleY(y: Float, imageHeight: Int): Int {
        val value = if (coordinatesAreNormalized) y * imageHeight else y
        return value.roundToInt()
    }
}

class SsdTfliteOutputParser(
    private val targetClassIndex: Int
) {
    fun parse(
        boxes: Array<FloatArray>,
        classes: FloatArray,
        scores: FloatArray,
        detectionCount: Int,
        imageWidth: Int,
        imageHeight: Int,
        scoreThreshold: Float
    ): PlateDetection? {
        var bestDetection: PlateDetection? = null
        val count = minOf(detectionCount, boxes.size, classes.size, scores.size)
        for (index in 0 until count) {
            val coordinates = boxes[index]
            if (coordinates.size < 4 || classes[index].roundToInt() != targetClassIndex) continue
            val score = scores[index]
            if (score < scoreThreshold) continue

            val top = (coordinates[0] * imageHeight).roundToInt().coerceIn(0, imageHeight)
            val left = (coordinates[1] * imageWidth).roundToInt().coerceIn(0, imageWidth)
            val bottom = (coordinates[2] * imageHeight).roundToInt().coerceIn(0, imageHeight)
            val right = (coordinates[3] * imageWidth).roundToInt().coerceIn(0, imageWidth)
            if (right <= left || bottom <= top) continue

            if (bestDetection == null || score > bestDetection.confidence) {
                bestDetection = PlateDetection(
                    boundingBox = PlateBox(left, top, right, bottom),
                    confidence = score.coerceIn(0f, 1f)
                )
            }
        }
        return bestDetection
    }
}

class TflitePlateDetector(
    context: Context,
    private val config: TflitePlateDetectorConfig,
    private val outputParser: TfliteOutputParser = DefaultTfliteOutputParser(
        coordinatesAreNormalized = config.coordinatesAreNormalized
    )
) : PlateDetector, AutoCloseable {

    private val lock = Any()
    private val interpreter = Interpreter(
        loadModelFile(context, config.modelAssetPath),
        Interpreter.Options().apply { setNumThreads(config.numThreads) }
    )

    private val yoloInputShape: IntArray? = config.yoloOutputConfig?.let {
        interpreter.getInputTensor(0).shape().also { shape ->
            if (shape.size != 4 || shape[3] != 3) {
                interpreter.close()
                throw IllegalArgumentException("YOLO input must be NHWC RGB, was ${shape.contentToString()}")
            }
        }
    }

    init {
        val input = interpreter.getInputTensor(0)
        val quantization = input.quantizationParams()
        Log.i(
            TAG,
            "Loaded ${config.modelAssetPath}: ${input.dataType()} ${input.shape().contentToString()} " +
                "scale=${quantization.scale} zeroPoint=${quantization.zeroPoint}"
        )
    }

    override suspend fun detect(bitmap: Bitmap): PlateDetection? = withContext(Dispatchers.Default) {
        config.yoloOutputConfig?.let { return@withContext runYolo(bitmap, it) }
        config.ssdOutputConfig?.let { return@withContext detectSsd(bitmap, it) }
        val inputBuffer = preprocess(bitmap)
        val rawOutput = runInference(inputBuffer)
        outputParser.parse(
            rawOutput = rawOutput,
            outputTensorShape = config.outputTensorShape,
            imageWidth = bitmap.width,
            imageHeight = bitmap.height,
            scoreThreshold = config.scoreThreshold
        )
    }

    override fun close() {
        // Wait for an in-flight inference instead of closing under it.
        synchronized(lock) { interpreter.close() }
    }

    /**
     * The SSD model was trained on close-range plates, so a small plate in a full frame can be missed.
     * Try the whole frame, then a centered square, then a tighter centered square (stops at the first hit).
     * Every pass keeps the aspect ratio (letterbox) and maps the box back to frame pixels.
     */
    private fun detectSsd(bitmap: Bitmap, ssd: SsdTfliteOutputConfig): PlateDetection? {
        val side = min(bitmap.width, bitmap.height)
        fun centered(size: Int) = Rect(
            (bitmap.width - size) / 2,
            (bitmap.height - size) / 2,
            (bitmap.width + size) / 2,
            (bitmap.height + size) / 2
        )
        val regions = listOf(Rect(0, 0, bitmap.width, bitmap.height), centered(side), centered(side / 2)).distinct()
        regions.forEachIndexed { index, region ->
            runSsdOnRegion(bitmap, region, ssd, "pass$index")?.let { return it }
        }
        return null
    }

    private fun runSsdOnRegion(bitmap: Bitmap, region: Rect, ssd: SsdTfliteOutputConfig, label: String): PlateDetection? {
        val crop = Bitmap.createBitmap(bitmap, region.left, region.top, region.width(), region.height())
        try {
            val letterbox = Letterbox.fit(crop.width, crop.height, config.inputWidth, config.inputHeight)
            val input = preprocess(
                crop,
                letterboxed(crop, letterbox, config.inputWidth, config.inputHeight, Color.rgb(127, 127, 127))
            )
            val detection = runSsdInference(input, config.inputWidth, config.inputHeight, ssd, label) ?: return null
            val box = detection.boundingBox
            val left = (region.left + letterbox.toSourceX(box.left.toFloat())).roundToInt().coerceIn(region.left, region.right)
            val right = (region.left + letterbox.toSourceX(box.right.toFloat())).roundToInt().coerceIn(region.left, region.right)
            val top = (region.top + letterbox.toSourceY(box.top.toFloat())).roundToInt().coerceIn(region.top, region.bottom)
            val bottom = (region.top + letterbox.toSourceY(box.bottom.toFloat())).roundToInt().coerceIn(region.top, region.bottom)
            if (right <= left || bottom <= top) return null
            return PlateDetection(PlateBox(left, top, right, bottom), detection.confidence)
        } finally {
            if (crop !== bitmap) crop.recycle()
        }
    }

    private fun runInference(inputBuffer: ByteBuffer): FloatArray {
        val outputValueCount = config.outputTensorShape.fold(1) { acc, dim -> acc * dim }
        val outputBuffer = ByteBuffer.allocateDirect(outputValueCount * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())

        synchronized(lock) {
            interpreter.run(inputBuffer, outputBuffer)
        }

        outputBuffer.rewind()
        return FloatArray(outputValueCount).also { values ->
            outputBuffer.asFloatBuffer().get(values)
        }
    }

    private fun runYolo(bitmap: Bitmap, yolo: YoloOutputConfig): PlateDetection? {
        val shape = checkNotNull(yoloInputShape)
        val inputHeight = shape[1]
        val inputWidth = shape[2]
        val letterbox = Letterbox.fit(bitmap.width, bitmap.height, inputWidth, inputHeight)
        val input = preprocess(bitmap, letterboxed(bitmap, letterbox, inputWidth, inputHeight))

        val tensor = interpreter.getOutputTensor(0)
        val outputBuffer = ByteBuffer.allocateDirect(tensor.numBytes()).order(ByteOrder.nativeOrder())
        synchronized(lock) { interpreter.run(input, outputBuffer) }
        outputBuffer.rewind()

        // Best box only: PlateDetector returns one detection; NMS removes duplicates of it first.
        return YoloDecoder.decode(
            output = readFloats(tensor, outputBuffer),
            shape = tensor.shape(),
            inputWidth = inputWidth,
            inputHeight = inputHeight,
            letterbox = letterbox,
            sourceWidth = bitmap.width,
            sourceHeight = bitmap.height,
            config = yolo,
            scoreThreshold = config.scoreThreshold
        ).firstOrNull()
    }

    private fun letterboxed(
        bitmap: Bitmap,
        letterbox: Letterbox,
        width: Int,
        height: Int,
        fill: Int = Color.rgb(114, 114, 114)
    ): Bitmap {
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        canvas.drawColor(fill)
        canvas.drawBitmap(
            bitmap,
            null,
            RectF(
                letterbox.padX,
                letterbox.padY,
                letterbox.padX + bitmap.width * letterbox.scale,
                letterbox.padY + bitmap.height * letterbox.scale
            ),
            Paint(Paint.FILTER_BITMAP_FLAG)
        )
        return output
    }

    private fun readFloats(tensor: Tensor, buffer: ByteBuffer): FloatArray {
        val count = tensor.shape().fold(1) { acc, dim -> acc * dim }
        val quantization = tensor.quantizationParams()
        val scale = if (quantization.scale == 0f) 1f else quantization.scale
        return when (tensor.dataType()) {
            DataType.FLOAT32 -> FloatArray(count).also { buffer.asFloatBuffer().get(it) }
            DataType.INT8 -> FloatArray(count) { (buffer.get().toInt() - quantization.zeroPoint) * scale }
            DataType.UINT8 -> FloatArray(count) { ((buffer.get().toInt() and 0xFF) - quantization.zeroPoint) * scale }
            else -> error("Unsupported TFLite output type: ${tensor.dataType()}")
        }
    }

    private fun runSsdInference(
        inputBuffer: ByteBuffer,
        imageWidth: Int,
        imageHeight: Int,
        ssdConfig: SsdTfliteOutputConfig,
        label: String = "ssd"
    ): PlateDetection? {
        val boxesShape = interpreter.getOutputTensor(ssdConfig.boxesOutputIndex).shape()
        val maxDetections = boxesShape.getOrNull(1) ?: return null
        val boxes = Array(1) { Array(maxDetections) { FloatArray(4) } }
        val classes = Array(1) { FloatArray(maxDetections) }
        val scores = Array(1) { FloatArray(maxDetections) }
        val count = FloatArray(1)
        val outputs = mutableMapOf<Int, Any>(
            ssdConfig.boxesOutputIndex to boxes,
            ssdConfig.classesOutputIndex to classes,
            ssdConfig.scoresOutputIndex to scores,
            ssdConfig.countOutputIndex to count
        )

        synchronized(lock) {
            interpreter.runForMultipleInputsOutputs(arrayOf(inputBuffer), outputs)
        }

        // Shows whether the model saw nothing (scores ~0) or only scored below the threshold.
        val seen = minOf(count[0].roundToInt(), scores[0].size)
        var bestPlate = 0f
        var bestOther = 0f
        for (i in 0 until seen) {
            if (classes[0][i].roundToInt() == ssdConfig.targetClassIndex) bestPlate = max(bestPlate, scores[0][i])
            else bestOther = max(bestOther, scores[0][i])
        }
        AlprLog.d(TAG, "$label detections=$seen bestPlateScore=$bestPlate bestOtherScore=$bestOther threshold=${config.scoreThreshold}")

        return SsdTfliteOutputParser(ssdConfig.targetClassIndex).parse(
            boxes = boxes[0],
            classes = classes[0],
            scores = scores[0],
            detectionCount = count[0].roundToInt(),
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            scoreThreshold = config.scoreThreshold
        )
    }

    private fun preprocess(
        bitmap: Bitmap,
        resized: Bitmap = Bitmap.createScaledBitmap(bitmap, config.inputWidth, config.inputHeight, true)
    ): ByteBuffer {
        require(config.inputStd != 0f) { "inputStd must not be 0." }
        val inputType = interpreter.getInputTensor(0).dataType()
        val bytesPerChannel = if (inputType == DataType.FLOAT32) Float.SIZE_BYTES else 1
        val inputBuffer = ByteBuffer.allocateDirect(resized.width * resized.height * 3 * bytesPerChannel)
            .order(ByteOrder.nativeOrder())
        val pixels = IntArray(resized.width * resized.height)
        resized.getPixels(pixels, 0, resized.width, 0, 0, resized.width, resized.height)

        val quantization = interpreter.getInputTensor(0).quantizationParams()
        val yolo = config.yoloOutputConfig != null
        // YOLO exports quantize normalized pixels (real = (q - zp) * scale); the SSD model takes raw 0..255.
        fun yoloQuantized(channel: Int): Int =
            (((channel - config.inputMean) / config.inputStd) / quantization.scale + quantization.zeroPoint).roundToInt()
        pixels.forEach { pixel ->
            val channels = intArrayOf(pixel shr 16 and 0xFF, pixel shr 8 and 0xFF, pixel and 0xFF)
            channels.forEach { channel ->
                when (inputType) {
                    DataType.FLOAT32 -> inputBuffer.putFloat((channel - config.inputMean) / config.inputStd)
                    DataType.UINT8 -> inputBuffer.put((if (yolo && quantization.scale != 0f) yoloQuantized(channel).coerceIn(0, 255) else channel).toByte())
                    DataType.INT8 -> {
                        val quantized = when {
                            quantization.scale == 0f -> channel - 128
                            yolo -> yoloQuantized(channel)
                            else -> (channel / quantization.scale + quantization.zeroPoint).roundToInt()
                        }
                        inputBuffer.put(quantized.coerceIn(-128, 127).toByte())
                    }
                    else -> error("Unsupported TFLite input type: $inputType")
                }
            }
        }

        inputBuffer.rewind()
        if (resized !== bitmap) resized.recycle()
        return inputBuffer
    }

    private fun loadModelFile(context: Context, modelAssetPath: String): MappedByteBuffer {
        val assetManager = context.assets
        assetManager.openFd(modelAssetPath).use { fileDescriptor ->
            FileInputStream(fileDescriptor.fileDescriptor).channel.use { channel ->
                return channel.map(
                    FileChannel.MapMode.READ_ONLY,
                    fileDescriptor.startOffset,
                    fileDescriptor.declaredLength
                )
            }
        }
    }

    private companion object {
        private const val TAG = "TflitePlateDetector"
    }

}

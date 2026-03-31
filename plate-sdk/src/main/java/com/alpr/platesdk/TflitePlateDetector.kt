package com.alpr.platesdk

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter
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
    val coordinatesAreNormalized: Boolean = true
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
        val valuesPerDetection = outputTensorShape.lastOrNull() ?: return null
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
            val rect = toRect(left, top, right, bottom, imageWidth, imageHeight) ?: continue

            if (bestDetection == null || score > bestDetection.confidence) {
                bestDetection = PlateDetection(
                    boundingBox = rect,
                    confidence = score.coerceIn(0f, 1f)
                )
            }
        }

        return bestDetection
    }

    private fun toRect(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        imageWidth: Int,
        imageHeight: Int
    ): Rect? {
        val l = scaleX(left, imageWidth)
        val t = scaleY(top, imageHeight)
        val r = scaleX(right, imageWidth)
        val b = scaleY(bottom, imageHeight)

        val safeLeft = min(l, r).coerceIn(0, imageWidth)
        val safeTop = min(t, b).coerceIn(0, imageHeight)
        val safeRight = max(l, r).coerceIn(0, imageWidth)
        val safeBottom = max(t, b).coerceIn(0, imageHeight)

        if (safeRight <= safeLeft || safeBottom <= safeTop) return null

        return Rect(safeLeft, safeTop, safeRight, safeBottom)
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

    override suspend fun detect(bitmap: Bitmap): PlateDetection? = withContext(Dispatchers.Default) {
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
        interpreter.close()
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

    private fun preprocess(bitmap: Bitmap): ByteBuffer {
        require(config.inputStd != 0f) { "inputStd must not be 0." }
        val resized = Bitmap.createScaledBitmap(bitmap, config.inputWidth, config.inputHeight, true)
        val inputBuffer = ByteBuffer.allocateDirect(config.inputWidth * config.inputHeight * 3 * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
        val pixels = IntArray(config.inputWidth * config.inputHeight)
        resized.getPixels(
            pixels,
            0,
            config.inputWidth,
            0,
            0,
            config.inputWidth,
            config.inputHeight
        )

        pixels.forEach { pixel ->
            val red = (pixel shr 16 and 0xFF).toFloat()
            val green = (pixel shr 8 and 0xFF).toFloat()
            val blue = (pixel and 0xFF).toFloat()

            inputBuffer.putFloat((red - config.inputMean) / config.inputStd)
            inputBuffer.putFloat((green - config.inputMean) / config.inputStd)
            inputBuffer.putFloat((blue - config.inputMean) / config.inputStd)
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
}

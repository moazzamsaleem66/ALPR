package com.alpr.platesdk

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Row layout of a YOLO TFLite output. Exports differ, so the caller must say which one the model uses. */
enum class YoloOutputFormat {
    /** `[cx, cy, w, h, class scores...]` per candidate (raw YOLOv8/v11 export, no objectness). */
    CLASS_SCORES,

    /** `[cx, cy, w, h, objectness, class scores...]` per candidate (raw YOLOv5/v7 export). */
    OBJECTNESS_AND_CLASS_SCORES,

    /** `[x1, y1, x2, y2, score, classId]` per row, NMS already done inside the model. */
    END_TO_END
}

enum class YoloBoxUnits {
    /** Coordinates are 0..1 fractions of the model input. */
    NORMALIZED,

    /** Coordinates are pixels of the model input (e.g. 0..640). */
    INPUT_PIXELS,

    /** Decide per output: everything <= 1.5 means normalized. */
    AUTO
}

data class YoloOutputConfig(
    val format: YoloOutputFormat = YoloOutputFormat.CLASS_SCORES,
    val boxUnits: YoloBoxUnits = YoloBoxUnits.AUTO,
    /** Class id of the plate class; null accepts the best class of every candidate. */
    val targetClassIndex: Int? = null,
    val iouThreshold: Float = 0.45f,
    /** Plate format per class id (e.g. [LONG, SMALL]); empty when the model has a single plate class. */
    val classPlateTypes: List<PlateType> = emptyList()
)

/** Maps between the original frame and the padded square-ish model input. */
internal data class Letterbox(val scale: Float, val padX: Float, val padY: Float) {
    fun toSourceX(x: Float): Float = (x - padX) / scale
    fun toSourceY(y: Float): Float = (y - padY) / scale

    companion object {
        fun fit(srcWidth: Int, srcHeight: Int, dstWidth: Int, dstHeight: Int): Letterbox {
            val scale = min(dstWidth.toFloat() / srcWidth, dstHeight.toFloat() / srcHeight)
            return Letterbox(
                scale = scale,
                padX = (dstWidth - srcWidth * scale) / 2f,
                padY = (dstHeight - srcHeight * scale) / 2f
            )
        }
    }
}

internal object YoloDecoder {

    /**
     * @param output flattened float output tensor (already dequantized)
     * @param shape  tensor shape, e.g. `[1, 5, 2100]` (channels-first) or `[1, 300, 6]`
     * @return detections in source-frame pixels after NMS, best first; empty if the shape does not fit [config]
     */
    fun decode(
        output: FloatArray,
        shape: IntArray,
        inputWidth: Int,
        inputHeight: Int,
        letterbox: Letterbox,
        sourceWidth: Int,
        sourceHeight: Int,
        config: YoloOutputConfig,
        scoreThreshold: Float
    ): List<PlateDetection> {
        val dims = if (shape.size == 3 && shape[0] == 1) shape.drop(1) else shape.toList()
        if (dims.size != 2 || dims[0] * dims[1] != output.size) return emptyList()

        // Raw YOLO heads have far fewer channels than anchors; end-to-end heads are [N, 6] (or its transpose).
        val channelsFirst = dims[0] < dims[1]
        val channels = if (channelsFirst) dims[0] else dims[1]
        val rows = if (channelsFirst) dims[1] else dims[0]
        fun at(row: Int, channel: Int) = if (channelsFirst) output[channel * rows + row] else output[row * channels + channel]

        val firstClassChannel = when (config.format) {
            YoloOutputFormat.CLASS_SCORES -> 4
            YoloOutputFormat.OBJECTNESS_AND_CLASS_SCORES -> 5
            YoloOutputFormat.END_TO_END -> 6
        }
        if (channels < if (config.format == YoloOutputFormat.CLASS_SCORES) 5 else 6) return emptyList()
        val classCount = channels - firstClassChannel
        val target = config.targetClassIndex
        if (config.format != YoloOutputFormat.END_TO_END && target != null && target !in 0 until classCount) {
            return emptyList()
        }

        val candidates = ArrayList<Candidate>()
        for (row in 0 until rows) {
            val score: Float
            var classId = target ?: 0
            when (config.format) {
                YoloOutputFormat.END_TO_END -> {
                    score = at(row, 4)
                    classId = at(row, 5).toInt()
                    if (target != null && classId != target) continue
                }
                else -> {
                    var best = 0f
                    val classes = if (target != null) target..target else 0 until classCount
                    for (c in classes) {
                        val value = at(row, firstClassChannel + c)
                        if (value > best) {
                            best = value
                            classId = c
                        }
                    }
                    score = if (config.format == YoloOutputFormat.OBJECTNESS_AND_CLASS_SCORES) best * at(row, 4) else best
                }
            }
            if (score < scoreThreshold) continue
            candidates += Candidate(at(row, 0), at(row, 1), at(row, 2), at(row, 3), score, classId)
        }
        if (candidates.isEmpty()) return emptyList()

        val normalized = when (config.boxUnits) {
            YoloBoxUnits.NORMALIZED -> true
            YoloBoxUnits.INPUT_PIXELS -> false
            YoloBoxUnits.AUTO -> candidates.all { max(max(it.a, it.b), max(it.c, it.d)) <= 1.5f }
        }
        val sx = if (normalized) inputWidth.toFloat() else 1f
        val sy = if (normalized) inputHeight.toFloat() else 1f

        val boxes = candidates.mapNotNull { c ->
            val x1: Float
            val y1: Float
            val x2: Float
            val y2: Float
            if (config.format == YoloOutputFormat.END_TO_END) {
                x1 = c.a * sx; y1 = c.b * sy; x2 = c.c * sx; y2 = c.d * sy
            } else {
                x1 = (c.a - c.c / 2f) * sx; y1 = (c.b - c.d / 2f) * sy
                x2 = (c.a + c.c / 2f) * sx; y2 = (c.b + c.d / 2f) * sy
            }
            val left = letterbox.toSourceX(min(x1, x2)).coerceIn(0f, sourceWidth.toFloat())
            val right = letterbox.toSourceX(max(x1, x2)).coerceIn(0f, sourceWidth.toFloat())
            val top = letterbox.toSourceY(min(y1, y2)).coerceIn(0f, sourceHeight.toFloat())
            val bottom = letterbox.toSourceY(max(y1, y2)).coerceIn(0f, sourceHeight.toFloat())
            if (right - left < 1f || bottom - top < 1f) return@mapNotNull null
            ScoredBox(left, top, right, bottom, c.score, c.classId)
        }

        return nonMaxSuppression(boxes, config.iouThreshold).map {
            PlateDetection(
                boundingBox = PlateBox(
                    it.left.roundToInt(), it.top.roundToInt(), it.right.roundToInt(), it.bottom.roundToInt()
                ),
                confidence = it.score.coerceIn(0f, 1f),
                plateType = config.classPlateTypes.getOrNull(it.classId)
            )
        }
    }

    internal fun nonMaxSuppression(boxes: List<ScoredBox>, iouThreshold: Float): List<ScoredBox> {
        val kept = ArrayList<ScoredBox>()
        for (box in boxes.sortedByDescending { it.score }) {
            if (kept.none { iou(it, box) > iouThreshold }) kept += box
        }
        return kept
    }

    private fun iou(a: ScoredBox, b: ScoredBox): Float {
        val w = min(a.right, b.right) - max(a.left, b.left)
        val h = min(a.bottom, b.bottom) - max(a.top, b.top)
        if (w <= 0f || h <= 0f) return 0f
        val inter = w * h
        return inter / (a.area() + b.area() - inter)
    }

    // a..d hold the four raw coordinates: cx,cy,w,h or x1,y1,x2,y2 depending on the format.
    private class Candidate(val a: Float, val b: Float, val c: Float, val d: Float, val score: Float, val classId: Int)

    internal class ScoredBox(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val score: Float,
        val classId: Int = 0
    ) {
        fun area() = (right - left) * (bottom - top)
    }
}

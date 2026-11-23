package com.alpr.platesdk

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Where the plate boundary in a [PlateResult] came from. */
enum class LocalizationSource {
    /** No plate boundary was found; the result comes from OCR over a guessed region. */
    NONE,

    /** A trained detector (YOLO/SSD) returned the box. */
    MODEL,

    /** Classical image processing found a plate-like quadrilateral (no model involved). */
    IMAGE_PROCESSING
}

class PlateLocalization(
    /** Plate corners (including the border and the header) in the coordinates of the image given to [ClassicalPlateLocalizer.locate]. */
    val quad: PlateQuad,
    val boundingBox: PlateBox,
    /** 0..1 heuristic: mean of rectangularity, border-edge, aspect and character-structure scores. Not a probability. */
    val quality: Float,
    /** Aspect and perspective skew measured on [quad]. */
    val geometry: PlateGeometryMeasure,
    /** The quad warped into an upright rectangle (perspective corrected). */
    val rectified: PixelImage
)

/**
 * Finds a plate without a trained model: plate-colored regions -> corner quadrilateral -> checks on shape, border
 * edges and character-like content -> perspective correction. A region must pass every check; the largest white
 * rectangle is not assumed to be a plate, and OCR text boxes are never used as the boundary.
 *
 * shortcut: needs the plate's border or color to differ from what touches it (a white plate on a white car body
 * merges with it and is missed), and a sign with plate-like characters in a plate-like rectangle also passes.
 * A trained detector remains the primary localizer.
 */
class ClassicalPlateLocalizer(
    private val analysisMaxDim: Int = 480,
    private val minQuality: Float = 0.55f
) {

    private class Candidate(val color: Int, val pixels: IntArray)
    private class Scored(val quality: Float, val quad: PlateQuad)

    fun locate(image: PixelImage): PlateLocalization? {
        val (small, scale) = image.shrunk(analysisMaxDim)
        val w = small.width
        val h = small.height
        val n = w * h

        val hsv = FloatArray(3)
        val hue = FloatArray(n)
        val sat = FloatArray(n)
        val value = FloatArray(n)
        val gray = FloatArray(n)
        for (i in 0 until n) {
            Hsv.convert(small.argb[i], hsv)
            hue[i] = hsv[0]; sat[i] = hsv[1]; value[i] = hsv[2]
            gray[i] = Hsv.luma(small.argb[i])
        }
        val gain = PlateColors.brightnessGain(value)
        val cls = IntArray(n) { PlateColors.classify(hue[it], sat[it], min(1f, value[it] * gain)).ordinal }
        val gradient = gradient(gray, w, h)

        val best = components(cls, w, h)
            .groupBy { it.color }
            .flatMap { (_, list) -> list.sortedByDescending { it.pixels.size }.take(MAX_PER_COLOR) }
            .mapNotNull { evaluate(it, small, gradient) }
            .maxByOrNull { it.quality } ?: return null

        // Back to source pixels, then the final warp from the full-resolution image.
        fun up(p: PlatePoint) = PlatePoint(
            (p.x / scale).coerceIn(0f, image.width - 1f),
            (p.y / scale).coerceIn(0f, image.height - 1f)
        )
        val q = best.quad
        val quad = PlateQuad(up(q.topLeft), up(q.topRight), up(q.bottomRight), up(q.bottomLeft))
        val geometry = PlateGeometry.measure(quad, 1f) ?: return null
        val aspect = geometry.aspect
        val horizontal = (dist(quad.topLeft, quad.topRight) + dist(quad.bottomLeft, quad.bottomRight)) / 2f
        val vertical = (dist(quad.topLeft, quad.bottomLeft) + dist(quad.topRight, quad.bottomRight)) / 2f
        val outW: Int
        val outH: Int
        if (aspect >= 1f) {
            outW = horizontal.toInt().coerceIn(320, 900)
            outH = max(40, (outW / aspect).toInt())
        } else {
            outH = vertical.toInt().coerceIn(320, 900)
            outW = max(40, (outH * aspect).toInt())
        }
        val rectified = PerspectiveRectifier.rectify(image, quad, outW, outH) ?: return null
        val xs = listOf(quad.topLeft.x, quad.topRight.x, quad.bottomRight.x, quad.bottomLeft.x)
        val ys = listOf(quad.topLeft.y, quad.topRight.y, quad.bottomRight.y, quad.bottomLeft.y)
        val box = PlateBox(xs.minOrNull()!!.toInt(), ys.minOrNull()!!.toInt(), kotlin.math.ceil(xs.maxOrNull()!!).toInt(), kotlin.math.ceil(ys.maxOrNull()!!).toInt())
        return PlateLocalization(quad, box, best.quality, geometry, rectified)
    }

    /** Connected regions (4-neighbour) of one color class, large enough to be a plate. */
    private fun components(cls: IntArray, w: Int, h: Int): List<Candidate> {
        val n = w * h
        val minArea = max(30, (n * MIN_AREA_FRACTION).toInt())
        val unknown = PlateColor.UNKNOWN.ordinal
        val visited = BooleanArray(n)
        val queue = IntArray(n)
        val out = ArrayList<Candidate>()
        for (start in 0 until n) {
            val color = cls[start]
            if (visited[start] || color == unknown) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true
            while (head < tail) {
                val p = queue[head++]
                val x = p % w
                val y = p / w
                if (x > 0 && !visited[p - 1] && cls[p - 1] == color) { visited[p - 1] = true; queue[tail++] = p - 1 }
                if (x < w - 1 && !visited[p + 1] && cls[p + 1] == color) { visited[p + 1] = true; queue[tail++] = p + 1 }
                if (y > 0 && !visited[p - w] && cls[p - w] == color) { visited[p - w] = true; queue[tail++] = p - w }
                if (y < h - 1 && !visited[p + w] && cls[p + w] == color) { visited[p + w] = true; queue[tail++] = p + w }
            }
            if (tail >= minArea) out += Candidate(color, queue.copyOf(tail))
        }
        return out
    }

    private fun evaluate(candidate: Candidate, small: PixelImage, gradient: FloatArray): Scored? {
        val w = small.width
        val h = small.height
        val pixels = candidate.pixels

        // Corners: extremes along the two diagonals. Exact for rectangles, rotated rectangles and trapezoids.
        var tl = pixels[0]; var br = pixels[0]; var tr = pixels[0]; var bl = pixels[0]
        var minS = Int.MAX_VALUE; var maxS = Int.MIN_VALUE; var minD = Int.MAX_VALUE; var maxD = Int.MIN_VALUE
        val rowMin = IntArray(h) { Int.MAX_VALUE }
        val rowMax = IntArray(h) { -1 }
        for (p in pixels) {
            val x = p % w
            val y = p / w
            val s = x + y
            val d = x - y
            if (s < minS) { minS = s; tl = p }
            if (s > maxS) { maxS = s; br = p }
            if (d > maxD) { maxD = d; tr = p }
            if (d < minD) { minD = d; bl = p }
            if (x < rowMin[y]) rowMin[y] = x
            if (x > rowMax[y]) rowMax[y] = x
        }
        fun point(p: Int) = PlatePoint((p % w).toFloat(), (p / w).toFloat())
        val quad = PlateQuad(point(tl), point(tr), point(br), point(bl))

        // 1. Rectangularity: the region (holes from characters filled per row) must fill its corner quadrilateral.
        var filled = 0L
        for (y in 0 until h) if (rowMax[y] >= 0) filled += rowMax[y] - rowMin[y] + 1
        val area = polygonArea(quad)
        if (area < 1f) return null
        val rectangularity = filled / area
        if (rectangularity !in MIN_RECTANGULARITY..MAX_RECTANGULARITY) return null

        // 2. Aspect close to a documented Kuwait format (wide tolerance: perspective changes the ratio).
        val measure = PlateGeometry.measure(quad, 1f) ?: return null
        val nearest = KuwaitPlateSpecs.shapeDimensions.values.minByOrNull { abs(ln(measure.aspect / it.aspect)) } ?: return null
        val deviation = abs(ln(measure.aspect / nearest.aspect))
        if (deviation > ASPECT_TOLERANCE) return null

        // 3. Edge structure: the boundary must coincide with strong image gradients.
        val edge = edgeScore(quad, gradient, w, h)
        if (edge < MIN_EDGE_SCORE) return null

        // 4. Character-like content in the perspective-corrected candidate.
        val expanded = expand(quad, BORDER_MARGIN)
        val aspect = measure.aspect
        val rw = max(40, if (aspect >= 1f) CHECK_SIZE else (CHECK_SIZE * aspect).toInt())
        val rh = max(40, min(CHECK_SIZE, if (aspect >= 1f) (CHECK_SIZE / aspect).toInt() else CHECK_SIZE))
        val crop = PerspectiveRectifier.rectify(small, expanded, rw, rh) ?: return null
        val text = PlateCharacterStructure.score(crop)
        if (text <= 0f) return null

        val rectScore = (1f - abs(1f - rectangularity) / 0.2f).coerceIn(0f, 1f)
        val aspectScore = (1f - deviation / ASPECT_TOLERANCE).coerceIn(0f, 1f)
        val quality = (rectScore + edge + aspectScore + text) / 4f
        return if (quality >= minQuality) Scored(quality, expanded) else null
    }

    private fun edgeScore(q: PlateQuad, gradient: FloatArray, w: Int, h: Int): Float {
        val corners = listOf(q.topLeft, q.topRight, q.bottomRight, q.bottomLeft)
        var hits = 0
        var total = 0
        for (i in 0 until 4) {
            val a = corners[i]
            val b = corners[(i + 1) % 4]
            for (t in 0 until EDGE_SAMPLES) {
                val f = (t + 0.5f) / EDGE_SAMPLES
                val px = (a.x + (b.x - a.x) * f).roundToInt()
                val py = (a.y + (b.y - a.y) * f).roundToInt()
                total++
                var best = 0f
                for (yy in max(0, py - 2)..min(h - 1, py + 2)) for (xx in max(0, px - 2)..min(w - 1, px + 2)) {
                    best = max(best, gradient[yy * w + xx])
                }
                if (best >= EDGE_GRADIENT) hits++
            }
        }
        return hits.toFloat() / total
    }

    /** Sobel magnitude / 4 (roughly the brightness step, 0..255, across an edge). */
    private fun gradient(gray: FloatArray, w: Int, h: Int): FloatArray {
        val out = FloatArray(w * h)
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val gx = gray[i - w + 1] + 2 * gray[i + 1] + gray[i + w + 1] - gray[i - w - 1] - 2 * gray[i - 1] - gray[i + w - 1]
            val gy = gray[i + w - 1] + 2 * gray[i + w] + gray[i + w + 1] - gray[i - w - 1] - 2 * gray[i - w] - gray[i - w + 1]
            out[i] = hypot(gx, gy) / 4f
        }
        return out
    }

    private fun polygonArea(q: PlateQuad): Float {
        val p = listOf(q.topLeft, q.topRight, q.bottomRight, q.bottomLeft)
        var sum = 0f
        for (i in 0 until 4) {
            val a = p[i]
            val b = p[(i + 1) % 4]
            sum += a.x * b.y - b.x * a.y
        }
        return abs(sum) / 2f
    }

    private fun expand(q: PlateQuad, factor: Float): PlateQuad {
        val cx = (q.topLeft.x + q.topRight.x + q.bottomRight.x + q.bottomLeft.x) / 4f
        val cy = (q.topLeft.y + q.topRight.y + q.bottomRight.y + q.bottomLeft.y) / 4f
        fun grow(p: PlatePoint) = PlatePoint(cx + (p.x - cx) * (1 + factor), cy + (p.y - cy) * (1 + factor))
        return PlateQuad(grow(q.topLeft), grow(q.topRight), grow(q.bottomRight), grow(q.bottomLeft))
    }

    private fun dist(a: PlatePoint, b: PlatePoint) = hypot(a.x - b.x, a.y - b.y)

    private companion object {
        const val MAX_PER_COLOR = 4
        const val MIN_AREA_FRACTION = 0.0025f
        const val MIN_RECTANGULARITY = 0.82f
        const val MAX_RECTANGULARITY = 1.08f
        val ASPECT_TOLERANCE = ln(1.6f)
        const val EDGE_SAMPLES = 20
        const val EDGE_GRADIENT = 30f
        const val MIN_EDGE_SCORE = 0.55f
        const val BORDER_MARGIN = 0.03f
        const val CHECK_SIZE = 320
    }
}

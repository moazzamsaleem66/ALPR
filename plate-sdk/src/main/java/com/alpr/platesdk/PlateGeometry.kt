package com.alpr.platesdk

import kotlin.math.hypot
import kotlin.math.max

data class PlatePoint(val x: Float, val y: Float)

data class PlateQuad(
    val topLeft: PlatePoint,
    val topRight: PlatePoint,
    val bottomRight: PlatePoint,
    val bottomLeft: PlatePoint
)

/** Shape measured from the plate's own corners instead of the (axis-aligned) detector box. */
data class PlateGeometryMeasure(
    /** Average edge width / average edge height. Roll does not change it; foreshortening from yaw still does. */
    val aspect: Float,
    /** How unequal opposite edges are (0 = parallel/rectangular, 0.3 = strong perspective). */
    val perspectiveSkew: Float,
    /** Share of the crop covered by plate-colored pixels. */
    val coverage: Float
)

internal object PlateGeometry {
    /** Above this the aspect ratio is not trusted: a long plate seen at an angle looks like a standard one. */
    const val MAX_RELIABLE_SKEW = 0.15f
    const val MIN_COVERAGE = 0.30f

    /**
     * Corners of the plate from a mask of its background-colored pixels, taken as the extremes along the two
     * diagonals (averaged over the outermost 1% to ignore stray pixels). Works for roll up to about 45 degrees.
     * Returns null when the mask is too small to be a plate.
     */
    fun findQuad(mask: BooleanArray, width: Int, height: Int): Pair<PlateQuad, Float>? {
        val xs = ArrayList<Int>()
        val ys = ArrayList<Int>()
        for (y in 0 until height) for (x in 0 until width) if (mask[y * width + x]) {
            xs += x
            ys += y
        }
        val coverage = xs.size.toFloat() / (width * height)
        if (xs.size < 20 || coverage < MIN_COVERAGE) return null

        val take = max(3, xs.size / 100)
        fun corner(score: (Int) -> Int, largest: Boolean): PlatePoint {
            val order = xs.indices.sortedBy { score(it) }.let { if (largest) it.asReversed() else it }.take(take)
            return PlatePoint(order.map { xs[it] }.average().toFloat(), order.map { ys[it] }.average().toFloat())
        }
        val quad = PlateQuad(
            topLeft = corner({ xs[it] + ys[it] }, largest = false),
            topRight = corner({ xs[it] - ys[it] }, largest = true),
            bottomRight = corner({ xs[it] + ys[it] }, largest = true),
            bottomLeft = corner({ xs[it] - ys[it] }, largest = false)
        )
        return quad to coverage
    }

    fun measure(quad: PlateQuad, coverage: Float): PlateGeometryMeasure? {
        val top = dist(quad.topLeft, quad.topRight)
        val bottom = dist(quad.bottomLeft, quad.bottomRight)
        val left = dist(quad.topLeft, quad.bottomLeft)
        val right = dist(quad.topRight, quad.bottomRight)
        if (top < 1f || bottom < 1f || left < 1f || right < 1f) return null
        val skew = max(kotlin.math.abs(top - bottom) / max(top, bottom), kotlin.math.abs(left - right) / max(left, right))
        return PlateGeometryMeasure(((top + bottom) / 2f) / ((left + right) / 2f), skew, coverage)
    }

    private fun dist(a: PlatePoint, b: PlatePoint) = hypot(a.x - b.x, a.y - b.y)
}

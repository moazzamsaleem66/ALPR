package com.alpr.platesdk

import kotlin.math.abs
import kotlin.math.min

/** Projective transform between four point pairs, and perspective correction of a plate quad into a flat rectangle. */
internal object PerspectiveRectifier {

    /** 3x3 homography (h0..h7, h8 = 1) mapping each [from] point to its [to] point; null when degenerate. */
    fun solve(from: List<PlatePoint>, to: List<PlatePoint>): DoubleArray? {
        val a = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val x = from[i].x.toDouble()
            val y = from[i].y.toDouble()
            val u = to[i].x.toDouble()
            val v = to[i].y.toDouble()
            a[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
            a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
        }
        for (col in 0 until 8) {
            var pivot = col
            for (r in col + 1 until 8) if (abs(a[r][col]) > abs(a[pivot][col])) pivot = r
            if (abs(a[pivot][col]) < 1e-9) return null
            val swap = a[col]; a[col] = a[pivot]; a[pivot] = swap
            for (r in 0 until 8) {
                if (r == col) continue
                val f = a[r][col] / a[col][col]
                for (c in col..8) a[r][c] -= f * a[col][c]
            }
        }
        return DoubleArray(8) { a[it][8] / a[it][it] }
    }

    fun apply(h: DoubleArray, x: Double, y: Double): PlatePoint {
        val den = h[6] * x + h[7] * y + 1.0
        return PlatePoint(((h[0] * x + h[1] * y + h[2]) / den).toFloat(), ((h[3] * x + h[4] * y + h[5]) / den).toFloat())
    }

    /** Samples [quad] of [src] (bilinear) into an [outWidth] x [outHeight] upright rectangle. */
    fun rectify(src: PixelImage, quad: PlateQuad, outWidth: Int, outHeight: Int): PixelImage? {
        val rect = listOf(
            PlatePoint(0f, 0f), PlatePoint(outWidth - 1f, 0f),
            PlatePoint(outWidth - 1f, outHeight - 1f), PlatePoint(0f, outHeight - 1f)
        )
        val h = solve(rect, listOf(quad.topLeft, quad.topRight, quad.bottomRight, quad.bottomLeft)) ?: return null
        val maxX = (src.width - 1).toDouble()
        val maxY = (src.height - 1).toDouble()
        val out = IntArray(outWidth * outHeight)
        for (y in 0 until outHeight) for (x in 0 until outWidth) {
            val den = h[6] * x + h[7] * y + 1.0
            val u = ((h[0] * x + h[1] * y + h[2]) / den).coerceIn(0.0, maxX)
            val v = ((h[3] * x + h[4] * y + h[5]) / den).coerceIn(0.0, maxY)
            val x0 = u.toInt()
            val y0 = v.toInt()
            val x1 = min(x0 + 1, src.width - 1)
            val y1 = min(y0 + 1, src.height - 1)
            val fx = (u - x0).toFloat()
            val fy = (v - y0).toFloat()
            var argb = 0xFF shl 24
            for (shift in intArrayOf(16, 8, 0)) {
                fun ch(px: Int, py: Int) = ((src.argb[py * src.width + px] shr shift) and 0xFF).toFloat()
                val top = ch(x0, y0) * (1 - fx) + ch(x1, y0) * fx
                val bottom = ch(x0, y1) * (1 - fx) + ch(x1, y1) * fx
                argb = argb or ((top * (1 - fy) + bottom * fy).toInt().coerceIn(0, 255) shl shift)
            }
            out[y * outWidth + x] = argb
        }
        return PixelImage(outWidth, outHeight, out)
    }
}

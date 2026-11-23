package com.alpr.platesdk

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Glyph-like ink blobs inside an upright plate crop, and the "does this carry a registration number" score built on them. */
internal object PlateCharacterStructure {

    /** Character-sized blobs (tall, narrow) with boxes in the coordinates of [crop]. Empty when the ink share is implausible. */
    fun glyphs(crop: PixelImage): List<PlateBox> {
        val w = crop.width
        val h = crop.height
        val marginX = (w * 0.06f).toInt()
        val marginY = (h * 0.10f).toInt()
        val iw = w - 2 * marginX
        val ih = h - 2 * marginY
        if (iw < 8 || ih < 8) return emptyList()

        val brightness = FloatArray(iw * ih)
        for (y in 0 until ih) for (x in 0 until iw) brightness[y * iw + x] = Hsv.luma(crop.argb[(y + marginY) * w + x + marginX]) / 255f
        val median = brightness.copyOf().also { it.sort() }[brightness.size / 2]
        val ink = BooleanArray(iw * ih) { abs(brightness[it] - median) >= INK_CONTRAST }
        val share = ink.count { it }.toFloat() / ink.size
        if (share < MIN_INK_SHARE || share > MAX_INK_SHARE) return emptyList()

        val seen = BooleanArray(iw * ih)
        val stack = IntArray(iw * ih)
        val out = ArrayList<PlateBox>()
        for (start in ink.indices) {
            if (!ink[start] || seen[start]) continue
            var sp = 0
            stack[sp++] = start
            seen[start] = true
            var minX = Int.MAX_VALUE; var maxX = -1; var minY = Int.MAX_VALUE; var maxY = -1
            while (sp > 0) {
                val p = stack[--sp]
                val x = p % iw
                val y = p / iw
                minX = min(minX, x); maxX = max(maxX, x); minY = min(minY, y); maxY = max(maxY, y)
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = x + dx
                    val ny = y + dy
                    if (nx < 0 || ny < 0 || nx >= iw || ny >= ih) continue
                    val q = ny * iw + nx
                    if (ink[q] && !seen[q]) { seen[q] = true; stack[sp++] = q }
                }
            }
            val bh = maxY - minY + 1
            val bw = maxX - minX + 1
            if (bh >= MIN_HEIGHT * ih && bh <= MAX_HEIGHT * ih && bw >= 2 && bw <= MAX_WIDTH * iw) {
                out += PlateBox(minX + marginX, minY + marginY, maxX + 1 + marginX, maxY + 1 + marginY)
            }
        }
        return out
    }

    /** 0 when the candidate does not look like it carries a registration number, else min(1, characters / 6). */
    fun score(crop: PixelImage): Float {
        val glyphs = glyphs(crop)
        if (glyphs.size < MIN_CHARACTERS) return 0f
        val heights = glyphs.map { it.bottom - it.top }
        val centers = glyphs.map { (it.top + it.bottom) / 2f }
        val medianHeight = heights.sorted()[heights.size / 2]
        val medianCenter = centers.sorted()[centers.size / 2]
        val ih = crop.height - 2 * (crop.height * 0.10f).toInt()
        val inRow = heights.indices.count {
            heights[it] >= medianHeight / 1.5f && heights[it] <= medianHeight * 1.5f && abs(centers[it] - medianCenter) <= ROW_TOLERANCE * ih
        }
        return if (inRow >= MIN_CHARACTERS) min(1f, inRow / 6f) else 0f
    }

    private const val INK_CONTRAST = 0.30f
    private const val MIN_INK_SHARE = 0.03f
    private const val MAX_INK_SHARE = 0.50f
    private const val MIN_HEIGHT = 0.22f
    private const val MAX_HEIGHT = 0.95f
    private const val MAX_WIDTH = 0.35f
    private const val ROW_TOLERANCE = 0.20f
    private const val MIN_CHARACTERS = 4
}

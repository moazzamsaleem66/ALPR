package com.alpr.platesdk

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Regions of an upright Kuwait plate crop, in crop pixels. */
class PlateTextRegions(
    /** Padded box around the prefix glyphs; null when the glyph groups do not show a separate prefix. */
    val prefix: PlateBox?,
    /** Padded box around the main registration glyphs. */
    val registration: PlateBox,
    /** Glyphs segmented in the prefix group. Merged (touching) glyphs undercount, broken ones overcount: evidence, not truth. */
    val prefixGlyphs: Int,
    val registrationGlyphs: Int,
    val twoRows: Boolean
)

/**
 * Finds where the prefix and the registration number are, from the ink blobs of the rectified plate: glyphs on one
 * row with one clearly larger gap (prefix | number), or a short top row above a longer bottom row. The glyph counts
 * tell the OCR stage how many characters to expect, so a prefix read as "9" while two glyphs are there is not accepted.
 *
 * shortcut: assumes a prefix has 1-2 glyphs and the registration number at least 3 (the layout of the two supplied
 * sample plates); other Kuwait layouts need confirming on real photos.
 */
object PlateGlyphLayout {
    private const val MAX_PREFIX_GLYPHS = 2
    private const val MIN_REGISTRATION_GLYPHS = 3
    private const val SPLIT_GAP_RATIO = 2.0f
    private const val MIN_SPLIT_GAP_OF_HEIGHT = 0.30f
    private const val PAD_X = 0.20f
    private const val PAD_Y = 0.15f

    fun find(crop: PixelImage): PlateTextRegions? {
        val glyphs = PlateCharacterStructure.glyphs(crop)
        if (glyphs.size < MIN_REGISTRATION_GLYPHS) return null
        val medianHeight = glyphs.map { it.bottom - it.top }.sorted()[glyphs.size / 2]

        // Rows of similar-height glyphs, top to bottom.
        val rows = ArrayList<MutableList<PlateBox>>()
        for (g in glyphs.sortedBy { it.top + it.bottom }) {
            val row = rows.lastOrNull()
            if (row != null && abs(centerY(g) - centerY(row.first())) <= medianHeight / 2f) row += g else rows += mutableListOf(g)
        }
        val tall = rows.map { r -> r.filter { (it.bottom - it.top) >= medianHeight / 1.5f }.sortedBy { it.left } }
            .filter { it.isNotEmpty() }
        if (tall.isEmpty()) return null

        if (tall.size >= 2) {
            val top = tall[0]
            val bottom = tall.drop(1).maxByOrNull { it.size }!!
            if (top.size in 1..MAX_PREFIX_GLYPHS && bottom.size >= MIN_REGISTRATION_GLYPHS) {
                return regions(crop, top, bottom, twoRows = true)
            }
        }
        val main = tall.maxByOrNull { it.size }!!
        if (main.size < MIN_REGISTRATION_GLYPHS) return null
        val split = splitIndex(main, medianHeight)
        return if (split != null && split in 1..MAX_PREFIX_GLYPHS && main.size - split >= MIN_REGISTRATION_GLYPHS) {
            regions(crop, main.subList(0, split), main.subList(split, main.size), twoRows = false)
        } else {
            PlateTextRegions(null, padded(crop, main), 0, main.size, twoRows = false)
        }
    }

    /** Index where the largest gap starts a new group, or null when no gap stands out from the in-group spacing. */
    private fun splitIndex(row: List<PlateBox>, medianHeight: Int): Int? {
        if (row.size < 4) return null
        val gaps = (0 until row.size - 1).map { row[it + 1].left - row[it].right }
        val largest = gaps.indices.maxByOrNull { gaps[it] }!!
        val others = gaps.filterIndexed { i, _ -> i != largest }.sorted()
        val typical = max(1, others[others.size / 2])
        return if (gaps[largest] >= SPLIT_GAP_RATIO * typical && gaps[largest] >= MIN_SPLIT_GAP_OF_HEIGHT * medianHeight) largest + 1 else null
    }

    private fun regions(crop: PixelImage, prefix: List<PlateBox>, registration: List<PlateBox>, twoRows: Boolean) =
        PlateTextRegions(padded(crop, prefix), padded(crop, registration), prefix.size, registration.size, twoRows)

    private fun padded(crop: PixelImage, boxes: List<PlateBox>): PlateBox {
        val l = boxes.minOf { it.left }
        val t = boxes.minOf { it.top }
        val r = boxes.maxOf { it.right }
        val b = boxes.maxOf { it.bottom }
        val h = b - t
        val px = (h * PAD_X).toInt()
        val py = (h * PAD_Y).toInt()
        return PlateBox(max(0, l - px), max(0, t - py), min(crop.width, r + px), min(crop.height, b + py))
    }

    private fun centerY(b: PlateBox) = (b.top + b.bottom) / 2f
}

package com.alpr.platesdk

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal class PlateColorReport(
    val background: PlateColor,
    /** Null when the character pixels cannot be isolated reliably. */
    val textColor: PlateColor?,
    val redBottomBand: Boolean,
    val geometry: PlateGeometryMeasure?
)

/**
 * Background color, character color and red band of a plate crop (ideally the perspective-corrected one).
 *
 * Only the plate interior is read (borders, screws and the surroundings are cut off by the margins). Characters are
 * separated from the background by their contrast with the local background brightness, which is measured per grid
 * cell, so a shadow across the plate does not turn the shaded half into "text".
 *
 * shortcut: HSV thresholds are unverified on real Kuwait plates and beige/pink/orange/purple are the easiest to
 * confuse with warm-lit white; tune with training/scripts/score_scans.py once real scans exist.
 */
internal object PlateColorAnalysis {
    private const val MAX_DIM = 400
    private const val GRID_COLS = 8
    private const val GRID_ROWS = 2
    private const val BINS = 64
    private const val INK_CONTRAST = 0.30f
    private const val DARK_INK_VALUE = 0.40f
    private const val DARK_INK_SATURATION = 0.70f
    private const val LIGHT_INK_VALUE = 0.75f
    private const val LIGHT_INK_SATURATION = 0.25f

    fun analyze(source: PixelImage, withGeometry: Boolean = false): PlateColorReport {
        val image = source.shrunk(MAX_DIM).first
        val w = image.width
        val h = image.height
        val n = w * h
        val marginX = max(2, w * 8 / 100)
        val marginY = max(2, h * 12 / 100)
        val innerW = w - 2 * marginX
        val innerH = h - 2 * marginY
        if (innerW < 4 || innerH < 4) return PlateColorReport(PlateColor.UNKNOWN, null, false, null)

        val hsv = FloatArray(3)
        val hue = FloatArray(n)
        val sat = FloatArray(n)
        val value = FloatArray(n)
        for (i in 0 until n) {
            Hsv.convert(image.argb[i], hsv)
            hue[i] = hsv[0]; sat[i] = hsv[1]; value[i] = hsv[2]
        }
        // Brightness is normalized per grid cell (p90 of the cell), so a shadow over half the plate does not
        // turn that half into "gray"; hue and saturation are untouched.
        fun gridCell(x: Int, y: Int) = min(GRID_ROWS - 1, y * GRID_ROWS / h) * GRID_COLS + min(GRID_COLS - 1, x * GRID_COLS / w)
        val cellValues = Array(GRID_COLS * GRID_ROWS) { ArrayList<Float>() }
        for (y in 0 until h) for (x in 0 until w) cellValues[gridCell(x, y)].add(value[y * w + x])
        val cellGain = FloatArray(cellValues.size) { c ->
            val values = cellValues[c].toFloatArray()
            if (values.isEmpty()) 1f else {
                values.sort()
                val p90 = values[min(values.size - 1, values.size * 90 / 100)]
                if (p90 >= 0.35f) min(1f / p90, 2.2f) else 1f
            }
        }
        val brightness = FloatArray(n) { min(1f, value[it] * cellGain[gridCell(it % w, it / w)]) }
        val cls = IntArray(n) { PlateColors.classify(hue[it], sat[it], brightness[it]).ordinal }

        // Local background brightness: median per grid cell of the interior.
        val histogram = IntArray(GRID_COLS * GRID_ROWS * BINS)
        fun cell(x: Int, y: Int) =
            min(GRID_ROWS - 1, (y - marginY) * GRID_ROWS / innerH) * GRID_COLS + min(GRID_COLS - 1, (x - marginX) * GRID_COLS / innerW)
        for (y in marginY until h - marginY) for (x in marginX until w - marginX) {
            histogram[cell(x, y) * BINS + min(BINS - 1, (brightness[y * w + x] * BINS).toInt())]++
        }
        val cellMedian = FloatArray(GRID_COLS * GRID_ROWS) { c ->
            val total = (0 until BINS).sumOf { histogram[c * BINS + it] }
            var seen = 0
            var bin = 0
            while (bin < BINS - 1 && seen + histogram[c * BINS + bin] < (total + 1) / 2) seen += histogram[c * BINS + bin++]
            (bin + 0.5f) / BINS
        }

        val counts = IntArray(PlateColor.values().size)
        var nonInk = 0
        val inkContrast = FloatArray(innerW * innerH)
        val inkHue = FloatArray(innerW * innerH)
        val inkSat = FloatArray(innerW * innerH)
        val inkBright = FloatArray(innerW * innerH)
        var inkCount = 0
        for (y in marginY until h - marginY) for (x in marginX until w - marginX) {
            val i = y * w + x
            val contrast = abs(brightness[i] - cellMedian[cell(x, y)])
            if (contrast >= INK_CONTRAST) {
                inkContrast[inkCount] = contrast
                inkHue[inkCount] = hue[i]
                inkSat[inkCount] = sat[i]
                inkBright[inkCount++] = brightness[i]
            } else {
                counts[cls[i]]++
                nonInk++
            }
        }

        // A plate always carries characters: without them the crop is a blank surface (or a wrong box) and its
        // color says nothing about a plate.
        val hasCharacters = inkCount >= max(30, innerW * innerH * 2 / 100)
        val background = if (nonInk < 20 || !hasCharacters) PlateColor.UNKNOWN else detectBackground(counts, nonInk)
        val text = if (background == PlateColor.UNKNOWN) null else textColor(inkContrast, inkHue, inkSat, inkBright, inkCount, innerW * innerH)
        return PlateColorReport(
            background = background,
            textColor = text,
            redBottomBand = hasRedBottomBand(cls, w, h),
            geometry = if (withGeometry && background != PlateColor.UNKNOWN) geometry(cls, background, w, h) else null
        )
    }

    private fun detectBackground(counts: IntArray, total: Int): PlateColor {
        fun ratio(color: PlateColor) = counts[color.ordinal] / total.toFloat()
        val white = ratio(PlateColor.WHITE)
        val black = ratio(PlateColor.BLACK)
        val yellow = ratio(PlateColor.YELLOW)
        val red = ratio(PlateColor.RED)
        val blue = ratio(PlateColor.BLUE)
        val green = ratio(PlateColor.GREEN)
        val pink = ratio(PlateColor.PINK)
        val orange = ratio(PlateColor.ORANGE)
        val purple = ratio(PlateColor.PURPLE)
        val beige = ratio(PlateColor.BEIGE)
        val colorful = yellow + red + blue + green + pink + orange + purple + beige

        if (pink >= 0.35f && pink > white) return PlateColor.PINK
        if (red >= 0.14f && red >= white * 0.55f) return PlateColor.RED
        if (orange >= 0.30f && orange > white) return PlateColor.ORANGE
        if (yellow >= 0.18f && yellow >= white * 0.70f) return PlateColor.YELLOW
        if (purple >= 0.30f && purple > white) return PlateColor.PURPLE
        if (beige >= 0.35f && beige > white) return PlateColor.BEIGE
        if (blue >= 0.10f && blue >= white * 0.32f) return PlateColor.BLUE
        if (green >= 0.16f && green >= white * 0.70f) return PlateColor.GREEN
        if (white >= 0.48f) return PlateColor.WHITE
        if (black >= 0.55f && white <= 0.30f && colorful < 0.10f) return PlateColor.BLACK
        if (colorful >= 0.24f) {
            return mapOf(
                PlateColor.RED to red, PlateColor.YELLOW to yellow, PlateColor.BLUE to blue, PlateColor.GREEN to green,
                PlateColor.PINK to pink, PlateColor.ORANGE to orange, PlateColor.PURPLE to purple, PlateColor.BEIGE to beige
            ).maxByOrNull { it.value }!!.key
        }
        return PlateColor.UNKNOWN
    }

    /**
     * Color of the glyph cores: the most contrasting ink pixels, averaged. Per-pixel classification is not used because
     * real black glyphs are dark gray with a tint of the background (blur, JPEG, yellow bleed) and fall outside any
     * strict "black" range: that is how black characters on a yellow plate used to come out as Unknown.
     */
    private fun textColor(contrast: FloatArray, hue: FloatArray, sat: FloatArray, bright: FloatArray, count: Int, interior: Int): PlateColor? {
        if (count < max(30, interior * 2 / 100)) return null
        val sorted = contrast.copyOf(count).also { it.sort() }
        val threshold = sorted[(count * 0.6f).toInt().coerceAtMost(count - 1)]
        var n = 0
        var sumV = 0f
        var sumS = 0f
        var sumX = 0.0
        var sumY = 0.0
        for (i in 0 until count) if (contrast[i] >= threshold) {
            n++
            sumV += bright[i]
            sumS += sat[i]
            sumX += kotlin.math.cos(Math.toRadians(hue[i].toDouble())) * sat[i]
            sumY += kotlin.math.sin(Math.toRadians(hue[i].toDouble())) * sat[i]
        }
        if (n == 0) return null
        val v = sumV / n
        val s = sumS / n
        val h = ((Math.toDegrees(kotlin.math.atan2(sumY, sumX)) + 360.0) % 360.0).toFloat()
        return when {
            v < DARK_INK_VALUE && s < DARK_INK_SATURATION -> PlateColor.BLACK
            v > LIGHT_INK_VALUE && s < LIGHT_INK_SATURATION -> PlateColor.WHITE
            else -> PlateColors.classify(h, s, v).takeIf { it != PlateColor.UNKNOWN }
        }
    }

    /** Diplomatic plates carry a red band along the bottom edge. */
    private fun hasRedBottomBand(cls: IntArray, w: Int, h: Int): Boolean {
        if (w < 8 || h < 8) return false
        var total = 0
        var red = 0
        for (y in h - max(2, h * 15 / 100) until h) for (x in w / 10 until w * 9 / 10) {
            total++
            if (cls[y * w + x] == PlateColor.RED.ordinal) red++
        }
        return total > 0 && red.toFloat() / total >= 0.5f
    }

    private fun geometry(cls: IntArray, background: PlateColor, w: Int, h: Int): PlateGeometryMeasure? {
        val mask = BooleanArray(w * h) { cls[it] == background.ordinal }
        val (quad, coverage) = PlateGeometry.findQuad(mask, w, h) ?: return null
        return PlateGeometry.measure(quad, coverage)
    }
}

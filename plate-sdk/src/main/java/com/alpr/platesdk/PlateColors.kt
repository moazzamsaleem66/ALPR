package com.alpr.platesdk

import kotlin.math.min

/** Pixel color classes shared by the plate localizer and the color analysis. All thresholds are unverified on real Kuwait plates. */
internal object PlateColors {

    fun classify(hue: Float, sat: Float, value: Float): PlateColor = when {
        value > 0.82f && sat < 0.18f -> PlateColor.WHITE
        value < 0.26f && sat < 0.34f -> PlateColor.BLACK
        // White under a warm (yellowish) light cast.
        value > 0.82f && sat < 0.26f && hue in 40f..75f -> PlateColor.WHITE
        // Pink is pale magenta-red. Warm sunlight on white sits at hue 15-40, so it is not matched.
        hue in 320f..358f && sat in 0.15f..0.50f && value > 0.60f -> PlateColor.PINK
        (hue <= 12f || hue >= 346f) && sat > 0.50f && value > 0.18f -> PlateColor.RED
        hue in 12f..38f && sat > 0.55f && value > 0.50f -> PlateColor.ORANGE
        hue in 38f..78f && sat > 0.40f && value > 0.30f -> PlateColor.YELLOW
        hue in 25f..50f && sat in 0.20f..0.45f && value >= 0.55f -> PlateColor.BEIGE
        hue in 250f..320f && sat > 0.25f && value > 0.25f -> PlateColor.PURPLE
        hue in 160f..250f && sat > 0.10f && value > 0.25f -> PlateColor.BLUE
        hue in 80f..165f && sat > 0.22f && value > 0.20f -> PlateColor.GREEN
        else -> PlateColor.UNKNOWN
    }

    /**
     * Lifts shadowed images: scales brightness so the bright areas read as bright. Hue and saturation are untouched.
     * A very dark image (black plate, weak text) is not amplified into "white".
     */
    fun brightnessGain(values: FloatArray): Float {
        if (values.isEmpty()) return 1f
        val sorted = values.copyOf().also { it.sort() }
        val p95 = sorted[min(sorted.size - 1, sorted.size * 95 / 100)]
        return if (p95 >= 0.35f) min(1f / p95, 2.2f) else 1f
    }
}

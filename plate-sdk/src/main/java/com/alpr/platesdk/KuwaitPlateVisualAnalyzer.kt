package com.alpr.platesdk

import android.graphics.Bitmap
import android.graphics.Color

class KuwaitPlateVisualAnalyzer : PlateVisualAnalyzer {

    override fun analyze(
        plateBitmap: Bitmap?,
        rawText: String?,
        country: GccCountry?
    ): PlateVisualAttributes {
        val color = detectPlateColor(plateBitmap)
        val category = detectCategoryType(color, rawText, country)
        return PlateVisualAttributes(
            plateColor = color,
            categoryType = category
        )
    }

    private fun detectPlateColor(plateBitmap: Bitmap?): PlateColor? {
        if (plateBitmap == null || plateBitmap.width == 0 || plateBitmap.height == 0) return null

        val sampleStepX = maxOf(1, plateBitmap.width / 24)
        val sampleStepY = maxOf(1, plateBitmap.height / 12)
        var samples = 0
        var redTotal = 0L
        var greenTotal = 0L
        var blueTotal = 0L

        for (y in 0 until plateBitmap.height step sampleStepY) {
            for (x in 0 until plateBitmap.width step sampleStepX) {
                val pixel = plateBitmap.getPixel(x, y)
                redTotal += Color.red(pixel)
                greenTotal += Color.green(pixel)
                blueTotal += Color.blue(pixel)
                samples++
            }
        }

        if (samples == 0) return null

        val avgR = (redTotal / samples).toInt()
        val avgG = (greenTotal / samples).toInt()
        val avgB = (blueTotal / samples).toInt()

        val hsv = FloatArray(3)
        Color.RGBToHSV(avgR, avgG, avgB, hsv)
        val hue = hsv[0]
        val sat = hsv[1]
        val value = hsv[2]

        if (value > 0.82f && sat < 0.18f) return PlateColor.WHITE
        if (value < 0.20f && sat < 0.30f) return PlateColor.BLACK
        if (hue in 35f..72f && sat > 0.25f) return PlateColor.YELLOW
        if ((hue in 0f..15f || hue > 345f) && sat > 0.24f) return PlateColor.RED
        if (hue in 175f..255f && sat > 0.22f) return PlateColor.BLUE
        if (hue in 80f..165f && sat > 0.22f) return PlateColor.GREEN
        return PlateColor.UNKNOWN
    }

    private fun detectCategoryType(
        color: PlateColor?,
        rawText: String?,
        country: GccCountry?
    ): PlateCategoryType {
        val text = rawText.orEmpty().uppercase()

        if ("TAXI" in text || "اجرة" in text || "أجرة" in text) return PlateCategoryType.TAXI
        if ("DIPLO" in text || "DIPLOMATIC" in text || "هيئة" in text) return PlateCategoryType.DIPLOMATIC
        if ("POLICE" in text || "حكومي" in text || "GOV" in text) return PlateCategoryType.GOVERNMENT

        return when (country) {
            GccCountry.KUWAIT -> when (color) {
                PlateColor.WHITE -> PlateCategoryType.PRIVATE
                PlateColor.YELLOW -> PlateCategoryType.COMMERCIAL
                PlateColor.RED -> PlateCategoryType.DIPLOMATIC
                PlateColor.BLUE, PlateColor.GREEN -> PlateCategoryType.GOVERNMENT
                else -> PlateCategoryType.UNKNOWN
            }
            else -> when (color) {
                PlateColor.WHITE -> PlateCategoryType.PRIVATE
                PlateColor.YELLOW -> PlateCategoryType.COMMERCIAL
                PlateColor.RED -> PlateCategoryType.DIPLOMATIC
                PlateColor.BLUE, PlateColor.GREEN -> PlateCategoryType.GOVERNMENT
                else -> PlateCategoryType.UNKNOWN
            }
        }
    }
}

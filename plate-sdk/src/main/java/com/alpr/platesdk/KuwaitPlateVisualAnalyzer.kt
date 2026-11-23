package com.alpr.platesdk

import android.graphics.Bitmap

/**
 * Plate background color, character color, red bottom band and (for axis-aligned detector crops) corner geometry.
 * It deliberately returns no category: category needs more than color (see [KuwaitPlateClassifier]).
 * The measurements live in [PlateColorAnalysis], which has no Android dependency and is unit-tested.
 */
class KuwaitPlateVisualAnalyzer : PlateVisualAnalyzer {

    override fun analyze(
        plateBitmap: Bitmap?,
        rawText: String?,
        country: GccCountry?
    ): PlateVisualAttributes {
        if (plateBitmap == null || plateBitmap.width == 0 || plateBitmap.height == 0) {
            return PlateVisualAttributes(plateColor = null, categoryType = null)
        }
        val report = PlateColorAnalysis.analyze(plateBitmap.toPixelImage(MAX_DIM), withGeometry = true)
        return PlateVisualAttributes(
            plateColor = report.background,
            categoryType = null,
            textColor = report.textColor,
            redBottomBand = report.redBottomBand,
            geometry = report.geometry
        )
    }

    private companion object {
        const val MAX_DIM = 400
    }
}

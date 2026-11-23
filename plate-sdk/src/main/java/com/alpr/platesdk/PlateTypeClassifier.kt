package com.alpr.platesdk

import kotlin.math.abs
import kotlin.math.ln

/** Physical plate format. Order is append-only (consumers may persist ordinals). */
enum class PlateType { LONG, SMALL, UNKNOWN, STANDARD, MOTORCYCLE }

/** Maps a measured aspect ratio to the documented Kuwait formats (52x11, 33.5x15.5, 33.5x8.5, 15.5x15.5 cm). */
object PlateTypeClassifier {
    // shortcut: +-10% around each documented ratio is a starting point; tune on rectified real detections.
    private val TOLERANCE = ln(1.10f)

    fun fromAspect(aspect: Float): PlateType {
        if (aspect <= 0f || aspect.isNaN()) return PlateType.UNKNOWN
        // Every documented format whose ratio could explain the measurement; two candidates means the ratio cannot decide.
        val fits = KuwaitPlateSpecs.shapeDimensions.filter { abs(ln(aspect / it.value.aspect)) <= TOLERANCE }
        return fits.keys.singleOrNull() ?: PlateType.UNKNOWN
    }

    /**
     * Shape from the plate's own corners. Strong perspective or a mask that barely covers the crop gives Unknown,
     * because the ratio would describe the viewing angle instead of the plate.
     */
    fun fromGeometry(measure: PlateGeometryMeasure?): PlateType {
        if (measure == null) return PlateType.UNKNOWN
        if (measure.perspectiveSkew > PlateGeometry.MAX_RELIABLE_SKEW || measure.coverage < PlateGeometry.MIN_COVERAGE) {
            return PlateType.UNKNOWN
        }
        return fromAspect(measure.aspect)
    }
}

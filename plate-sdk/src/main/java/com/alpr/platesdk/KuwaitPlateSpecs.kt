package com.alpr.platesdk

data class PlateDimensionsCm(val widthCm: Float, val heightCm: Float) {
    val aspect: Float get() = widthCm / heightCm
}

/**
 * One documented Kuwait plate variant.
 *
 * Source for every value: the Kuwait MOI plate table as reproduced on Wikipedia, "Vehicle registration plates
 * of Kuwait" (a stub citing moi.gov.kw/gdt/plate). A `null`/empty field means the page documents nothing for it:
 * treat as Unverified, never fill it in.
 */
data class KuwaitPlateSpec(
    val id: String,
    val category: PlateCategoryType,
    val englishName: String,
    val background: PlateColor,
    val textColor: PlateColor,
    val redBottomBand: Boolean = false,
    val dimensions: List<PlateDimensionsCm>,
    /** Documented vehicle-type code range; null = not documented. */
    val codes: IntRange? = null,
    /** Text printed on the plate that identifies this variant (not the shared "State of Kuwait" header). */
    val arabicText: List<String> = emptyList(),
    val englishText: List<String> = emptyList(),
    /** Broader variant this one specializes (e.g. Taxi refines Public). */
    val refines: PlateCategoryType? = null
) {
    /** Physical formats this variant is documented in. */
    val shapes: Set<PlateType> get() = dimensions.mapNotNull { KuwaitPlateSpecs.shapeOf(it) }.toSet()
}

object KuwaitPlateSpecs {
    val LONG = PlateDimensionsCm(52.0f, 11.0f)
    val STANDARD = PlateDimensionsCm(33.5f, 15.5f)
    val SMALL = PlateDimensionsCm(33.5f, 8.5f)
    val MOTORCYCLE = PlateDimensionsCm(15.5f, 15.5f)

    /** Shape names are ours: the page only lists sizes (cm). 52x11 = Long, 33.5x15.5 = Standard, 33.5x8.5 = Small, 15.5x15.5 = Motorcycle. */
    val shapeDimensions: Map<PlateType, PlateDimensionsCm> = mapOf(
        PlateType.LONG to LONG,
        PlateType.STANDARD to STANDARD,
        PlateType.SMALL to SMALL,
        PlateType.MOTORCYCLE to MOTORCYCLE
    )

    fun shapeOf(dimensions: PlateDimensionsCm): PlateType? =
        shapeDimensions.entries.firstOrNull { it.value == dimensions }?.key

    private val ALL_THREE = listOf(STANDARD, LONG, SMALL)

    val all: List<KuwaitPlateSpec> = listOf(
        KuwaitPlateSpec("private", PlateCategoryType.PRIVATE, "Private", PlateColor.WHITE, PlateColor.BLACK,
            dimensions = ALL_THREE, codes = 1..89),
        KuwaitPlateSpec("motorcycle", PlateCategoryType.MOTORCYCLE, "Motorcycle", PlateColor.WHITE, PlateColor.BLACK,
            dimensions = listOf(MOTORCYCLE), codes = 1..10, arabicText = listOf("دراجة")),
        KuwaitPlateSpec("public", PlateCategoryType.PUBLIC, "Public", PlateColor.YELLOW, PlateColor.BLACK,
            dimensions = ALL_THREE, codes = 90..99),
        KuwaitPlateSpec("public_transport", PlateCategoryType.PUBLIC_TRANSPORT, "Public Transportations", PlateColor.YELLOW, PlateColor.BLACK,
            dimensions = listOf(STANDARD), codes = 91..91, refines = PlateCategoryType.PUBLIC),
        KuwaitPlateSpec("public_bus", PlateCategoryType.PUBLIC_BUS, "Public Buses", PlateColor.YELLOW, PlateColor.BLACK,
            dimensions = listOf(STANDARD), codes = 92..92, refines = PlateCategoryType.PUBLIC),
        KuwaitPlateSpec("taxi", PlateCategoryType.TAXI, "Public Taxis", PlateColor.YELLOW, PlateColor.BLACK,
            dimensions = listOf(STANDARD), codes = 93..93, refines = PlateCategoryType.PUBLIC),
        KuwaitPlateSpec("public_goods_export", PlateCategoryType.PUBLIC_GOODS_EXPORT, "Public Goods Exportation", PlateColor.YELLOW, PlateColor.BLACK,
            dimensions = listOf(STANDARD), codes = 95..95, refines = PlateCategoryType.PUBLIC),
        KuwaitPlateSpec("police", PlateCategoryType.POLICE, "Police", PlateColor.BLACK, PlateColor.WHITE,
            dimensions = listOf(STANDARD), arabicText = listOf("شرطة"), englishText = listOf("POLICE")),
        KuwaitPlateSpec("police_motorcycle", PlateCategoryType.POLICE_MOTORCYCLE, "Police Motorcycle", PlateColor.BLACK, PlateColor.WHITE,
            dimensions = listOf(MOTORCYCLE), arabicText = listOf("شرطة"), englishText = listOf("POLICE")),
        KuwaitPlateSpec("government", PlateCategoryType.GOVERNMENT, "Government", PlateColor.BLUE, PlateColor.BLACK,
            dimensions = listOf(STANDARD), englishText = listOf("GOVERNMENT")),
        KuwaitPlateSpec("army", PlateCategoryType.ARMY, "Army", PlateColor.BEIGE, PlateColor.BLACK,
            dimensions = listOf(STANDARD), englishText = listOf("ARMY")),
        KuwaitPlateSpec("diplomatic", PlateCategoryType.DIPLOMATIC, "Corps Diplomatique", PlateColor.WHITE, PlateColor.BLUE,
            redBottomBand = true, dimensions = listOf(STANDARD), arabicText = listOf("هيئة دبلوماسية"), englishText = listOf("CD")),
        KuwaitPlateSpec("commercial", PlateCategoryType.COMMERCIAL, "Commercial", PlateColor.PINK, PlateColor.BLACK,
            dimensions = listOf(STANDARD)),
        KuwaitPlateSpec("temporary_customs", PlateCategoryType.TEMPORARY_CUSTOMS, "Temporary Customs", PlateColor.PURPLE, PlateColor.BLACK,
            dimensions = listOf(STANDARD)),
        KuwaitPlateSpec("construction", PlateCategoryType.CONSTRUCTION, "Construction", PlateColor.ORANGE, PlateColor.BLACK,
            dimensions = listOf(STANDARD)),
        KuwaitPlateSpec("national_guard", PlateCategoryType.NATIONAL_GUARD, "National Guard", PlateColor.GREEN, PlateColor.YELLOW,
            dimensions = listOf(STANDARD)),
        KuwaitPlateSpec("emiri_bureau", PlateCategoryType.EMIRI_BUREAU, "Emiri Bureau", PlateColor.BLUE, PlateColor.WHITE,
            dimensions = listOf(STANDARD)),
        KuwaitPlateSpec("export", PlateCategoryType.EXPORT, "Export", PlateColor.GREEN, PlateColor.BLACK,
            dimensions = listOf(STANDARD)),
        KuwaitPlateSpec("emiri_guard", PlateCategoryType.EMIRI_GUARD, "Emiri Guard", PlateColor.BLUE, PlateColor.WHITE,
            dimensions = listOf(STANDARD)),
        KuwaitPlateSpec("fire_service", PlateCategoryType.FIRE_SERVICE, "General Firefighting", PlateColor.RED, PlateColor.BLACK,
            dimensions = listOf(STANDARD), arabicText = listOf("الإطفاء العام"), englishText = listOf("FIRE"))
    )

    /** Text printed on every regular plate ("State of Kuwait"); evidence of country, not of category. */
    val countryArabicText = "دولة الكويت"

    fun byCategory(category: PlateCategoryType): KuwaitPlateSpec? = all.firstOrNull { it.category == category }
}

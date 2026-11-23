# plate-sdk

Android ANPR SDK module packaged as AAR.

## Current state
- Public API and pipeline interfaces are ready (`PlateDetector`, `OcrEngine`, `PlatePostProcessor`).
- Bundled ML Kit OCR runs offline (`MlKitOcrEngine`).
- `TflitePlateDetector` supports flat detection rows and multi-output SSD models.
- Kuwait-focused normalization is available:
  - Arabic/English character normalization
  - normalized text variants for OCR confusion handling
  - per-character token breakdown
  - plate color and category type inference

## Minimal integration

```kotlin
val detector = TflitePlateDetector(
    context = appContext,
    config = TflitePlateDetectorConfig(
        modelAssetPath = "models/plate_detector.tflite",
        inputWidth = 256,
        inputHeight = 256,
        scoreThreshold = 0.50f,
        ssdOutputConfig = SsdTfliteOutputConfig(
            boxesOutputIndex = 2,
            classesOutputIndex = 0,
            scoresOutputIndex = 3,
            countOutputIndex = 1,
            targetClassIndex = 1
        )
    )
)

val sdk = AlprSdk.create(
    AlprSdkConfig(
        detector = detector,
        ocrEngine = MlKitOcrEngine()
    )
)

val result = sdk.recognize(bitmap)
```

If your detector model output format differs, pass your own `TfliteOutputParser`.

Useful fields in `PlateResult` for Kuwait analysis:
- `plateNumber`
- `plateColor`
- `categoryType`
- `normalizedVariants`
- `characterTokens`

## Build AAR

```bash
./gradlew :plate-sdk:assembleRelease
```

AAR output:

`plate-sdk/build/outputs/aar/plate-sdk-release.aar`

## Demo app in this project

The `:app` module now includes a CameraX test screen that calls the SDK on live frames:
- launcher activity: `com.example.alpr.MainActivity`
- preview + live result text
- gallery image recognition
- runtime camera permission handling
- bundled Apache-2.0 close-range plate detector under `app/src/main/assets/models`

The bundled detector is a functional baseline, not a Kuwait accuracy claim. Its
documented limits and checksum are in `app/src/main/assets/models/README.md`.

## Kuwait plate specification and classification

- `KuwaitPlateSpecs` holds the 20 documented variants (colors, sizes in cm, codes, identifying text) from the MOI table as
  reproduced on Wikipedia. Empty/null fields are Unverified, never filled in.
- `PlateTypeClassifier.fromGeometry` classifies Long/Standard/Small/Motorcycle from the measured plate quad and returns
  `UNKNOWN` under strong perspective skew; a detector class, when the model has one, wins.
- `KuwaitPlateClassifier` decides the category from background, text color, red band, shape, printed text and (opt-in,
  `AlprSdkConfig.treatPrefixAsVehicleCode`) the code. Color alone never decides; ties give `UNKNOWN`.
- New `PlateResult` fields (all appended, defaults keep old callers working): `normalizedPlateNumber`, `plateTextColor`,
  `detectedArabicText`, `detectedEnglishText`, `recognitionConfidence`, `classificationConfidence`; aliases
  `plateBackgroundColor` and `plateCategory`.
- Arabic text is only returned if the OCR engine reads it. The default ML Kit Latin recognizer does not read Arabic script.

## Plate localization without a model

When the detector returns no box (or none is configured), `AlprSdk` runs `ClassicalPlateLocalizer`: plate-colored regions,
corner quadrilateral, rectangularity / aspect / border-edge checks, character-like content check, then perspective correction.
`PlateResult.localizationSource` is `MODEL`, `IMAGE_PROCESSING` or `NONE`; `localizationQuality` is a heuristic 0..1 for
image processing only (`detectionConfidence` stays model-only). Limits: a plate that merges with a same-colored surface is
missed, a sign with plate-like characters can pass, and a strong viewing angle makes the type `Unknown` by design.
Background and character color are measured on the rectified crop (`PlateColorAnalysis`).

## Prefix recognition

The prefix and the registration number are located from the rectified plate's glyph layout (`PlateGlyphLayout`), cropped
separately, upscaled and read with four preprocessing variants (original, contrast, adaptive threshold, thickened strokes).
`DigitSelector` lets the passes (and the whole-plate OCR) vote: digits only, no letter "correction", leading zeros kept, and a
prefix shorter than the segmented glyph count is `UNVERIFIED` and never merged into `plateNumber`
(`PlateResult.platePrefixStatus`). Log tag `AlprPrefix` (and `AlprOcr` for raw ML Kit output); debug builds save every crop the
OCR receives through `AlprSdkConfig.debugSink` (app: `scans/debug/`).

# plate-sdk

Android ANPR SDK module packaged as AAR.

## Current state
- Public API scaffold is ready.
- Pipeline interfaces are ready (`PlateDetector`, `OcrEngine`, `PlatePostProcessor`).
- ML Kit OCR engine is available (`MlKitOcrEngine`).
- TFLite detector sample is available (`TflitePlateDetector`).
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
        inputWidth = 320,
        inputHeight = 320,
        outputTensorShape = intArrayOf(1, 100, 6), // [left, top, right, bottom, score, class]
        scoreThreshold = 0.45f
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
- runtime camera permission handling

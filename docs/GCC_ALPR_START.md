# GCC ALPR SDK - Prerequisites and Start Plan

## 1) Product Scope First
- Start with one country for v1 (`Kuwait` recommended), then expand to other GCC markets.
- Define supported plate types now (private, taxi, diplomatic, commercial).
- Define capture conditions (gate camera, phone camera, day/night).

## 2) Realistic Accuracy Target
- Do not target 100% in production.
- Target measurable KPIs:
  - Plate detection recall
  - Full-string accuracy
  - Character accuracy
  - Unreadable-frame rejection precision/recall

## 3) Data Prerequisites (Most Important)
- Detection dataset: full-frame images with plate bounding boxes.
- Recognition dataset: cropped plate images with exact text labels.
- Metadata per sample:
  - country
  - day/night
  - blur/glare
  - viewing angle
  - readable/unreadable label
- Start with at least 10k+ labeled samples for one country if possible.

## 4) Team/Tool Prerequisites
- Android/Kotlin (AAR packaging, CameraX integration).
- CV/ML training stack (Python + PyTorch/TensorFlow).
- Annotation tooling (CVAT/Label Studio/Roboflow or equivalent).
- MLOps basics (dataset versioning + model evaluation tracking).

## 5) SDK Architecture (This Repo)
- `:plate-sdk` is the reusable Android library module (AAR).
- Public API:
  - `PlateRecognitionSdk`
  - `AlprSdk.create(config)`
  - `PlateResult`
- Pipeline extension points:
  - `PlateDetector`
  - `OcrEngine`
  - `PlatePostProcessor`

## 6) Immediate Build and Packaging Commands
Run from project root:

```bash
./gradlew :plate-sdk:test
./gradlew :plate-sdk:assembleRelease
```

Output AAR:

`plate-sdk/build/outputs/aar/plate-sdk-release.aar`

## 7) Next Implementation Tasks (Priority)
1. Add your `.tflite` model file under app assets (for example `app/src/main/assets/models/plate_detector.tflite`).
2. Configure `TflitePlateDetectorConfig` to your exact input/output tensor format.
3. If your model output is not `[left, top, right, bottom, score, class]`, implement a custom `TfliteOutputParser`.
4. Use `MlKitOcrEngine` as OCR baseline, then replace with custom OCR when needed.
5. Add plate rectification/deskew before OCR for angled plates.
6. Expand `GccPlatePostProcessor` with country-specific regex and mapping rules.
7. Add benchmark harness on your target Android devices/cameras.




# Bundled plate detector

`plate_detector.tflite` is the CPU/per-channel variant of
`rts-ieper/license-plates-barrier-0123`, version 1.

- License: Apache-2.0
- Input: 256x256 quantized RGB
- Architecture: MobileNetV2 0.35 SSD with TFLite detection post-processing
- Classes: `vehicle` (0), `license_plate` (1)
- SHA-256: `285d762588eb5d948efb5b25444188788b9ae27d22d107decd6e065384b542e6`
- Source: https://huggingface.co/rts-ieper/license-plates-barrier-0123

The upstream model is intended for close-range barrier/gate cameras. It was
trained mostly on Chinese plates, may miss dark plates, and has not been
validated for Kuwait plates. Treat it as the functional baseline and measure it
on the project's Kuwait test set before making accuracy claims.

## Optional YOLO detector (pending, no weights bundled)

Train it with `training/` (see `training/README.md`); class 0 = `plate_long`, 1 = `plate_standard`, 2 = `plate_small`, 3 = `plate_motorcycle` (`MainActivity` maps them through `YoloOutputConfig.classPlateTypes`).

Drop an exported model at `models/plate_detector_yolo.tflite` and the app uses it
instead of the SSD baseline above. Delete the file to go back to SSD.

1. Export, e.g. `yolo export model=best.pt format=tflite imgsz=640` (float16 or int8).
2. Print the real shapes (`interpreter.getInputTensor(0).shape()` / `getOutputTensor(0).shape()`).
   The decoder expects NHWC RGB input and one output tensor; layouts differ between exports, so
   set `YoloOutputConfig` in `MainActivity.createDetectorOrNull()` to match:
   - `CLASS_SCORES` - `[cx, cy, w, h, class...]` (YOLOv8/v11 raw, e.g. `[1, 5, 8400]`)
   - `OBJECTNESS_AND_CLASS_SCORES` - YOLOv5/v7 raw
   - `END_TO_END` - `[x1, y1, x2, y2, score, class]` rows with NMS inside the model
   Box units (0..1 vs input pixels) are auto-detected unless set explicitly.
3. Measure recall and full-number accuracy on Kuwait photos before relying on it.

Licensing: Ultralytics YOLOv5/v8/v11 weights and code are AGPL-3.0 (commercial use needs an
Ultralytics enterprise license). Public plate models found so far
(`yasirfaizahmed/license-plate-object-detection`, `OpenPathAI/YOLO-detection-vehcile-plate-2287`)
ship no TFLite file, are not trained on Kuwait plates, and have not been evaluated here.

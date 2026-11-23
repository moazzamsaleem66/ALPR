# Kuwait ALPR detector training

Goal: a Kuwait-specific plate detector (4 shape classes: long / standard / small / motorcycle, whole plate including the header) that runs
offline in the Android SDK. Detection -> crop -> ML Kit OCR; type, color and category come from the detected plate.

## 0. Decisions you must make first
- **License.** Ultralytics YOLO code and weights are AGPL-3.0. Shipping a model trained with them inside a
  closed SDK/app needs an Ultralytics enterprise license (or open-sourcing under AGPL). If that is not acceptable,
  switch to an Apache-2.0 detector (e.g. YOLOX, or the TensorFlow Object Detection API SSD); the dataset, labeling,
  evaluation and Android pipeline here stay the same, only `train.py`, `export_tflite.py` and the decoder format change.
- **Plate formats.** Confirm the Long/Standard/Small/Motorcycle definitions in `LABELING_GUIDE.md` against real plates.

## 1. Resources needed
| need | source | notes |
|------|--------|-------|
| Pretrained weights | `yolov8n.pt` (COCO), downloaded by Ultralytics on first use (needs internet once) | fine-tuned, never from scratch. `yolo11n.pt` also works (same head layout) |
| Kuwait images + labels | **you must collect** (see `LABELING_GUIDE.md`) | no public dataset of real Kuwait plates large enough was found; Roboflow "Kuwait Image Dataset" (labeling-flqrc/kuwait-pluly) has 231 images and no stated license or classes: inspect before any use |
| Optional stage-1 data | Roboflow Universe "Arabic License plates" (midvi/arabic-license-plates, CC BY 4.0, ~2.6k images, countries not stated). Other Gulf sets (Saudi/UAE ALPR on Universe) exist but their licenses were **not checked** | pretraining only; keep attribution; their boxes may not include a header, so Kuwait fine-tuning corrects it |

## 2. Mac setup (MacBook Air M4, 24 GB)
```bash
cd "/Users/mos026/DUC Projects/MS Personal/ALPR/training"
brew install python@3.11            # skip if python3.11 exists
python3.11 -m venv .venv && source .venv/bin/activate
pip install -U pip && pip install -r requirements.txt
python -c "import torch; print('MPS:', torch.backends.mps.is_available())"   # must print True
export PYTORCH_ENABLE_MPS_FALLBACK=1
```

## 3. Data
```bash
# put images/labels/metadata.csv under data/raw/kuwait  (see LABELING_GUIDE.md)
python scripts/check_dataset.py --root data/raw/kuwait          # must end with 0 errors
python scripts/prepare_dataset.py finetune --kuwait data/raw/kuwait   # group-aware train/val/test split
```
Optional stage 1 (download a YOLO-format export of the public set into `data/raw/external/<name>` first):
```bash
python scripts/prepare_dataset.py pretrain --external data/raw/external/arabic_plates
python scripts/train.py --stage pretrain --data data/prepared/pretrain/kuwait_plates.yaml
```

## 4. Train
```bash
# with stage 1:
python scripts/train.py --stage finetune --data data/prepared/finetune/kuwait_plates.yaml --model runs/pretrain/weights/best.pt
# without stage 1 (COCO weights straight to Kuwait data):
python scripts/train.py --stage finetune --data data/prepared/finetune/kuwait_plates.yaml
```
Defaults: 640 px, batch 16 (try `--batch 32` on 24 GB), MPS, no horizontal flips (text), light/angle augmentation.
Watch the first epoch's time and adjust `--epochs`; I could not run training here so I have no timing numbers.

## 5. Measure (do not skip)
```bash
python scripts/evaluate.py --weights runs/finetune/weights/best.pt \
  --data data/prepared/finetune/kuwait_plates.yaml --metadata data/raw/kuwait/metadata.csv
```
Reports mAP, false positives per image and plate recall at IoU 0.5/0.75 **per condition** (night, far, steep...)
on the held-out test split. A model is not "good" until the weak conditions are acceptable to you.

## 6. Export to TFLite and install in the app
```bash
python scripts/export_tflite.py --weights runs/finetune/weights/best.pt --verify-dir data/prepared/finetune/images/val
```
This exports float16 TFLite, re-runs it with the app's letterbox/decode logic against PyTorch (warns below mean
IoU 0.8), and copies `plate_detector_yolo.tflite` (+ `.txt` with shapes and sha256) into
`app/src/main/assets/models/`. The app then prefers it over the SSD automatically; delete the file to go back.
If TensorFlow will not install on macOS, run only this step on Linux/Colab with the same script.

## 7. End-to-end accuracy on a phone
Debug builds save every Scan Plate frame and a CSV row (plate, display text, type, category, color, detection
confidence, OCR-fallback flag):
```bash
mkdir -p data/scans && adb pull /sdcard/Android/data/com.example.alpr/files/scans data/scans
# write data/scans/scans/truth.csv: file,plate,type,color,category  (words as shown in the popup)
python scripts/score_scans.py --log data/scans/scans/scan-log.csv --truth data/scans/scans/truth.csv
```
Report number accuracy, type/color/category accuracy **and** how often the app answers Unknown. Also record
latency on the target phone (not measurable from the Mac). Detection Confidence in the popup is the detector's
score, not a calibrated probability.

## Layout
```
training/
  LABELING_GUIDE.md   scripts/{common,check_dataset,prepare_dataset,train,evaluate,export_tflite,score_scans}.py
  data/raw/kuwait/    data/raw/external/<name>/   data/prepared/   runs/      (data/ and runs/ are git-ignored)
```

## Three models (country is read from the plate, never assumed)

| Model | Task | Data prep | Train |
|---|---|---|---|
| A plate detector | `detect`, 4 shape classes | `prepare_dataset.py finetune` | `train.py --stage finetune` |
| B digit recognizer | `detect`, 10 classes `0`-`9` on rectified crops | `prepare_chars.py --root data/raw/chars` | `train.py --stage finetune --data data/prepared/chars/kuwait_chars.yaml --imgsz 320 --name digits` |
| C country + category | `classify`, labels `country__category` | `prepare_cls.py --root data/raw/kuwait` | `train.py --task classify --stage finetune --data data/prepared/cls` |

`metadata.csv` columns: `file,group,country,category,prefix,registration,arabic_text,english_text,time,distance,angle,background,plate_type,color`.
Model C needs other GCC countries' plates as negatives, otherwise it can only ever say Kuwait. Splits are by scene `group`
(train/val/test); the test split is used only by `evaluate.py`. `prepare_chars.py` rejects any image whose digit boxes
do not read back as the metadata prefix/registration.

Licensing: Ultralytics YOLO is AGPL-3.0 (enterprise licence needed for closed distribution of the models/app); check each
external dataset's licence before use. Nothing here is trained yet - no weights exist until you run these on a machine with
data and a GPU/MPS, then `export_tflite.py`.

Arabic OCR: no offline Arabic engine ships. Implement `ArabicTextRecognizer` (e.g. Tesseract with Arabic data, or a CRNN you
train) and pass it in `AlprSdkConfig.arabicRecognizer`; a trained Model C goes in via `AlprSdkConfig.countryClassifier`.

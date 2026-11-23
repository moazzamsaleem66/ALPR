"""Export the trained model to TFLite, verify it against PyTorch, and copy it into the Android assets.

  python scripts/export_tflite.py --weights runs/finetune/weights/best.pt \
      --verify-dir data/prepared/finetune/images/val

Verification re-implements the app's letterbox + decode in numpy, so a layout/normalization surprise
shows up here (low IoU vs PyTorch) instead of as "no detection" on the phone.
"""
import argparse
import hashlib
import shutil
from pathlib import Path

import cv2
import numpy as np

from common import CLASSES, iou_xyxy, list_images


def letterbox(img, size):
    h, w = img.shape[:2]
    scale = min(size / w, size / h)
    nw, nh = round(w * scale), round(h * scale)
    padx, pady = (size - nw) / 2, (size - nh) / 2
    canvas = np.full((size, size, 3), 114, np.uint8)
    canvas[int(pady):int(pady) + nh, int(padx):int(padx) + nw] = cv2.resize(img, (nw, nh), interpolation=cv2.INTER_LINEAR)
    return canvas, scale, padx, pady


def decode_top(out, size, scale, padx, pady, src_w, src_h):
    """Best detection of a raw YOLO head ([1, 4+nc, N] or [1, N, 4+nc]) in source pixels, like YoloDecoder.kt."""
    o = out[0]
    if o.shape[0] < o.shape[1]:
        o = o.T
    scores = o[:, 4:]
    i = int(scores.max(axis=1).argmax())
    cx, cy, w, h = (float(v) for v in o[i, :4])
    if max(cx, cy, w, h) <= 1.5:  # normalized export
        cx, cy, w, h = cx * size, cy * size, w * size, h * size
    box = [(cx - w / 2 - padx) / scale, (cy - h / 2 - pady) / scale, (cx + w / 2 - padx) / scale, (cy + h / 2 - pady) / scale]
    box = [min(max(box[0], 0), src_w), min(max(box[1], 0), src_h), min(max(box[2], 0), src_w), min(max(box[3], 0), src_h)]
    return box, float(scores[i].max()), int(scores[i].argmax())


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--weights", required=True)
    ap.add_argument("--imgsz", type=int, default=640)
    ap.add_argument("--fp32", action="store_true", help="default is float16 weights (half the size, same accuracy in practice)")
    ap.add_argument("--verify-dir")
    ap.add_argument("--verify-count", type=int, default=20)
    ap.add_argument("--assets", default="../app/src/main/assets/models")
    args = ap.parse_args()

    import tensorflow as tf
    import ultralytics
    from ultralytics import YOLO

    model = YOLO(args.weights)
    exported = Path(str(model.export(format="tflite", imgsz=args.imgsz, half=not args.fp32)))
    if exported.is_dir():
        exported = sorted(exported.glob("*float16.tflite") or exported.glob("*.tflite"))[0]
    print(f"exported: {exported}")

    interp = tf.lite.Interpreter(model_path=str(exported))
    interp.allocate_tensors()
    inp, out = interp.get_input_details()[0], interp.get_output_details()[0]
    print(f"input  {inp['shape']} {inp['dtype'].__name__}\noutput {out['shape']} {out['dtype'].__name__}")
    assert len(inp["shape"]) == 4 and inp["shape"][3] == 3, "Android decoder expects NHWC RGB input"
    assert len(out["shape"]) == 3 and 4 + len(CLASSES) in out["shape"][1:], \
        f"output {out['shape']} is not a raw [4+{len(CLASSES)}] head; set YoloOutputConfig in MainActivity to match"
    size = int(inp["shape"][1])

    if args.verify_dir:
        torch_model, ious = YOLO(args.weights), []
        for path in list_images(args.verify_dir)[: args.verify_count]:
            bgr = cv2.imread(str(path))
            h, w = bgr.shape[:2]
            lb, scale, padx, pady = letterbox(cv2.cvtColor(bgr, cv2.COLOR_BGR2RGB), size)
            interp.set_tensor(inp["index"], (lb.astype(np.float32) / 255.0)[None])
            interp.invoke()
            box, conf, cls = decode_top(interp.get_tensor(out["index"]), size, scale, padx, pady, w, h)
            ref = torch_model.predict(str(path), imgsz=args.imgsz, conf=0.25, verbose=False)[0].boxes
            if len(ref) == 0:
                continue
            ref_box = ref.xyxy[0].tolist()
            ious.append(iou_xyxy(box, ref_box))
            print(f"{path.name}: tflite conf={conf:.2f} cls={CLASSES[cls]} IoU vs PyTorch={ious[-1]:.3f}")
        if ious:
            print(f"mean IoU vs PyTorch = {np.mean(ious):.3f} over {len(ious)} images")
            if np.mean(ious) < 0.8:
                print("WARNING: TFLite output disagrees with PyTorch; do not ship this export")

    assets = Path(args.assets)
    assets.mkdir(parents=True, exist_ok=True)
    target = assets / "plate_detector_yolo.tflite"
    shutil.copy2(exported, target)
    (assets / "plate_detector_yolo.txt").write_text(
        f"source: {args.weights}\nultralytics: {ultralytics.__version__}\nclasses: {CLASSES}\n"
        f"input: {inp['shape'].tolist()}\noutput: {out['shape'].tolist()}\n"
        f"sha256: {hashlib.sha256(target.read_bytes()).hexdigest()}\n"
    )
    print(f"copied to {target}\nOutput {out['shape'].tolist()}: confirm MainActivity's YoloOutputConfig matches (default: raw head, auto units).")


if __name__ == "__main__":
    main()

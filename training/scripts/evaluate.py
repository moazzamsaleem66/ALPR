"""Measure detection quality on the held-out Kuwait test split.

  python scripts/evaluate.py --weights runs/finetune/weights/best.pt \
      --data data/prepared/finetune/kuwait_plates.yaml --metadata data/raw/kuwait/metadata.csv

Prints mAP/precision/recall, then per-condition plate recall (IoU >= 0.5 and >= 0.75) so weak
conditions (night, far, steep angle...) are visible instead of hidden in one average.
"""
import argparse
import csv
from collections import defaultdict
from pathlib import Path

import yaml

from common import CLASSES, iou_xyxy, list_images, read_labels

GROUP_FIELDS = ["time", "distance", "angle", "background", "plate_type", "color", "category"]


def xyxy(row):
    _, cx, cy, w, h = row
    return (cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--weights", required=True)
    ap.add_argument("--data", required=True)
    ap.add_argument("--split", default="test")
    ap.add_argument("--metadata")
    ap.add_argument("--imgsz", type=int, default=640)
    ap.add_argument("--conf", type=float, default=0.35, help="operating threshold (matches the app)")
    ap.add_argument("--device")
    ap.add_argument("--out", default="runs/eval")
    args = ap.parse_args()

    from ultralytics import YOLO

    model = YOLO(args.weights)
    metrics = model.val(data=args.data, split=args.split, imgsz=args.imgsz, conf=0.001, device=args.device, plots=False)
    print(f"\nmAP50={metrics.box.map50:.3f}  mAP50-95={metrics.box.map:.3f}  P={metrics.box.mp:.3f}  R={metrics.box.mr:.3f}")
    for i, cls in enumerate(metrics.box.ap_class_index):
        print(f"  {CLASSES[int(cls)]}: AP50={metrics.box.ap50[i]:.3f}")

    cfg = yaml.safe_load(open(args.data))
    split_dir = Path(cfg["path"]) / cfg[args.split]
    meta = {}
    if args.metadata:
        with open(args.metadata, newline="", encoding="utf-8") as f:
            meta = {r["file"]: r for r in csv.DictReader(f)}

    per_image, stats = [], defaultdict(lambda: [0, 0, 0, 0])  # [plates, hit50, hit75, class_ok]
    false_pos = 0
    for img in list_images(split_dir):
        gts = read_labels(Path(str(img).replace("images", "labels", 1)).with_suffix(".txt"))
        preds = model.predict(str(img), imgsz=args.imgsz, conf=args.conf, device=args.device, verbose=False)[0].boxes
        pboxes = [(tuple(b.xyxyn[0].tolist()), int(b.cls[0])) for b in preds]
        meta_row = meta.get(img.name.replace("__", "/"), {})
        false_pos += sum(1 for pb, _ in pboxes if all(iou_xyxy(pb, xyxy(g)) < 0.5 for g in gts))
        for g in gts:
            best, best_cls = 0.0, -1
            for pb, pc in pboxes:
                score = iou_xyxy(pb, xyxy(g))
                if score > best:
                    best, best_cls = score, pc
            row = (best >= 0.5, best >= 0.75, best >= 0.5 and best_cls == g[0])
            per_image.append((img.name, CLASSES[g[0]], round(best, 3), best_cls))
            for key in [("all", "all")] + [(f, meta_row.get(f) or "-") for f in GROUP_FIELDS if meta_row.get(f)]:
                s = stats[key]
                s[0] += 1
                s[1] += row[0]
                s[2] += row[1]
                s[3] += row[2]

    print(f"\nconf>={args.conf}: false positives per image = {false_pos / max(1, len(list_images(split_dir))):.3f}")
    print(f"{'condition':<28}{'plates':>7}{'recall@.5':>11}{'recall@.75':>12}{'type ok':>9}")
    for (field, value), (n, h50, h75, cok) in sorted(stats.items()):
        print(f"{field + '=' + value:<28}{n:>7}{h50 / n:>11.3f}{h75 / n:>12.3f}{cok / n:>9.3f}")

    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    with open(out / f"{args.split}_per_plate.csv", "w", newline="") as f:
        w = csv.writer(f)
        w.writerow(["image", "gt_class", "best_iou", "pred_class"])
        w.writerows(per_image)
    print(f"per-plate results: {out / (args.split + '_per_plate.csv')}")


if __name__ == "__main__":
    main()

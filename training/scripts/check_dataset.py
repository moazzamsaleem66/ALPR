"""Validate the Kuwait dataset before training.

  python scripts/check_dataset.py --root data/raw/kuwait

Layout:  <root>/images/**.jpg   <root>/labels/**.txt (YOLO, same relative path)   <root>/metadata.csv
Exit code 1 when there are errors (bad labels, missing metadata rows); warnings do not fail.
"""
import argparse
import csv
import hashlib
import sys
from collections import Counter
from pathlib import Path

from common import CATEGORIES, CLASS_RATIO_BANDS, CLASSES, IMG_EXT, image_size, list_images, read_labels

META_FIELDS = ["country", "time", "distance", "angle", "background", "plate_type", "color", "category"]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", required=True)
    args = ap.parse_args()
    root = Path(args.root)
    images_dir, labels_dir = root / "images", root / "labels"
    errors, warnings = [], []

    images = list_images(images_dir)
    if not images:
        sys.exit(f"No images under {images_dir}")

    meta = {}
    meta_path = root / "metadata.csv"
    if meta_path.exists():
        with open(meta_path, newline="", encoding="utf-8") as f:
            for row in csv.DictReader(f):
                meta[row["file"]] = row
    else:
        warnings.append("metadata.csv missing: no per-condition evaluation and no group-aware split")

    class_counts, negatives, hashes = Counter(), 0, {}
    for img in images:
        rel = img.relative_to(images_dir)
        label = (labels_dir / rel).with_suffix(".txt")
        digest = hashlib.md5(img.read_bytes()).hexdigest()
        if digest in hashes:
            warnings.append(f"duplicate image content: {rel} == {hashes[digest]}")
        hashes[digest] = rel
        if not label.exists():
            errors.append(f"{rel}: no label file (create an empty one for images without plates)")
            continue
        try:
            rows = read_labels(label)
            width, height = image_size(img)
        except Exception as e:  # unreadable image or bad label line
            errors.append(str(e))
            continue
        if not rows:
            negatives += 1
        for cls, cx, cy, w, h in rows:
            if cls not in range(len(CLASSES)):
                errors.append(f"{rel}: class {cls} not in 0..{len(CLASSES) - 1}")
                continue
            class_counts[CLASSES[cls]] += 1
            if not (0 < cx < 1 and 0 < cy < 1 and 0 < w <= 1 and 0 < h <= 1):
                errors.append(f"{rel}: box outside 0..1 (cx={cx}, cy={cy}, w={w}, h={h})")
                continue
            if cx - w / 2 < -0.002 or cx + w / 2 > 1.002 or cy - h / 2 < -0.002 or cy + h / 2 > 1.002:
                warnings.append(f"{rel}: box extends past the image edge")
            ratio = (w * width) / (h * height)
            if h * height < 12:
                warnings.append(f"{rel}: plate only {h * height:.0f}px tall")
            # Whole-plate ratios: long ~4.7, others <= ~3.9. Large mismatches usually mean the header was cut off or wrong class.
            # Perspective changes the ratio, so this is a warning only: look at oblique plates by eye.
            low, high = next((lo, hi) for c, lo, hi in CLASS_RATIO_BANDS if c == cls)
            if not (low * 0.8 <= ratio <= high * 1.25):
                warnings.append(f"{rel}: {CLASSES[cls]} but box ratio {ratio:.2f} (expected {low}-{high}; header cut off or wrong class?)")
        if meta and str(rel).replace("\\", "/") not in meta:
            warnings.append(f"{rel}: not listed in metadata.csv")

    for stray in labels_dir.rglob("*.txt") if labels_dir.exists() else []:
        stem = stray.relative_to(labels_dir).with_suffix("")
        if not any((images_dir / stem).with_suffix(ext).exists() for ext in IMG_EXT | {e.upper() for e in IMG_EXT}):
            warnings.append(f"label without image: {stray.relative_to(labels_dir)}")

    if meta:
        seen = Counter((r.get("category") or "").strip() for r in meta.values())
        for name in seen:
            if name and name not in CATEGORIES:
                errors.append(f"metadata.csv: unknown category '{name}' (allowed: {', '.join(CATEGORIES)})")
        missing = [c for c in CATEGORIES if seen[c] < 30]
        if missing:
            warnings.append(f"categories with fewer than 30 images (cannot be trained or scored): {', '.join(missing)}")
    for cls_name in CLASSES:
        if class_counts[cls_name] < 300:
            warnings.append(f"{cls_name}: {class_counts[cls_name]} boxes (guidance: 300+ per class you need to recognize)")
    print(f"images: {len(images)}  negatives(no plate): {negatives}  boxes: {dict(class_counts)}")
    if meta:
        groups = {r.get("group") or r["file"] for r in meta.values()}
        print(f"groups (scenes/sessions): {len(groups)}")
        for field in META_FIELDS:
            counts = Counter(r.get(field, "") or "-" for r in meta.values())
            if set(counts) != {"-"}:
                print(f"  {field}: {dict(counts)}")
    for label, items in (("WARN", warnings), ("ERROR", errors)):
        for item in items[:50]:
            print(f"{label}: {item}")
        if len(items) > 50:
            print(f"{label}: ... {len(items) - 50} more")
    print(f"{len(errors)} errors, {len(warnings)} warnings")
    sys.exit(1 if errors else 0)


if __name__ == "__main__":
    main()

"""Model C data: crop every labeled plate and file it under `<country>__<category>` for a YOLO-cls model.

  python scripts/prepare_cls.py --root data/raw/kuwait

Needs metadata.csv with columns `file,group,country,category` (country e.g. kuwait/saudi_arabia/uae, category from
common.CATEGORIES for Kuwait, any slug for other countries). Other countries' plates are REQUIRED negatives: a
classifier that only ever saw Kuwait would answer Kuwait for everything. Splits keep each scene group in one split.
"""
import argparse
import csv
import re
import shutil
from collections import Counter
from pathlib import Path

from common import list_images, read_labels
from prepare_dataset import split_groups


def slug(value):
    return re.sub(r"[^a-z0-9]+", "_", value.strip().lower()).strip("_")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default="data/raw/kuwait")
    ap.add_argument("--out", default="data/prepared/cls")
    ap.add_argument("--pad", type=float, default=0.04, help="context kept around the box (fraction of box size)")
    ap.add_argument("--val-frac", type=float, default=0.15)
    ap.add_argument("--test-frac", type=float, default=0.15)
    ap.add_argument("--seed", type=int, default=0)
    args = ap.parse_args()
    from PIL import Image

    root = Path(args.root)
    meta_path = root / "metadata.csv"
    if not meta_path.exists():
        raise SystemExit(f"{meta_path} missing: country/category labels are required")
    with open(meta_path, newline="", encoding="utf-8") as f:
        meta = {r["file"]: r for r in csv.DictReader(f)}

    items = []
    for img in list_images(root / "images"):
        rel = img.relative_to(root / "images")
        key = str(rel).replace("\\", "/")
        row = meta.get(key)
        if not row or not row.get("country") or not row.get("category"):
            print(f"skip {key}: no country/category in metadata")
            continue
        label = f"{slug(row['country'])}__{slug(row['category'])}"
        boxes = read_labels((root / "labels" / rel).with_suffix(".txt"))
        for n, box in enumerate(boxes):
            items.append((row.get("group") or key, f"{Path(key).stem}_{n}.jpg", img, box, label))
    if not items:
        raise SystemExit("nothing to crop")

    out = Path(args.out)
    if out.exists():
        shutil.rmtree(out)
    splits = split_groups(items, args.val_frac, args.test_frac, args.seed)
    for split, members in splits.items():
        print(f"{split}: {len(members)} crops, {dict(Counter(m[4] for m in members))}")
        for _, name, img, (_, cx, cy, w, h), label in members:
            with Image.open(img) as im:
                im = im.convert("RGB")
                W, H = im.size
                x0, x1 = (cx - w / 2 * (1 + args.pad)) * W, (cx + w / 2 * (1 + args.pad)) * W
                y0, y1 = (cy - h / 2 * (1 + args.pad)) * H, (cy + h / 2 * (1 + args.pad)) * H
                crop = im.crop((max(0, int(x0)), max(0, int(y0)), min(W, int(x1)), min(H, int(y1))))
                dest = out / split / label
                dest.mkdir(parents=True, exist_ok=True)
                crop.save(dest / name, quality=95)
    countries = {m[4].split("__")[0] for ms in splits.values() for m in ms}
    if len(countries) < 2:
        print("WARNING: only one country present - the classifier cannot learn to say 'not Kuwait'. Add other GCC plates.")
    for split in ("val", "test"):
        missing = {m[4] for m in items} - {m[4] for m in splits[split]}
        if missing:
            print(f"WARNING: {split} has no example of {sorted(missing)}")
    print(f"wrote {out} (train/val/test; test is for evaluation only)")


if __name__ == "__main__":
    main()

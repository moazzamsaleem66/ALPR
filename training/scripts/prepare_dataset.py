"""Build the YOLO train/val/test folders.

Stage 1 (optional pretraining on public plate sets, auto-typed by aspect ratio):
  python scripts/prepare_dataset.py pretrain --external data/raw/external/arabic_plates --external data/raw/external/other:0

Stage 2 (Kuwait fine-tuning; split by scene group so near-identical frames never straddle train/test):
  python scripts/prepare_dataset.py finetune --kuwait data/raw/kuwait

External datasets are YOLO exports (Roboflow etc.): <dir>/**/images/*.jpg with <dir>/**/labels/*.txt.
`--external DIR:0,1` keeps only those class ids (default: all classes are plates).
"""
import argparse
import csv
import random
import shutil
from collections import Counter
from pathlib import Path

from common import CLASSES, class_for_ratio, image_size, list_images, read_labels, write_labels


def write_yaml(out, has_test):
    lines = [f"path: {out.resolve()}", "train: images/train", "val: images/val"]
    if has_test:
        lines.append("test: images/test")
    lines.append("names:")
    lines += [f"  {i}: {name}" for i, name in enumerate(CLASSES)]
    (out / "kuwait_plates.yaml").write_text("\n".join(lines) + "\n")


def put(out, split, name, src, rows, symlink):
    img_dst = out / "images" / split / name
    img_dst.parent.mkdir(parents=True, exist_ok=True)
    (out / "labels" / split).mkdir(parents=True, exist_ok=True)
    if symlink:
        img_dst.symlink_to(src.resolve())
    else:
        shutil.copy2(src, img_dst)
    write_labels(out / "labels" / split / (Path(name).stem + ".txt"), rows)


def split_groups(items, val_frac, test_frac, seed):
    """items: [(group, ...)] -> {split: [item]} keeping every group in one split."""
    by_group = {}
    for item in items:
        by_group.setdefault(item[0], []).append(item)
    groups = sorted(by_group)
    random.Random(seed).shuffle(groups)
    total = len(items)
    targets = [("test", test_frac * total), ("val", val_frac * total)]
    result = {"train": [], "val": [], "test": []}
    for group in groups:
        for split, target in targets:
            if len(result[split]) < target:
                result[split] += by_group[group]
                break
        else:
            result["train"] += by_group[group]
    return result


def finetune(args):
    root = Path(args.kuwait)
    images_dir, labels_dir = root / "images", root / "labels"
    groups = {}
    if (root / "metadata.csv").exists():
        with open(root / "metadata.csv", newline="", encoding="utf-8") as f:
            groups = {r["file"]: (r.get("group") or r["file"]) for r in csv.DictReader(f)}
    else:
        print("WARNING: no metadata.csv, every image is its own group (leakage risk for video frames)")

    items = []
    for img in list_images(images_dir):
        rel = img.relative_to(images_dir)
        key = str(rel).replace("\\", "/")
        rows = read_labels((labels_dir / rel).with_suffix(".txt"))
        items.append((groups.get(key, key), key, img, rows))

    out = Path(args.out) / "finetune"
    if out.exists():
        shutil.rmtree(out)
    splits = split_groups(items, args.val_frac, args.test_frac, args.seed)
    for split, members in splits.items():
        counts = Counter(CLASSES[r[0]] for m in members for r in m[3])
        print(f"{split}: {len(members)} images, boxes {dict(counts)}")
        if members and set(counts) != set(CLASSES):
            print(f"WARNING: {split} is missing a plate class; collect more of it or change --seed")
        for _, key, img, rows in members:
            put(out, split, key.replace("/", "__"), img, rows, args.symlink)
    write_yaml(out, has_test=True)
    print(f"wrote {out / 'kuwait_plates.yaml'}  (test split is for evaluate.py only, never for training)")


def pretrain(args):
    out = Path(args.out) / "pretrain"
    if out.exists():
        shutil.rmtree(out)
    items = []
    dropped = 0
    for index, spec in enumerate(args.external):
        path, _, ids = spec.partition(":")
        keep = {int(i) for i in ids.split(",")} if ids else None
        for img in list_images(path):
            parts = list(img.parts)
            if "images" not in parts:
                continue
            parts[len(parts) - 1 - parts[::-1].index("images")] = "labels"
            label = Path(*parts).with_suffix(".txt")
            if not label.exists():
                continue
            width, height = image_size(img)
            rows = []
            for cls, cx, cy, w, h in read_labels(label):
                if keep is not None and cls not in keep:
                    continue
                cls_id = class_for_ratio((w * width) / (h * height))
                if cls_id is None:
                    dropped += 1
                    continue
                rows.append((cls_id, cx, cy, w, h))
            if rows:
                items.append((f"ext{index}_{len(items)}{img.suffix.lower()}", img, rows))
    if not items:
        raise SystemExit("No labeled external images found")
    print(f"dropped {dropped} external boxes with an ambiguous aspect ratio")
    random.Random(args.seed).shuffle(items)
    cut = max(1, int(len(items) * 0.05))
    for split, members in (("val", items[:cut]), ("train", items[cut:])):
        print(f"{split}: {len(members)} images, boxes {dict(Counter(CLASSES[r[0]] for m in members for r in m[2]))}")
        for name, img, rows in members:
            put(out, split, name, img, rows, args.symlink)
    write_yaml(out, has_test=False)
    print(f"wrote {out / 'kuwait_plates.yaml'}")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("stage", choices=["pretrain", "finetune"])
    ap.add_argument("--kuwait", default="data/raw/kuwait")
    ap.add_argument("--external", action="append", default=[], metavar="DIR[:IDS]")
    ap.add_argument("--out", default="data/prepared")
    ap.add_argument("--val-frac", type=float, default=0.15)
    ap.add_argument("--test-frac", type=float, default=0.15)
    ap.add_argument("--seed", type=int, default=0)
    ap.add_argument("--symlink", action="store_true", help="link instead of copy images")
    args = ap.parse_args()
    (finetune if args.stage == "finetune" else pretrain)(args)


if __name__ == "__main__":
    main()

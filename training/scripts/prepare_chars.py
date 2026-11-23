"""Model B data: digit detector on rectified plate crops (10 classes, '0'..'9', stylized zero included).

Input folder layout (you label per-digit boxes, see LABELING_GUIDE.md "Characters"):
  <root>/plates/*.jpg          rectified plate crops (SDK debug crops or your own perspective-corrected crops)
  <root>/char_labels/*.txt     YOLO rows `digit cx cy w h`, one row per printed digit
  <root>/metadata.csv          optional: file,group,prefix,registration  (used to cross-check the boxes)

  python scripts/prepare_chars.py --root data/raw/chars

At runtime the digits are sorted left-to-right and split into prefix/registration at the widest gap (single-row
layouts) - the same grouping the cross-check below applies, so label errors show up here, not on the phone.
Leading zeros are plain '0' digits and are preserved because the sequence is kept as detected.
"""
import argparse
import csv
import shutil
from collections import Counter
from pathlib import Path

from common import list_images, read_labels
from prepare_dataset import put, split_groups


def groups_from_boxes(rows):
    """Digits sorted left->right and split into [prefix, registration] at the widest gap; one group if < 2 digits."""
    rows = sorted(rows, key=lambda r: r[1])
    digits = [str(r[0]) for r in rows]
    if len(rows) < 2:
        return ["".join(digits)]
    gaps = [(rows[i + 1][1] - rows[i][1]) - (rows[i][3] + rows[i + 1][3]) / 2 for i in range(len(rows) - 1)]
    widest = max(range(len(gaps)), key=gaps.__getitem__)
    typical = sorted(gaps)[len(gaps) // 2]
    if len(rows) < 3 or gaps[widest] < 2.0 * max(typical, 1e-6):
        return ["".join(digits)]  # no clearly separate prefix group
    return ["".join(digits[: widest + 1]), "".join(digits[widest + 1:])]


def write_yaml(out):
    names = "\n".join(f"  {i}: '{i}'" for i in range(10))
    (out / "kuwait_chars.yaml").write_text(
        f"path: {out.resolve()}\ntrain: images/train\nval: images/val\ntest: images/test\nnames:\n{names}\n")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default="data/raw/chars")
    ap.add_argument("--out", default="data/prepared/chars")
    ap.add_argument("--val-frac", type=float, default=0.15)
    ap.add_argument("--test-frac", type=float, default=0.15)
    ap.add_argument("--seed", type=int, default=0)
    ap.add_argument("--symlink", action="store_true")
    args = ap.parse_args()

    root = Path(args.root)
    meta = {}
    if (root / "metadata.csv").exists():
        with open(root / "metadata.csv", newline="", encoding="utf-8") as f:
            meta = {r["file"]: r for r in csv.DictReader(f)}
    items, errors = [], []
    for img in list_images(root / "plates"):
        key = img.name
        rows = read_labels(root / "char_labels" / (img.stem + ".txt"))
        if not rows:
            errors.append(f"{key}: no digit boxes")
            continue
        if any(not 0 <= r[0] <= 9 for r in rows):
            errors.append(f"{key}: class outside 0-9")
            continue
        row = meta.get(key)
        if row and (row.get("prefix") is not None or row.get("registration")):
            expected = [g for g in (row.get("prefix", ""), row.get("registration", "")) if g]
            got = groups_from_boxes(rows)
            if got != expected:
                errors.append(f"{key}: boxes read as {got}, metadata says {expected}")
                continue
        items.append(((row or {}).get("group") or key, key, img, rows))
    for e in errors[:50]:
        print("ERROR:", e)
    if errors:
        print(f"{len(errors)} images excluded because of the errors above (fix the labels, then re-run)")
    if not items:
        raise SystemExit("no usable images")

    out = Path(args.out)
    if out.exists():
        shutil.rmtree(out)
    for split, members in split_groups(items, args.val_frac, args.test_frac, args.seed).items():
        counts = Counter(r[0] for m in members for r in m[3])
        print(f"{split}: {len(members)} plates, digit boxes {dict(sorted(counts.items()))}")
        missing = set(range(10)) - set(counts)
        if members and missing:
            print(f"WARNING: {split} has no example of digits {sorted(missing)}")
        for _, key, img, rows in members:
            put(out, split, key, img, rows, args.symlink)
    write_yaml(out)
    print(f"wrote {out / 'kuwait_chars.yaml'}  (test split is for evaluation only)")


if __name__ == "__main__":
    main()

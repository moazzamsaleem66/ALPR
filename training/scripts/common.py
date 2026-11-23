"""Shared constants/helpers for the Kuwait ALPR training scripts."""
from pathlib import Path

# Order is part of the Android contract: MainActivity maps 0 -> LONG, 1 -> STANDARD, 2 -> SMALL, 3 -> MOTORCYCLE.
# Shape names are ours; the reference page lists only the sizes (cm).
CLASSES = ["plate_long", "plate_standard", "plate_small", "plate_motorcycle"]

# Whole-plate width/height from the documented sizes: 52x11 = 4.73, 33.5x8.5 = 3.94, 33.5x15.5 = 2.16, 15.5x15.5 = 1.0.
# Used ONLY to auto-label external single-class datasets; boxes outside every band are dropped, never guessed.
CLASS_RATIO_BANDS = [(0, 4.5, 5.2), (2, 3.6, 4.25), (1, 1.9, 2.5), (3, 0.85, 1.2)]

# Category ids for metadata.csv `category`; keep in sync with KuwaitPlateSpecs.kt (ids). Ground truth for scoring only.
CATEGORIES = [
    "private", "motorcycle", "public", "public_transport", "public_bus", "taxi", "public_goods_export", "police",
    "police_motorcycle", "government", "army", "diplomatic", "commercial", "temporary_customs", "construction",
    "national_guard", "emiri_bureau", "export", "emiri_guard", "fire_service",
]

IMG_EXT = {".jpg", ".jpeg", ".png", ".bmp", ".webp"}


def list_images(folder):
    return sorted(p for p in Path(folder).rglob("*") if p.suffix.lower() in IMG_EXT)


def image_size(path):
    from PIL import Image
    with Image.open(path) as im:
        return im.size  # (width, height)


def read_labels(path):
    """YOLO txt -> [(cls, cx, cy, w, h)]. Missing/empty file = no plates. Raises ValueError on bad lines."""
    path = Path(path)
    if not path.exists():
        return []
    rows = []
    for n, line in enumerate(path.read_text().splitlines(), 1):
        parts = line.split()
        if not parts:
            continue
        if len(parts) != 5:
            raise ValueError(f"{path}:{n}: expected 5 values, got {len(parts)}")
        try:
            rows.append((int(parts[0]),) + tuple(float(v) for v in parts[1:]))
        except ValueError:
            raise ValueError(f"{path}:{n}: non-numeric value") from None
    return rows


def write_labels(path, rows):
    Path(path).write_text("".join(f"{c} {x:.6f} {y:.6f} {w:.6f} {h:.6f}\n" for c, x, y, w, h in rows))


def class_for_ratio(ratio):
    """Class id for a whole-plate ratio, or None when it is ambiguous (perspective, cropped header, not a plate)."""
    for cls, low, high in CLASS_RATIO_BANDS:
        if low <= ratio <= high:
            return cls
    return None


def iou_xyxy(a, b):
    iw = min(a[2], b[2]) - max(a[0], b[0])
    ih = min(a[3], b[3]) - max(a[1], b[1])
    if iw <= 0 or ih <= 0:
        return 0.0
    inter = iw * ih
    return inter / ((a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - inter)

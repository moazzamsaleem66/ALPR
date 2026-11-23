# Kuwait plate labeling guide

One YOLO box per physical plate. Classes are the **physical shape** (order matters; the Android app maps 0 -> Long, 1 -> Standard, 2 -> Small, 3 -> Motorcycle):

| id | class | physical format (cm, from the Kuwait MOI plate table) | whole-plate ratio |
|----|-------|-------------------------------------------------------|-------------------|
| 0 | `plate_long` | 52.0 x 11.0 | about 4.7 |
| 1 | `plate_standard` | 33.5 x 15.5 | about 2.2 |
| 2 | `plate_small` | 33.5 x 8.5 | about 3.9 |
| 3 | `plate_motorcycle` | 15.5 x 15.5 square | 1.0 |

The page documents sizes but not shape names, so **the names Long/Standard/Small/Motorcycle are our interpretation**,
and the sizes come from a secondary source (Wikipedia citing a stub MOI page). Measure a few real plates of each kind
before labeling thousands of images; if they differ, change `CLASSES` / `CLASS_RATIO_BANDS` in `scripts/common.py`,
`KuwaitPlateSpecs.kt` and the app mapping together.

The class is the shape, not the category. Category (private, public, police, ...) goes in `metadata.csv` (`category`,
ids listed in `CATEGORIES` in `scripts/common.py`) and is used to score the app and to see which categories have no
data yet. A white private plate and a white diplomatic plate are the same detector class.

## Box rules
1. Box the **entire physical plate**: outer edge of the plate including its border and the **Kuwait header text
   (KUWAIT / الكويت), any colored band, and the digits**. Not just the digits.
2. Tight: edges touch the plate's outer edge. Exclude the bumper, plate frame/holder and mounting screws.
3. Label every plate that is at least ~12 px tall and identifiable as a plate, even if blurry, dark or partly angled.
   Several vehicles in one image means several boxes.
4. Partly cut off by the image edge or occluded: label only if more than ~60% is visible; box the visible part.
5. Not a plate (stickers, signs, taxi roof lights, plates on screens/posters): no box.
6. Image with no plate: keep it, with an **empty** `.txt` (negatives teach the model what is not a plate; keep 5-10%).
7. Don't flip or rotate images when exporting; don't resize in the labeling tool.

## Files
```
data/raw/kuwait/
  images/<anything>.jpg          # may use subfolders
  labels/<same relative path>.txt  # "class cx cy w h", normalized 0..1
  metadata.csv
```
`metadata.csv` columns: `file` (path relative to images/), `group`, `plate_text`, `plate_type`, `color`,
`category`, `time` (day|dusk|night), `distance` (near|mid|far), `angle` (frontal|oblique|steep), `background`.
`group` = one scene or video session; **all frames from the same scene share a group** so they never land in both
train and test. `plate_text`/`color`/`category` are ground truth for scoring the app, not training input.

Use CVAT, Label Studio or Roboflow and export **YOLO (detection)** format. Then run
`python scripts/check_dataset.py --root data/raw/kuwait` and fix every ERROR and look at every WARN.

## What to collect (the model is only as good as this coverage)
| axis | values | why |
|------|--------|-----|
| distance | near (1-3 m), mid (3-8 m), far (8-15 m) | the SSD failed because plates were small in frame |
| angle | frontal, oblique (~20-45 deg), steep | perspective changes the box ratio |
| light | day, glare/backlight, dusk, night with headlights/flash | |
| background | fuel station forecourt, parking, road, gate | |
| plate | long and small; private (white), public (yellow), commercial (pink), government (blue), police (black), others | category rules need real examples of each |
| device | the phones you will deploy on, portrait orientation | |

Targets for a first usable model (engineering guidance, not a guarantee): 1,500+ Kuwait images, at least 300
boxes of every class you need to recognize, and a **test split of 300+ images from sessions that are not in
train**. Collecting and storing plate photos needs KNPC/data-protection approval; never commit `data/` to git.

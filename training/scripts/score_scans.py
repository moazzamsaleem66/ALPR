"""Score the app's debug scan log against hand-checked truth.

  adb exec-out run-as com.example.alpr tar -c files/scans | tar -x -C data/scans    # or Android Studio Device Explorer
  python scripts/score_scans.py --log data/scans/scan-log.csv --truth data/scans/truth.csv

truth.csv columns: file,plate,type,color,category   (plate as printed, e.g. 10-23456; type Long|Small; use the
same words the popup shows). Unknown answers count as wrong overall and are reported separately.
"""
import argparse
import csv
import re


def norm(value):
    return re.sub(r"[^0-9A-Z]", "", (value or "").upper())


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--log", required=True)
    ap.add_argument("--truth", required=True)
    args = ap.parse_args()

    with open(args.log, newline="", encoding="utf-8") as f:
        log = {r["file"]: r for r in csv.DictReader(f)}
    with open(args.truth, newline="", encoding="utf-8") as f:
        truth = list(csv.DictReader(f))

    fields = {"plate_number": ("plate", "display"), "type": ("type", "type"), "color": ("color", "color"), "category": ("category", "category")}
    right = {k: 0 for k in fields}
    answered = {k: 0 for k in fields}
    exact_format = missing = fallback = 0
    detconf = []
    for t in truth:
        r = log.get(t["file"])
        if r is None:
            missing += 1
            continue
        fallback += r.get("fallback") == "true"
        if r.get("detection_conf"):
            detconf.append(float(r["detection_conf"]))
        for name, (truth_key, log_key) in fields.items():
            got = r.get(log_key, "")
            known = bool(got) and got.lower() != "unknown"
            answered[name] += known
            same = norm(got) == norm(t[truth_key]) if name == "plate_number" else got.lower() == t[truth_key].lower()
            right[name] += known and same
            if known and not same:
                print(f"MISMATCH {t['file']}: {name} got '{got}' expected '{t[truth_key]}'")
            if name == "plate_number" and known and same and got == t["plate"]:
                exact_format += 1
    n = len(truth) - missing
    print(f"\nscored {n} scans ({missing} truth rows without a log row), OCR-fallback scans: {fallback}")
    for name in fields:
        print(f"{name:<13} correct {right[name]}/{n} = {right[name] / max(1, n):.1%}   answered {answered[name]}/{n}   "
              f"accuracy when answered {right[name] / max(1, answered[name]):.1%}")
    print(f"plate printed exactly like truth (separator kept): {exact_format}/{n}")
    if detconf:
        print(f"detection confidence: mean {sum(detconf) / len(detconf):.2f} over {len(detconf)} detected scans")


if __name__ == "__main__":
    main()

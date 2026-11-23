"""Fine-tune a COCO-pretrained YOLO on plates (never from scratch).

  # optional stage 1: public plate datasets
  python scripts/train.py --stage pretrain --data data/prepared/pretrain/kuwait_plates.yaml
  # stage 2: Kuwait data, starting from stage 1 (or straight from COCO weights if you skipped stage 1)
  python scripts/train.py --stage finetune --data data/prepared/finetune/kuwait_plates.yaml \
      --model runs/pretrain/weights/best.pt

Model B (digits) uses the same detect task on the digit dataset, with no pretrain stage and small-object friendly size:
  python scripts/train.py --stage finetune --data data/prepared/chars/kuwait_chars.yaml --imgsz 320 --name digits
Model C (country + category):
  python scripts/train.py --task classify --stage finetune --data data/prepared/cls --name country_category

Apple Silicon: uses the MPS GPU automatically. Set PYTORCH_ENABLE_MPS_FALLBACK=1 if an op is unsupported.
"""
import argparse


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--task", choices=["detect", "classify"], default="detect",
                    help="detect: Model A (plates) or Model B (digits); classify: Model C (country__category)")
    ap.add_argument("--stage", choices=["pretrain", "finetune"], required=True)
    ap.add_argument("--data", required=True)
    ap.add_argument("--model", default="yolov8n.pt", help="COCO weights name (downloaded) or a .pt from stage 1")
    ap.add_argument("--epochs", type=int)
    ap.add_argument("--imgsz", type=int, default=640)
    ap.add_argument("--batch", type=int, default=16)
    ap.add_argument("--workers", type=int, default=4)
    ap.add_argument("--device", help="mps | cpu | 0 (default: mps if available)")
    ap.add_argument("--name")
    ap.add_argument("--resume", action="store_true")
    args = ap.parse_args()

    import torch
    from ultralytics import YOLO

    device = args.device or ("mps" if torch.backends.mps.is_available() else "cpu")
    model = YOLO(args.model if args.task == "detect" or args.model != "yolov8n.pt" else "yolov8n-cls.pt")
    if args.task == "classify":
        # --data is the folder with train/ val/ test/ class folders from prepare_cls.py
        model.train(data=args.data, epochs=args.epochs or 60, imgsz=min(args.imgsz, 224), batch=args.batch,
                    workers=args.workers, device=device, project="runs", name=args.name or "country_category",
                    exist_ok=True, patience=20, seed=0, fliplr=0.0, flipud=0.0, hsv_h=0.015, hsv_s=0.5, hsv_v=0.5)
        return
    model.train(
        data=args.data,
        epochs=args.epochs or (40 if args.stage == "pretrain" else 120),
        imgsz=args.imgsz,
        batch=args.batch,
        workers=args.workers,
        device=device,
        project="runs",
        name=args.name or args.stage,
        exist_ok=True,
        resume=args.resume,
        patience=30,
        cos_lr=True,
        close_mosaic=10,
        seed=0,
        # Plates are text: never mirror. Lighting/angle/distance variation instead.
        fliplr=0.0,
        flipud=0.0,
        degrees=5.0,
        shear=2.0,
        perspective=0.0005,
        translate=0.1,
        scale=0.5,
        hsv_h=0.015,
        hsv_s=0.6,
        hsv_v=0.5,
        mosaic=1.0,
        mixup=0.0,
        plots=True,
    )


if __name__ == "__main__":
    main()

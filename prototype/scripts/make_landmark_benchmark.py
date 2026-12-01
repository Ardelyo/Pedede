"""Build a synthetic 'documentation day' from real photos (Google Landmarks v2 mini, Hugging Face).

Real photos, synthetic timeline: 3 sessions x 8 scenes, scenes back-to-back (gaps of a few minutes, so
time alone cannot split them), plus bursts, one slideshow video per session, a WhatsApp image and a
screenshot as noise. Ground truth = first-level folder name: s<session>_<scene>_lm<landmark id>.

Images keep their original licences (Wikimedia Commons, various CC) and are NOT committed to the repo.

    python scripts/make_landmark_benchmark.py demo_data/landmarks_gt
"""
from __future__ import annotations

import argparse
import collections
import io
import random
import shutil
import subprocess
import tempfile
from datetime import datetime, timedelta
from pathlib import Path

from PIL import Image, ImageEnhance


def save_with_exif(im: Image.Image, path: Path, dt: datetime, model="Pixel 11"):
    exif = Image.Exif()
    exif[0x0110] = model
    ifd = exif.get_ifd(0x8769)
    ifd[36867] = dt.strftime("%Y:%m:%d %H:%M:%S")
    ifd[36881] = "+07:00"
    path.parent.mkdir(parents=True, exist_ok=True)
    im.convert("RGB").save(path, quality=90, exif=exif)


def slideshow(images: list[Image.Image], path: Path, created_utc: datetime, seconds=2.5):
    with tempfile.TemporaryDirectory() as td:
        lst = []
        for k, im in enumerate(images):
            p = Path(td) / f"{k}.jpg"
            im.convert("RGB").resize((640, 480)).save(p)
            lst.append(f"file '{p}'\nduration {seconds}")
        lst.append(f"file '{Path(td) / f'{len(images) - 1}.jpg'}'")
        (Path(td) / "l.txt").write_text("\n".join(lst))
        path.parent.mkdir(parents=True, exist_ok=True)
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "concat", "-safe", "0", "-i", str(Path(td) / "l.txt"),
                        "-vf", "fps=15,format=yuv420p", "-metadata", f"creation_time={created_utc:%Y-%m-%dT%H:%M:%SZ}",
                        str(path)], check=True)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("out")
    ap.add_argument("--sessions", type=int, default=3)
    ap.add_argument("--scenes", type=int, default=8)
    ap.add_argument("--per-scene", type=int, default=4)
    ap.add_argument("--seed", type=int, default=7)
    args = ap.parse_args()
    import pyarrow.parquet as pq
    from huggingface_hub import hf_hub_download

    rnd = random.Random(args.seed)
    p = hf_hub_download("zguo0525/google-landmarks-v2-mini", "data/train-00000-of-00005.parquet", repo_type="dataset")
    t = pq.read_table(p)
    labels = t.column("label").to_pylist()
    by_label = collections.defaultdict(list)
    for i, l in enumerate(labels):
        by_label[l].append(i)
    need = args.sessions * args.scenes + args.sessions  # + one video scene per session
    pool = sorted(l for l, rows in by_label.items() if len(rows) >= args.per_scene)
    chosen = rnd.sample(pool, need)
    images = t.column("image").to_pylist()

    def load(row):
        return Image.open(io.BytesIO(images[row]["bytes"]))

    out = Path(args.out)
    if out.exists():
        shutil.rmtree(out)
    starts = [datetime(2026, 8, 17, 8, 0), datetime(2026, 8, 17, 11, 30), datetime(2026, 8, 17, 15, 0)]
    li = 0
    for s in range(args.sessions):
        t0 = starts[s % len(starts)] + timedelta(days=s // len(starts))
        video_scene = rnd.randrange(args.scenes)
        for sc in range(args.scenes):
            lm = chosen[li]; li += 1
            folder = out / f"s{s + 1}_{sc + 1:02d}_lm{lm}"
            rows = by_label[lm][: args.per_scene]
            for k, row in enumerate(rows):
                t0 += timedelta(seconds=rnd.randint(40, 120))
                save_with_exif(load(row), folder / f"IMG_{t0:%Y%m%d_%H%M%S}_{k}.jpg", t0)
                if k == 0 and sc % 3 == 0:  # burst: two near-duplicates 1 s apart
                    for b in (1, 2):
                        dup = ImageEnhance.Brightness(load(row)).enhance(1 + 0.03 * b)
                        save_with_exif(dup, folder / f"IMG_{t0:%Y%m%d_%H%M%S}_{k}_b{b}.jpg", t0 + timedelta(seconds=b))
            if sc == video_scene:
                vlm = chosen[li]; li += 1
                vrows = by_label[vlm][:3]
                t0 += timedelta(seconds=rnd.randint(60, 120))
                slideshow([load(r) for r in vrows], out / f"s{s + 1}_{sc + 1:02d}v_lm{vlm}" / f"VID_{t0:%Y%m%d_%H%M%S}.mp4",
                          t0 - timedelta(hours=7))
            t0 += timedelta(minutes=rnd.randint(3, 8))
    noise = out / "_noise"
    save_with_exif(load(by_label[chosen[0]][0]), noise / "IMG-20260817-WA0001.jpg", starts[0] + timedelta(minutes=30))
    Image.new("RGB", (1080, 2340), (245, 245, 245)).save(noise / "Screenshot_20260817-093000.png")
    n = sum(1 for _ in out.rglob("*.*"))
    print(f"wrote {n} files to {out}")


if __name__ == "__main__":
    main()

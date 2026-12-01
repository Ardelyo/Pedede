import os
import subprocess
from datetime import datetime
from pathlib import Path
from zoneinfo import ZoneInfo

import numpy as np
import pytest
from PIL import Image

from pedede_proto.embed import ColorHistEmbedder
from pedede_proto.model import Origin, TimeSource
from pedede_proto.pipeline import Options, organize, build_items
from pedede_proto.scan import scan_folder
from pedede_proto.shots import detect_shots
from pedede_proto.timestamps import resolve

JKT = ZoneInfo("Asia/Jakarta")


def write_jpeg(path: Path, color, exif_dt: str | None, offset: str | None = "+07:00", seed=0, model="Pixel 11"):
    rng = np.random.default_rng(seed)
    base = np.array(color, float)[None, None, :]
    arr = np.clip(base + rng.normal(0, 18, (96, 128, 3)), 0, 255).astype("uint8")
    im = Image.fromarray(arr)
    exif = Image.Exif()
    exif[0x0110] = model
    if exif_dt:
        ifd = exif.get_ifd(0x8769)
        ifd[36867] = exif_dt
        if offset:
            ifd[36881] = offset
    path.parent.mkdir(parents=True, exist_ok=True)
    im.save(path, exif=exif)


def make_video(path: Path, colors=("red", "blue"), seconds=3, creation="2026-12-01T07:30:00Z"):
    path.parent.mkdir(parents=True, exist_ok=True)
    inputs, n = [], len(colors)
    for c in colors:
        inputs += ["-f", "lavfi", "-i", f"color=c={c}:s=160x120:d={seconds}:r=10"]
    filt = "".join(f"[{i}:v]" for i in range(n)) + f"concat=n={n}:v=1:a=0[v]"
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", *inputs, "-filter_complex", filt, "-map", "[v]",
                    "-metadata", f"creation_time={creation}", "-pix_fmt", "yuv420p", str(path)], check=True)


def test_scan_reads_exif_time_offset_and_model(tmp_path):
    write_jpeg(tmp_path / "Camera" / "a.jpg", (200, 30, 30), "2026:12:01 14:30:00")
    [r] = scan_folder(tmp_path)
    assert (r.type, r.bucket, r.exif_datetime_original, r.exif_offset, r.camera_model) == \
        ("image", "Camera", "2026:12:01 14:30:00", "+07:00", "Pixel 11")


def test_scan_reads_video_creation_time_and_duration(tmp_path):
    make_video(tmp_path / "Camera" / "v.mp4")
    [r] = scan_folder(tmp_path)
    assert r.type == "video"
    assert r.video_creation_utc_ms == int(datetime.fromisoformat("2026-12-01T07:30:00+00:00").timestamp() * 1000)
    assert r.duration_ms == pytest.approx(6000, abs=300)


def test_detect_shots_finds_colour_cut(tmp_path):
    make_video(tmp_path / "v.mp4", colors=("red", "blue"), seconds=3)
    shots, dur = detect_shots(str(tmp_path / "v.mp4"))
    assert len(shots) == 2
    assert shots[0][1] == pytest.approx(3.0, abs=0.6)
    assert dur == pytest.approx(6.0, abs=0.3)


def _event(tmp_path):
    root = tmp_path / "Camera"
    # session 1: red scene 09:00-09:04, blue scene 09:10-09:14 ; session 2: green scene 13:00-13:04
    for k in range(5):
        write_jpeg(root / f"r{k}.jpg", (210, 40, 40), f"2026:12:01 09:0{k}:00", seed=k)
        write_jpeg(root / f"b{k}.jpg", (40, 40, 210), f"2026:12:01 09:1{k}:00", seed=10 + k)
        write_jpeg(root / f"g{k}.jpg", (40, 200, 40), f"2026:12:01 13:0{k}:00", seed=20 + k)
    write_jpeg(tmp_path / "WhatsApp Images" / "IMG-20261201-WA0001.jpg", (128, 128, 128), None)
    write_jpeg(root / "old.jpg", (210, 40, 40), "2026:11:30 23:30:00")  # outside the range


def _opts(**kw):
    return Options(recipe="timeline", zone=JKT,
                   start=datetime(2026, 12, 1, 0, 0, tzinfo=JKT), end=datetime(2026, 12, 2, 0, 0, tzinfo=JKT), **kw)


def _names(prop, folder):
    return sorted(Path(prop.items[u.item_id].path).stem for u in folder.units)


def test_organize_timeline_end_to_end(tmp_path):
    _event(tmp_path)
    prop = organize(scan_folder(tmp_path), ColorHistEmbedder(), _opts())
    assert len(prop.sessions) == 2
    groups = [_names(prop, f) for f in prop.folders]
    assert groups == [[f"r{k}" for k in range(5)], [f"b{k}" for k in range(5)], [f"g{k}" for k in range(5)]]
    assert [f.session_index for f in prop.folders] == [0, 0, 1]
    assert all(1 <= len(f.best) <= 5 for f in prop.folders)


def test_organize_excludes_whatsapp_and_out_of_range_by_default(tmp_path):
    _event(tmp_path)
    prop = organize(scan_folder(tmp_path), ColorHistEmbedder(), _opts())
    stems = {Path(i.path).stem for i in prop.items.values()}
    assert "IMG-20261201-WA0001" not in stems and "old" not in stems


def test_organize_can_include_whatsapp(tmp_path):
    _event(tmp_path)
    prop = organize(scan_folder(tmp_path), ColorHistEmbedder(),
                    _opts(include={Origin.CAMERA, Origin.OTHER, Origin.DOWNLOAD, Origin.WHATSAPP}))
    assert any(i.origin == Origin.WHATSAPP for i in prop.items.values())


def test_video_shots_become_units_placed_at_absolute_time(tmp_path):
    make_video(tmp_path / "Camera" / "v.mp4", colors=("red", "blue"), seconds=3, creation="2026-12-01T02:00:00Z")
    prop = organize(scan_folder(tmp_path), ColorHistEmbedder(), _opts())
    shots = [u for f in prop.folders for u in f.units if u.kind == "shot"]
    assert len(shots) == 2
    assert sorted(u.t_ms for u in shots)[1] - sorted(u.t_ms for u in shots)[0] == pytest.approx(3000, abs=600)


def test_burst_members_follow_their_representative(tmp_path):
    root = tmp_path / "Camera"
    for k in range(4):  # identical-looking frames 1 s apart -> one burst
        write_jpeg(root / f"burst{k}.jpg", (210, 40, 40), f"2026:12:01 09:00:0{k}", seed=0)
    prop = organize(scan_folder(tmp_path), ColorHistEmbedder(), _opts())
    assert len(prop.folders) == 1
    [u] = prop.folders[0].units
    assert len(u.members) == 4

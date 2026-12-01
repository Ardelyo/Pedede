"""Walk a folder and read metadata: desktop stand-in for MediaStore + ExifInterface + MediaMetadataRetriever."""
from __future__ import annotations

import json
import os
import re
import subprocess
from datetime import datetime
from pathlib import Path

from PIL import Image

from .model import RawMedia

try:  # HEIC from iPhones / some Androids
    from pillow_heif import register_heif_opener
    register_heif_opener()
except Exception:  # pragma: no cover
    pass

IMAGE_EXT = {".jpg", ".jpeg", ".png", ".webp", ".heic", ".heif"}
VIDEO_EXT = {".mp4", ".mov", ".m4v", ".3gp", ".mkv", ".webm"}


def _ratio(v) -> float:
    try:
        return float(v)
    except TypeError:
        return v[0] / v[1]


def _gps(gps: dict) -> tuple[float, float] | None:
    try:
        lat = sum(_ratio(x) / 60 ** i for i, x in enumerate(gps[2]))
        lon = sum(_ratio(x) / 60 ** i for i, x in enumerate(gps[4]))
        if gps.get(1) in ("S", b"S"):
            lat = -lat
        if gps.get(3) in ("W", b"W"):
            lon = -lon
        if lat == 0 and lon == 0:
            return None
        return (lat, lon)
    except Exception:
        return None


def read_image(path: Path) -> RawMedia:
    dt = off = model = None
    geo = None
    try:
        with Image.open(path) as im:
            exif = im.getexif()
            model = exif.get(0x0110)
            sub = exif.get_ifd(0x8769)
            dt = sub.get(36867) or exif.get(0x0132)
            off = sub.get(36881) or sub.get(36880)
            geo = _gps(exif.get_ifd(0x8825))
    except Exception:
        pass
    st = path.stat()
    return RawMedia(path=str(path), type="image", name=path.name, bucket=path.parent.name,
                    exif_datetime_original=dt, exif_offset=off, mtime_s=st.st_mtime, size=st.st_size,
                    geo=geo, camera_model=(model.strip() if isinstance(model, str) else None))


_ISO6709 = re.compile(r"([+-]\d+(?:\.\d+)?)([+-]\d+(?:\.\d+)?)")


def read_video(path: Path) -> RawMedia:
    st = path.stat()
    created = dur = geo = None
    try:
        out = subprocess.run(["ffprobe", "-v", "error", "-print_format", "json", "-show_format", str(path)],
                             capture_output=True, text=True, timeout=30).stdout
        fmt = json.loads(out).get("format", {})
        tags = {k.lower(): v for k, v in (fmt.get("tags") or {}).items()}
        if ct := tags.get("creation_time"):
            d = datetime.fromisoformat(ct.replace("Z", "+00:00"))
            if d.year >= 2000:  # some phones write 1970/1904 when the clock is unknown
                created = int(d.timestamp() * 1000)
        if fmt.get("duration"):
            dur = int(float(fmt["duration"]) * 1000)
        loc = tags.get("location") or tags.get("com.apple.quicktime.location.iso6709")
        if loc and (m := _ISO6709.match(loc)):
            geo = (float(m.group(1)), float(m.group(2)))
    except Exception:
        pass
    return RawMedia(path=str(path), type="video", name=path.name, bucket=path.parent.name,
                    video_creation_utc_ms=created, mtime_s=st.st_mtime, size=st.st_size, geo=geo, duration_ms=dur)


def scan_folder(root) -> list[RawMedia]:
    out: list[RawMedia] = []
    for dirpath, dirnames, files in os.walk(root):
        dirnames[:] = sorted(d for d in dirnames if not d.startswith("."))
        for f in sorted(files):
            p = Path(dirpath) / f
            ext = p.suffix.lower()
            if ext in IMAGE_EXT:
                out.append(read_image(p))
            elif ext in VIDEO_EXT:
                out.append(read_video(p))
    return out

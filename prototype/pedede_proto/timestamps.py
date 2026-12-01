"""Capture-time resolution. Priority order from docs/04-ai-agentic.md §3.1."""
from __future__ import annotations

import re
from datetime import datetime, time, timezone, timedelta
from zoneinfo import ZoneInfo

from .model import RawMedia, ResolvedTime, TimeSource, Origin

_LOCAL_PATTERNS = [
    re.compile(r"^(?:IMG|VID)_(\d{8})_(\d{6})"),
    re.compile(r"^Screenshot_(\d{8})-(\d{6})"),
]
_PIXEL = re.compile(r"^PXL_(\d{8})_(\d{6})(\d{3})?")
_WHATSAPP = re.compile(r"^(?:IMG|VID|AUD|PTT)-(\d{8})-WA\d+", re.IGNORECASE)


def _ms(dt: datetime) -> int:
    return int(round(dt.timestamp() * 1000))


def _parse_offset(s: str | None) -> int | None:
    if not s:
        return None
    m = re.fullmatch(r"\s*([+-])(\d{2}):?(\d{2})\s*", s)
    if not m:
        return None
    sign = 1 if m.group(1) == "+" else -1
    return sign * (int(m.group(2)) * 60 + int(m.group(3)))


def _parse_exif(s: str | None) -> datetime | None:
    if not s:
        return None
    try:
        return datetime.strptime(s.strip()[:19], "%Y:%m:%d %H:%M:%S")
    except ValueError:
        return None


def resolve(raw: RawMedia, zone: ZoneInfo) -> ResolvedTime:
    exif = _parse_exif(raw.exif_datetime_original)
    if exif is not None:
        off = _parse_offset(raw.exif_offset)
        if off is not None:
            dt = exif.replace(tzinfo=timezone(timedelta(minutes=off)))
            return ResolvedTime(_ms(dt), off, TimeSource.EXIF_OFFSET)
        dt = exif.replace(tzinfo=zone)
        return ResolvedTime(_ms(dt), _offset_min(dt), TimeSource.EXIF_LOCAL)

    if raw.video_creation_utc_ms:
        return ResolvedTime(raw.video_creation_utc_ms, None, TimeSource.VIDEO_UTC)

    name = raw.name
    if m := _PIXEL.match(name):
        dt = datetime.strptime(m.group(1) + m.group(2), "%Y%m%d%H%M%S").replace(tzinfo=timezone.utc)
        ms = _ms(dt) + int(m.group(3) or 0)
        return ResolvedTime(ms, 0, TimeSource.FILENAME_UTC)
    for pat in _LOCAL_PATTERNS:
        if m := pat.match(name):
            try:
                dt = datetime.strptime(m.group(1) + m.group(2), "%Y%m%d%H%M%S").replace(tzinfo=zone)
            except ValueError:
                break
            return ResolvedTime(_ms(dt), _offset_min(dt), TimeSource.FILENAME_LOCAL)
    if m := _WHATSAPP.match(name):
        try:
            day = datetime.strptime(m.group(1), "%Y%m%d").date()
            tod = datetime.fromtimestamp(raw.mtime_s, zone).time() if raw.mtime_s else time(12, 0)
            dt = datetime.combine(day, tod).replace(tzinfo=zone)
            return ResolvedTime(_ms(dt), _offset_min(dt), TimeSource.FILENAME_DATE_ONLY)
        except ValueError:
            pass

    return ResolvedTime(int(round(raw.mtime_s * 1000)), None, TimeSource.MODIFIED)


def _offset_min(dt: datetime) -> int | None:
    off = dt.utcoffset()
    return int(off.total_seconds() // 60) if off is not None else None


def classify_origin(name: str, bucket: str) -> Origin:
    b = bucket.lower()
    if _WHATSAPP.match(name) or "whatsapp" in b:
        return Origin.WHATSAPP
    if name.lower().startswith("screenshot") or "screenshot" in b:
        return Origin.SCREENSHOT
    if b in ("camera", "dcim", "100media") or _PIXEL.match(name) or _LOCAL_PATTERNS[0].match(name):
        return Origin.CAMERA
    if "download" in b:
        return Origin.DOWNLOAD
    return Origin.OTHER

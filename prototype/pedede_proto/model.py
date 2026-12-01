"""Domain types shared by the prototype. Mirrors core:model in docs/03-arsitektur.md."""
from __future__ import annotations

from dataclasses import dataclass, field
from enum import Enum

GeoPoint = tuple[float, float]  # (lat, lon)


class TimeSource(str, Enum):
    EXIF_OFFSET = "EXIF_OFFSET"
    EXIF_LOCAL = "EXIF_LOCAL"
    VIDEO_UTC = "VIDEO_UTC"
    FILENAME_LOCAL = "FILENAME_LOCAL"
    FILENAME_UTC = "FILENAME_UTC"
    FILENAME_DATE_ONLY = "FILENAME_DATE_ONLY"
    MODIFIED = "MODIFIED"

    @property
    def is_weak(self) -> bool:
        return self in (TimeSource.FILENAME_DATE_ONLY, TimeSource.MODIFIED)


class Origin(str, Enum):
    CAMERA = "CAMERA"
    WHATSAPP = "WHATSAPP"
    SCREENSHOT = "SCREENSHOT"
    DOWNLOAD = "DOWNLOAD"
    OTHER = "OTHER"


@dataclass(frozen=True)
class RawMedia:
    """File metadata before time resolution (desktop stand-in for a MediaStore row)."""
    path: str
    type: str  # "image" | "video"
    name: str
    bucket: str
    exif_datetime_original: str | None = None
    exif_offset: str | None = None
    video_creation_utc_ms: int | None = None
    mtime_s: float = 0.0
    size: int = 0
    geo: GeoPoint | None = None
    camera_model: str | None = None
    duration_ms: int | None = None


@dataclass
class MediaItem:
    id: int
    path: str
    type: str
    t_ms: int
    tz_offset_min: int | None
    time_source: TimeSource
    origin: Origin
    geo: GeoPoint | None = None
    camera_model: str | None = None
    duration_ms: int | None = None
    dhash: int | None = None
    burst_group: int | None = None


@dataclass(frozen=True)
class ResolvedTime:
    utc_ms: int
    tz_offset_min: int | None
    source: TimeSource


@dataclass
class Session:
    start_ms: int
    end_ms: int
    item_ids: list[int]
    centroid: GeoPoint | None


@dataclass
class Unit:
    """The thing that gets embedded and clustered: a photo, or one shot of a video."""
    uid: str
    item_id: int
    path: str
    kind: str  # "image" | "shot"
    t_ms: int
    geo: GeoPoint | None
    start_s: float = 0.0
    end_s: float = 0.0
    keyframes_s: list[float] = field(default_factory=list)
    members: list[int] = field(default_factory=list)  # burst members collapsed into this unit

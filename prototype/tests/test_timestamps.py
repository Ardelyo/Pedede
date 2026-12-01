from datetime import datetime, timezone
from zoneinfo import ZoneInfo

from pedede_proto.model import RawMedia, TimeSource, Origin
from pedede_proto.timestamps import resolve, classify_origin

JKT = ZoneInfo("Asia/Jakarta")


def utc(s: str) -> int:
    return int(datetime.fromisoformat(s.replace("Z", "+00:00")).timestamp() * 1000)


def raw(name="x.jpg", type="image", exif=None, offset=None, video_utc=None, mtime_s=0.0, bucket="Camera"):
    return RawMedia(path=f"/m/{name}", type=type, name=name, bucket=bucket,
                    exif_datetime_original=exif, exif_offset=offset,
                    video_creation_utc_ms=video_utc, mtime_s=mtime_s)


def test_exif_with_offset():
    r = resolve(raw(exif="2026:12:01 14:30:00", offset="+07:00"), JKT)
    assert (r.utc_ms, r.tz_offset_min, r.source) == (utc("2026-12-01T07:30:00Z"), 420, TimeSource.EXIF_OFFSET)


def test_exif_local_uses_device_zone():
    r = resolve(raw(exif="2026:12:01 14:30:00"), JKT)
    assert r.utc_ms == utc("2026-12-01T07:30:00Z")
    assert r.source == TimeSource.EXIF_LOCAL


def test_video_utc_and_photo_local_align():
    photo = resolve(raw(exif="2026:12:01 14:30:00"), JKT)
    video = resolve(raw(name="v.mp4", type="video", video_utc=utc("2026-12-01T07:30:00Z")), JKT)
    assert photo.utc_ms == video.utc_ms
    assert video.source == TimeSource.VIDEO_UTC


def test_pixel_filename_is_utc():
    r = resolve(raw(name="PXL_20261201_073000123.jpg"), JKT)
    assert (r.utc_ms, r.tz_offset_min, r.source) == (utc("2026-12-01T07:30:00.123Z"), 0, TimeSource.FILENAME_UTC)


def test_android_camera_filename_is_local():
    r = resolve(raw(name="VID_20261201_143000.mp4", type="video"), JKT)
    assert (r.utc_ms, r.source) == (utc("2026-12-01T07:30:00Z"), TimeSource.FILENAME_LOCAL)


def test_whatsapp_filename_uses_date_from_name_and_time_from_mtime():
    added = utc("2026-12-03T02:00:00Z") / 1000  # 09.00 WIB on 3 Dec
    r = resolve(raw(name="IMG-20261201-WA0001.jpg", mtime_s=added), JKT)
    assert r.utc_ms == utc("2026-12-01T02:00:00Z")  # 1 Dec, 09.00 WIB
    assert r.source == TimeSource.FILENAME_DATE_ONLY


def test_screenshot_filename_is_local():
    r = resolve(raw(name="Screenshot_20261201-143000.png"), JKT)
    assert r.utc_ms == utc("2026-12-01T07:30:00Z")


def test_corrupt_exif_falls_through_to_filename():
    r = resolve(raw(exif="0000:00:00 00:00:00", name="IMG_20261201_143000.jpg"), JKT)
    assert r.source == TimeSource.FILENAME_LOCAL


def test_last_resort_is_modified_time():
    r = resolve(raw(name="x.jpg", mtime_s=1_700_000_000.5), JKT)
    assert (r.utc_ms, r.source) == (1_700_000_000_500, TimeSource.MODIFIED)


def test_classify_origin():
    assert classify_origin("IMG-20261201-WA0001.jpg", "Pictures") == Origin.WHATSAPP
    assert classify_origin("a.jpg", "WhatsApp Images") == Origin.WHATSAPP
    assert classify_origin("Screenshot_20261201-143000.png", "Pictures") == Origin.SCREENSHOT
    assert classify_origin("a.jpg", "Screenshots") == Origin.SCREENSHOT
    assert classify_origin("a.jpg", "Camera") == Origin.CAMERA
    assert classify_origin("PXL_20261201_073000123.jpg", "x") == Origin.CAMERA
    assert classify_origin("a.jpg", "Download") == Origin.DOWNLOAD
    assert classify_origin("a.jpg", "misc") == Origin.OTHER

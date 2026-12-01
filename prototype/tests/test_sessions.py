import pytest

from pedede_proto.model import MediaItem, TimeSource, Origin
from pedede_proto.sessions import split_sessions, haversine_m

MIN = 60_000


def item(id, t, geo=None):
    return MediaItem(id=id, path=f"/m/{id}.jpg", type="image", t_ms=t, tz_offset_min=None,
                     time_source=TimeSource.EXIF_OFFSET, origin=Origin.CAMERA, geo=geo)


def ids(sessions):
    return [s.item_ids for s in sessions]


def test_empty_input_gives_no_sessions():
    assert split_sessions([]) == []


def test_gap_over_45_minutes_splits():
    s = split_sessions([item(1, 0), item(2, 44 * MIN), item(3, (44 + 46) * MIN)])
    assert ids(s) == [[1, 2], [3]]


def test_exactly_45_minutes_does_not_split():
    assert len(split_sessions([item(1, 0), item(2, 45 * MIN)])) == 1


def test_geo_jump_with_gap_splits():
    a, b = (-6.2000, 106.8166), (-6.2300, 106.8166)  # ~3.3 km apart
    assert len(split_sessions([item(1, 0, a), item(2, 11 * MIN, b)])) == 2


def test_geo_jump_without_enough_gap_does_not_split():
    a, b = (-6.20, 106.8166), (-6.23, 106.8166)
    assert len(split_sessions([item(1, 0, a), item(2, 5 * MIN, b)])) == 1


def test_geo_jump_compares_with_last_item_that_has_geo():
    a, b = (-6.20, 106.8166), (-6.23, 106.8166)
    s = split_sessions([item(1, 0, a), item(2, 5 * MIN, None), item(3, 16 * MIN, b)])
    assert ids(s) == [[1, 2], [3]]


def test_identical_timestamps_stay_in_one_session_with_stable_order():
    s = split_sessions([item(3, 1000), item(1, 1000), item(2, 1000)])
    assert ids(s) == [[1, 2, 3]]


def test_session_bounds_and_centroid():
    s = split_sessions([item(1, 0, (-6.0, 106.0)), item(2, 10 * MIN, (-6.2, 106.2)), item(3, 20 * MIN)])
    assert (s[0].start_ms, s[0].end_ms) == (0, 20 * MIN)
    assert s[0].centroid == pytest.approx((-6.1, 106.1))


def test_haversine_known_distance():
    assert haversine_m((-6.20, 106.8166), (-6.23, 106.8166)) == pytest.approx(3335.8, abs=5)

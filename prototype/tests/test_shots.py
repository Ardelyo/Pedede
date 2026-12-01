import pytest

from pedede_proto.shots import find_boundaries, shots_from_boundaries, keyframe_times, chi2_distance


def test_chi2_identical_is_zero_and_disjoint_is_one():
    assert chi2_distance([0.5, 0.5, 0, 0], [0.5, 0.5, 0, 0]) == 0
    assert chi2_distance([1, 0], [0, 1]) == pytest.approx(1.0)


def test_single_clear_cut_is_found():
    # distances between consecutive samples at 2 fps; cut between sample 10 and 11
    d = [0.02] * 10 + [0.9] + [0.02] * 10
    assert find_boundaries(d, sample_fps=2.0) == [11]


def test_static_video_has_no_cut():
    assert find_boundaries([0.01, 0.012, 0.011, 0.013] * 5, sample_fps=2.0) == []


def test_cuts_closer_than_min_shot_are_dropped():
    d = [0.02] * 6 + [0.9, 0.8] + [0.02] * 6  # second spike only 0.5 s after the first
    assert find_boundaries(d, sample_fps=2.0, min_shot_s=1.0) == [7]


def test_shots_from_boundaries_cover_whole_video():
    assert shots_from_boundaries([11], sample_fps=2.0, duration_s=12.0) == [(0.0, 5.5), (5.5, 12.0)]
    assert shots_from_boundaries([], sample_fps=2.0, duration_s=3.0) == [(0.0, 3.0)]


def test_keyframes_short_shot_is_middle_only():
    assert keyframe_times(2.0, 6.0) == [4.0]


def test_keyframes_long_shot_adds_one_per_five_seconds_capped_at_eight():
    assert keyframe_times(0.0, 20.0) == [10.0, 2.5, 7.5, 12.5, 17.5]
    assert len(keyframe_times(0.0, 300.0)) == 8

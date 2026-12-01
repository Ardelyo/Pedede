import numpy as np
import pytest

from pedede_proto.cluster import ClusterParams, combined_distance, agglomerative, merge_small, cluster_units

MIN = 60_000


def unit_vecs(*angles_deg):
    a = np.radians(angles_deg)
    return np.stack([np.cos(a), np.sin(a)], axis=1)


def test_combined_distance_weights_terms():
    e = unit_vecs(0, 90)
    D = combined_distance(e, np.array([0, 15 * MIN]), [None, None], ClusterParams(alpha=0.7, beta=0.2, gamma=0.1, time_scale_ms=30 * MIN))
    # (1 - cos 90°) = 1 -> 0.7 ; time 15/30 -> 0.1 ; no geo -> 0
    assert D[0, 1] == pytest.approx(0.8)
    assert D[1, 0] == D[0, 1] and D[0, 0] == 0


def test_geo_term_capped_at_one():
    e = unit_vecs(0, 0)
    D = combined_distance(e, np.array([0, 0]), [(-6.20, 106.8), (-6.30, 106.8)], ClusterParams(alpha=0.7, beta=0.2, gamma=0.1, geo_scale_m=500))
    assert D[0, 1] == pytest.approx(0.1)


def test_agglomerative_two_obvious_groups():
    D = np.array([[0, .1, .9, .9], [.1, 0, .9, .9], [.9, .9, 0, .1], [.9, .9, .1, 0]])
    assert agglomerative(D, threshold=0.35, contiguous=False) == [0, 0, 1, 1]


def test_contiguous_mode_never_merges_non_adjacent():
    # items 0 and 2 identical, 1 different: contiguous -> three runs; free -> {0,2},{1}
    D = np.array([[0, .9, 0], [.9, 0, .9], [0, .9, 0]])
    assert agglomerative(D, threshold=0.35, contiguous=True) == [0, 1, 2]
    free = agglomerative(D, threshold=0.35, contiguous=False)
    assert free[0] == free[2] != free[1]


def test_labels_are_numbered_in_order_of_first_appearance():
    D = np.array([[0, .9, .9], [.9, 0, .1], [.9, .1, 0]])
    assert agglomerative(D, threshold=0.35, contiguous=True) == [0, 1, 1]


def test_merge_small_attaches_to_close_neighbour_else_misc():
    D = np.full((6, 6), 0.9)
    np.fill_diagonal(D, 0)
    for grp in ([0, 1, 2], [3, 4]):
        for i in grp:
            for j in grp:
                if i != j:
                    D[i, j] = 0.1
    for i in (3, 4):
        for j in (0, 1, 2):
            D[i, j] = D[j, i] = 0.4                # cluster {3,4} near-ish to {0,1,2}
    labels = [0, 0, 0, 1, 1, 2]                    # 5 is far from everything
    out = merge_small(labels, D, threshold=0.35, min_size=3, factor=1.3, contiguous=True)
    assert out == [0, 0, 0, 0, 0, -1]


def test_cluster_units_end_to_end_small():
    e = unit_vecs(0, 2, 4, 90, 92, 94)
    t = np.array([0, 1, 2, 3, 4, 5]) * MIN
    labels = cluster_units(e, t, [None] * 6, ClusterParams(), contiguous=True)
    assert labels == [0, 0, 0, 1, 1, 1]

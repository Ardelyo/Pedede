"""Scene clustering: combined content/time/place distance + average-linkage agglomerative (docs/04 §3.5)."""
from __future__ import annotations

from dataclasses import dataclass

import numpy as np

from .sessions import haversine_m


@dataclass(frozen=True)
class ClusterParams:
    alpha: float = 0.70          # content (1 - cosine)
    beta: float = 0.20           # time
    gamma: float = 0.10          # place
    time_scale_ms: float = 30 * 60_000
    geo_scale_m: float = 500.0
    threshold: float = 0.35      # tau
    min_size: int = 3
    small_factor: float = 1.3


def combined_distance(emb: np.ndarray, t_ms: np.ndarray, geo: list, p: ClusterParams) -> np.ndarray:
    e = emb / np.clip(np.linalg.norm(emb, axis=1, keepdims=True), 1e-12, None)
    content = np.clip(1.0 - e @ e.T, 0.0, 2.0)
    t = np.asarray(t_ms, float)
    tim = np.minimum(1.0, np.abs(t[:, None] - t[None, :]) / p.time_scale_ms)
    n = len(t)
    g = np.zeros((n, n))
    if p.gamma:
        idx = [i for i in range(n) if geo[i]]
        for a in range(len(idx)):
            for b in range(a + 1, len(idx)):
                i, j = idx[a], idx[b]
                g[i, j] = g[j, i] = min(1.0, haversine_m(geo[i], geo[j]) / p.geo_scale_m)
    D = p.alpha * content + p.beta * tim + p.gamma * g
    np.fill_diagonal(D, 0.0)
    return D


def _renumber(labels: list[int]) -> list[int]:
    m: dict[int, int] = {}
    out = []
    for l in labels:
        if l < 0:
            out.append(-1)
            continue
        if l not in m:
            m[l] = len(m)
        out.append(m[l])
    return out


def agglomerative(D: np.ndarray, threshold: float, contiguous: bool) -> list[int]:
    n = len(D)
    if n == 0:
        return []
    if n == 1:
        return [0]
    if not contiguous:
        from scipy.cluster.hierarchy import linkage, fcluster
        from scipy.spatial.distance import squareform
        Z = linkage(squareform(D, checks=False), method="average")
        return _renumber(list(fcluster(Z, t=threshold, criterion="distance")))
    clusters: list[list[int]] = [[i] for i in range(n)]

    def link(a, b):
        return float(D[np.ix_(a, b)].mean())

    gaps = [link(clusters[i], clusters[i + 1]) for i in range(n - 1)]
    while gaps:
        k = int(np.argmin(gaps))
        if gaps[k] > threshold:
            break
        clusters[k] = clusters[k] + clusters.pop(k + 1)
        gaps.pop(k)
        if k > 0:
            gaps[k - 1] = link(clusters[k - 1], clusters[k])
        if k < len(clusters) - 1:
            gaps[k] = link(clusters[k], clusters[k + 1])
    labels = [0] * n
    for ci, members in enumerate(clusters):
        for m in members:
            labels[m] = ci
    return labels


def merge_small(labels: list[int], D: np.ndarray, threshold: float, min_size: int = 3,
                factor: float = 1.3, contiguous: bool = True) -> list[int]:
    """Clusters smaller than min_size join the closest (adjacent, if contiguous) cluster when its
    average distance < threshold * factor; otherwise their items get -1 ("Lainnya")."""
    labels = list(labels)
    order = []  # cluster ids in order of first appearance
    for l in labels:
        if l not in order:
            order.append(l)
    members = {c: [i for i, l in enumerate(labels) if l == c] for c in order}
    for c in sorted(order, key=lambda c: len(members[c])):
        if len(members[c]) >= min_size or not members[c]:
            continue
        live = [o for o in order if members[o] and o != c]
        if contiguous:
            pos = order.index(c)
            left = next((o for o in reversed(order[:pos]) if members[o]), None)
            right = next((o for o in order[pos + 1:] if members[o]), None)
            live = [o for o in (left, right) if o is not None]
        best, best_d = None, float("inf")
        for o in live:
            d = float(D[np.ix_(members[c], members[o])].mean())
            if d < best_d:
                best, best_d = o, d
        if best is not None and best_d < threshold * factor:
            members[best] = sorted(members[best] + members[c])
        else:
            for i in members[c]:
                labels[i] = -1
        members[c] = []
    for c, ms in members.items():
        for i in ms:
            labels[i] = c
    return _renumber(labels)


def cluster_units(emb: np.ndarray, t_ms: np.ndarray, geo: list, p: ClusterParams, contiguous: bool) -> list[int]:
    D = combined_distance(emb, t_ms, geo, p)
    labels = agglomerative(D, p.threshold, contiguous)
    if p.min_size > 1:
        labels = merge_small(labels, D, p.threshold, p.min_size, p.small_factor, contiguous)
    return labels

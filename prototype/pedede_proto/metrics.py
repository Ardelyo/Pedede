"""Clustering quality vs. ground truth (docs/04 §8)."""
from __future__ import annotations

from collections import Counter


def _pairs(counts) -> int:
    return sum(c * (c - 1) // 2 for c in counts)


def pairwise_scores(pred: list, gt: list) -> tuple[float, float, float]:
    """Pairwise precision/recall/F1: a pair is positive when both items share a cluster."""
    tp = _pairs(Counter(zip(pred, gt)).values())
    pp = _pairs(Counter(pred).values())
    gp = _pairs(Counter(gt).values())
    p = tp / pp if pp else 1.0
    r = tp / gp if gp else 1.0
    f = 2 * p * r / (p + r) if p + r else 0.0
    return p, r, f


def ari(pred: list, gt: list) -> float:
    from sklearn.metrics import adjusted_rand_score
    return float(adjusted_rand_score(gt, pred))

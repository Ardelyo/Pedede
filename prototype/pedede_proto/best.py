"""Best-shot ranking: quality + diversity via MMR (docs/04 §3.7). Face signal is left for the Android build."""
from __future__ import annotations

import numpy as np
from PIL import Image


def sharpness(im: Image.Image, size: int = 512) -> float:
    """Variance of the Laplacian on a downscaled greyscale image."""
    g = im.convert("L")
    g.thumbnail((size, size))
    a = np.asarray(g, float)
    if a.shape[0] < 3 or a.shape[1] < 3:
        return 0.0
    lap = -4 * a[1:-1, 1:-1] + a[:-2, 1:-1] + a[2:, 1:-1] + a[1:-1, :-2] + a[1:-1, 2:]
    return float(lap.var())


def exposure(im: Image.Image) -> float:
    """1 at mid-grey mean with no clipping, falling toward 0 for dark/blown images."""
    g = np.asarray(im.convert("L").resize((128, 128)), float) / 255
    clipped = float(((g < 0.02) | (g > 0.98)).mean())
    return max(0.0, 1 - 2 * abs(g.mean() - 0.5)) * (1 - clipped)


def quality_scores(sharp: list[float], expo: list[float], centrality: list[float]) -> np.ndarray:
    s = np.asarray(sharp, float)
    rank = s.argsort().argsort() / max(len(s) - 1, 1) if len(s) > 1 else np.ones(len(s))
    return 0.5 * rank + 0.25 * np.asarray(expo, float) + 0.25 * np.asarray(centrality, float)


def pick_best(emb: np.ndarray, quality: np.ndarray, k: int = 5, lam: float = 0.7) -> list[int]:
    """Maximal marginal relevance: lam * quality - (1 - lam) * max similarity to already picked."""
    e = emb / np.clip(np.linalg.norm(emb, axis=1, keepdims=True), 1e-12, None)
    chosen: list[int] = []
    rest = list(range(len(quality)))
    while rest and len(chosen) < k:
        def score(i):
            sim = max((float(e[i] @ e[j]) for j in chosen), default=0.0)
            return lam * quality[i] - (1 - lam) * sim
        best = max(rest, key=score)
        chosen.append(best)
        rest.remove(best)
    return chosen

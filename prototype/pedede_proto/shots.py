"""Video shot-boundary detection with HSV histograms (docs/04 §3.3)."""
from __future__ import annotations

import math

import numpy as np


def chi2_distance(a, b) -> float:
    """Symmetric chi-square on normalised histograms, range [0, 1]."""
    a, b = np.asarray(a, float), np.asarray(b, float)
    s = a + b
    mask = s > 0
    return float(0.5 * np.sum((a[mask] - b[mask]) ** 2 / s[mask]))


def find_boundaries(dists: list[float], sample_fps: float, min_shot_s: float = 1.0,
                    k_sigma: float = 3.0, min_abs: float = 0.3) -> list[int]:
    """dists[i] = distance between sample i and i+1. Returns sample indices where a new shot starts."""
    if not dists:
        return []
    d = np.asarray(dists, float)
    med = float(np.median(d))
    mad = float(np.median(np.abs(d - med))) * 1.4826  # robust sigma: cuts don't inflate it
    thr = max(med + k_sigma * mad, min_abs)
    min_gap = max(1, int(round(min_shot_s * sample_fps)))
    out: list[int] = []
    last = 0
    for i, v in enumerate(d):
        start = i + 1
        if v > thr and start - last >= min_gap:
            out.append(start)
            last = start
    return out


def shots_from_boundaries(boundaries: list[int], sample_fps: float, duration_s: float) -> list[tuple[float, float]]:
    edges = [0.0] + [b / sample_fps for b in boundaries] + [duration_s]
    return [(edges[i], edges[i + 1]) for i in range(len(edges) - 1) if edges[i + 1] > edges[i]]


def keyframe_times(start_s: float, end_s: float, every_s: float = 5.0, long_s: float = 10.0, cap: int = 8) -> list[float]:
    times = [(start_s + end_s) / 2]
    if end_s - start_s > long_s:
        n = int(math.floor((end_s - start_s) / every_s))
        extra = [start_s + every_s * (k + 0.5) for k in range(n)]
        times += extra
    return times[:cap]


def _hist(frame_bgr) -> np.ndarray:
    import cv2
    hsv = cv2.cvtColor(frame_bgr, cv2.COLOR_BGR2HSV)
    h = cv2.calcHist([hsv], [0, 1, 2], None, [16, 4, 4], [0, 180, 0, 256, 0, 256]).flatten()
    return h / max(h.sum(), 1)


def detect_shots(path: str, sample_fps: float = 2.0, width: int = 160) -> tuple[list[tuple[float, float]], float]:
    """Returns (shots as (start_s, end_s), duration_s)."""
    import cv2
    cap = cv2.VideoCapture(path)
    fps = cap.get(cv2.CAP_PROP_FPS) or 30.0
    n = int(cap.get(cv2.CAP_PROP_FRAME_COUNT) or 0)
    duration = n / fps if n else 0.0
    step = max(1, int(round(fps / sample_fps)))
    hists, idx = [], 0
    while True:
        ok = cap.grab()
        if not ok:
            break
        if idx % step == 0:
            ok, frame = cap.retrieve()
            if ok:
                h0, w0 = frame.shape[:2]
                frame = cv2.resize(frame, (width, max(1, int(h0 * width / w0))))
                hists.append(_hist(frame))
        idx += 1
    cap.release()
    if not duration:
        duration = idx / fps
    eff_fps = fps / step
    dists = [chi2_distance(hists[i], hists[i + 1]) for i in range(len(hists) - 1)]
    return shots_from_boundaries(find_boundaries(dists, eff_fps), eff_fps, duration), duration


def grab_frame(path: str, t_s: float):
    """Return a PIL image of the frame at t_s."""
    import cv2
    from PIL import Image
    cap = cv2.VideoCapture(path)
    cap.set(cv2.CAP_PROP_POS_MSEC, t_s * 1000)
    ok, frame = cap.read()
    cap.release()
    if not ok:
        return None
    return Image.fromarray(cv2.cvtColor(frame, cv2.COLOR_BGR2RGB))

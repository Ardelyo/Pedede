"""Perceptual dHash and burst/near-duplicate grouping (docs/04 §3.5)."""
from __future__ import annotations

from PIL import Image

from .model import MediaItem


def dhash_from_gray9x8(gray: list[int]) -> int:
    """72 grey values row by row (9 wide, 8 high); bit = 1 when left pixel > right pixel."""
    h = 0
    for row in range(8):
        for col in range(8):
            left, right = gray[row * 9 + col], gray[row * 9 + col + 1]
            h = (h << 1) | (1 if left > right else 0)
    return h


def dhash_image(im: Image.Image) -> int:
    g = im.convert("L").resize((9, 8), Image.Resampling.LANCZOS)
    return dhash_from_gray9x8(list(g.tobytes()))


def hamming(a: int, b: int) -> int:
    return (a ^ b).bit_count()


def group_bursts(items: list[MediaItem], max_hamming: int = 6, max_delta_ms: int = 10_000) -> dict[int, int]:
    """Return item id -> burst group id (id of the group's first item). Singletons are omitted."""
    cands = sorted((i for i in items if i.type == "image" and i.dhash is not None), key=lambda i: (i.t_ms, i.id))
    out: dict[int, int] = {}
    group: list[MediaItem] = []

    def flush():
        if len(group) > 1:
            for m in group:
                out[m.id] = group[0].id

    for it in cands:
        if group:
            last = group[-1]
            if it.t_ms - last.t_ms <= max_delta_ms and hamming(it.dhash, last.dhash) <= max_hamming:
                group.append(it)
                continue
            flush()
        group = [it]
    flush()
    return out

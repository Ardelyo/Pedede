"""Time/location sessions. Defaults from docs/04-ai-agentic.md §3.2."""
from __future__ import annotations

import math
from dataclasses import dataclass

from .model import MediaItem, Session, GeoPoint

MIN_MS = 60_000


@dataclass(frozen=True)
class SessionConfig:
    gap_minutes: float = 45
    geo_jump_m: float = 2000.0
    geo_jump_min_gap_minutes: float = 10


def haversine_m(a: GeoPoint, b: GeoPoint) -> float:
    r = 6_371_008.8
    la1, lo1, la2, lo2 = map(math.radians, (a[0], a[1], b[0], b[1]))
    h = math.sin((la2 - la1) / 2) ** 2 + math.cos(la1) * math.cos(la2) * math.sin((lo2 - lo1) / 2) ** 2
    return 2 * r * math.asin(math.sqrt(h))


def _centroid(items: list[MediaItem]) -> GeoPoint | None:
    pts = [i.geo for i in items if i.geo]
    if not pts:
        return None
    return (sum(p[0] for p in pts) / len(pts), sum(p[1] for p in pts) / len(pts))


def split_sessions(items: list[MediaItem], config: SessionConfig = SessionConfig()) -> list[Session]:
    ordered = sorted(items, key=lambda i: (i.t_ms, i.id))
    groups: list[list[MediaItem]] = []
    last_geo: GeoPoint | None = None
    for it in ordered:
        if groups:
            prev = groups[-1][-1]
            gap = it.t_ms - prev.t_ms
            new = gap > config.gap_minutes * MIN_MS
            if (not new and it.geo and last_geo and gap > config.geo_jump_min_gap_minutes * MIN_MS
                    and haversine_m(it.geo, last_geo) > config.geo_jump_m):
                new = True
            if new:
                groups.append([])
                last_geo = None
        else:
            groups.append([])
        groups[-1].append(it)
        if it.geo:
            last_geo = it.geo
    return [Session(g[0].t_ms, g[-1].t_ms, [i.id for i in g], _centroid(g)) for g in groups]

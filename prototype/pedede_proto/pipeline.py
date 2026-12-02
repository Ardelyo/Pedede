"""End-to-end organizer: metadata -> sessions -> shots -> embeddings -> scenes -> labels -> best shots."""
from __future__ import annotations

import time
from dataclasses import dataclass, field
from datetime import datetime
from typing import Callable
from zoneinfo import ZoneInfo

import numpy as np
from PIL import Image, ImageOps

from .best import exposure, pick_best, quality_scores, sharpness
from .burst import dhash_image, group_bursts
from .cluster import ClusterParams, cluster_units
from .embed import EmbeddingCache
from .labels import LABEL_BANKS, assign_label, build_prototypes
from .model import MediaItem, Origin, RawMedia, Session, Unit
from .sessions import SessionConfig, split_sessions
from .shots import detect_shots, grab_frame, keyframe_times
from .timestamps import classify_origin, resolve

RECIPES = {
    # per_session: cluster inside each session; contiguous: only merge neighbours in time
    "timeline": dict(per_session=True, contiguous=True, bank="video_bins", group_by_label=False, beta=0.20, gamma=0.10),
    "video_bins": dict(per_session=False, contiguous=False, bank="video_bins", group_by_label=True, beta=0.05, gamma=0.10),
    "category": dict(per_session=False, contiguous=False, bank="category", group_by_label=True, beta=0.0, gamma=0.0),
}

DEFAULT_INCLUDE = frozenset({Origin.CAMERA, Origin.OTHER, Origin.DOWNLOAD})


def default_params(recipe: str, embedder, tau: float | None = None, min_size: int | None = None) -> ClusterParams:
    """Recipe weights + the distance threshold calibrated for this embedder (see prototype/RESULTS.md)."""
    r = RECIPES[recipe]
    return ClusterParams(alpha=1.0 - r["beta"] - r["gamma"], beta=r["beta"], gamma=r["gamma"],
                         threshold=tau if tau is not None else getattr(embedder, "default_tau", 0.35),
                         min_size=min_size if min_size is not None else getattr(embedder, "default_min_size", 3))


@dataclass
class Options:
    recipe: str = "timeline"
    zone: ZoneInfo = field(default_factory=lambda: ZoneInfo("Asia/Jakarta"))
    start: datetime | None = None
    end: datetime | None = None
    include: set = field(default_factory=lambda: set(DEFAULT_INCLUDE))
    include_photo: bool = True
    include_video: bool = True
    session: SessionConfig = field(default_factory=SessionConfig)
    cluster: ClusterParams | None = None
    label_min_score: float = 0.0
    label_min_margin: float = 0.01
    label_prompt: str | None = "SearchQuery"
    best_k: int = 5
    image_side: int = 768
    cache_dir: str | None = None
    progress: Callable[[str, int, int], None] | None = None


@dataclass
class Folder:
    title: str
    session_index: int | None
    label: str | None
    label_score: float
    units: list[Unit]
    best: list[str]
    start_ms: int
    end_ms: int
    is_misc: bool = False


@dataclass
class Proposal:
    recipe: str
    zone: ZoneInfo
    embedder_sig: str
    items: dict[int, MediaItem]
    sessions: list[Session]
    units: list[Unit]
    folders: list[Folder]
    timings: dict[str, float]

    def leaves(self) -> list[tuple[str, int, int]]:
        """(leaf key, item id, folder index) for every photo (burst members expanded) and every video shot."""
        out = []
        for fi, f in enumerate(self.folders):
            for u in f.units:
                if u.kind == "shot":
                    out.append((u.uid, u.item_id, fi))
                else:
                    for m in u.members or [u.item_id]:
                        out.append((f"img:{m}", m, fi))
        return out


def _ms(dt: datetime | None) -> int | None:
    return int(dt.timestamp() * 1000) if dt else None


def build_items(raws: list[RawMedia], zone: ZoneInfo) -> tuple[list[MediaItem], dict[int, RawMedia]]:
    items, by_id = [], {}
    for i, r in enumerate(raws):
        rt = resolve(r, zone)
        items.append(MediaItem(id=i, path=r.path, type=r.type, t_ms=rt.utc_ms, tz_offset_min=rt.tz_offset_min,
                               time_source=rt.source, origin=classify_origin(r.name, r.bucket), geo=r.geo,
                               camera_model=r.camera_model, duration_ms=r.duration_ms))
        by_id[i] = r
    return items, by_id


def load_image(path: str, side: int) -> Image.Image:
    im = Image.open(path)
    if im.format == "JPEG":
        im.draft("RGB", (side, side))
    im = ImageOps.exif_transpose(im).convert("RGB")
    im.thumbnail((side, side))
    return im


def hhmm(ms: int, zone: ZoneInfo) -> str:
    return datetime.fromtimestamp(ms / 1000, zone).strftime("%H.%M")


def organize(raws: list[RawMedia], embedder, opts: Options) -> Proposal:
    timings: dict[str, float] = {}
    tick = time.perf_counter()
    recipe = RECIPES[opts.recipe]
    params = opts.cluster or default_params(opts.recipe, embedder)
    prog = opts.progress or (lambda stage, done, total: None)

    # S0: metadata + filters
    items, raw_by_id = build_items(raws, opts.zone)
    lo, hi = _ms(opts.start), _ms(opts.end)
    items = [i for i in items
             if (lo is None or i.t_ms >= lo) and (hi is None or i.t_ms < hi)
             and i.origin in opts.include
             and (opts.include_photo or i.type != "image") and (opts.include_video or i.type != "video")]
    by_id = {i.id: i for i in items}
    timings["metadata"] = time.perf_counter() - tick

    # S1: perceptual hash + bursts
    tick = time.perf_counter()
    for n, it in enumerate(i for i in items if i.type == "image"):
        try:
            it.dhash = dhash_image(load_image(it.path, 256))
        except Exception:
            it.dhash = None
        prog("hash", n + 1, len(items))
    bursts = group_bursts(items)
    for iid, gid in bursts.items():
        by_id[iid].burst_group = gid
    timings["hash_burst"] = time.perf_counter() - tick

    # S2: sessions
    sessions = split_sessions(items, opts.session)
    session_of = {iid: si for si, s in enumerate(sessions) for iid in s.item_ids}

    # S3: units (burst representatives + video shots)
    tick = time.perf_counter()
    units: list[Unit] = []
    members: dict[int, list[int]] = {}
    for iid, gid in bursts.items():
        members.setdefault(gid, []).append(iid)
    videos = [i for i in items if i.type == "video"]
    for it in sorted(items, key=lambda i: (i.t_ms, i.id)):
        if it.type == "image":
            if it.burst_group is not None and it.burst_group != it.id:
                continue
            units.append(Unit(uid=f"img:{it.id}", item_id=it.id, path=it.path, kind="image", t_ms=it.t_ms,
                              geo=it.geo, members=sorted(members.get(it.id, [it.id]))))
        else:
            try:
                shots, dur = detect_shots(it.path)
            except Exception:
                shots, dur = [(0.0, (it.duration_ms or 0) / 1000)], (it.duration_ms or 0) / 1000
            for k, (s, e) in enumerate(shots or [(0.0, dur)]):
                units.append(Unit(uid=f"shot:{it.id}:{k}", item_id=it.id, path=it.path, kind="shot",
                                  t_ms=it.t_ms + int(s * 1000), geo=it.geo, start_s=s, end_s=e,
                                  keyframes_s=keyframe_times(s, e)))
            prog("shots", videos.index(it) + 1, len(videos))
    units.sort(key=lambda u: (u.t_ms, u.uid))
    timings["shots"] = time.perf_counter() - tick

    # S4: embeddings (+ quality signals while the image is loaded)
    tick = time.perf_counter()
    cache = EmbeddingCache(opts.cache_dir, embedder.sig)
    quality_raw: dict[str, tuple[float, float]] = {}
    jobs: list[tuple[str, str, float]] = []  # (cache key, path, t_s or -1 for photos)
    unit_keys: dict[str, list[str]] = {}
    for u in units:
        mtime = raw_by_id[u.item_id].mtime_s
        if u.kind == "image":
            ks = [EmbeddingCache.key(u.path, mtime)]
            jobs.append((ks[0], u.path, -1.0))
        else:
            ks = [EmbeddingCache.key(u.path, mtime, t) for t in u.keyframes_s]
            jobs += [(k, u.path, t) for k, t in zip(ks, u.keyframes_s)]
        unit_keys[u.uid] = ks
    first_key_quality: dict[str, tuple[float, float]] = {}
    pending = [j for j in jobs if cache.get(j[0]) is None]
    B = 16
    for b in range(0, len(pending), B):
        chunk = pending[b:b + B]
        imgs, keys = [], []
        for k, path, t in chunk:
            try:
                im = load_image(path, opts.image_side) if t < 0 else grab_frame(path, t)
            except Exception:  # unreadable/corrupt file: skip it, never abort the whole run
                im = None
            if im is None:
                continue
            if t >= 0:
                im.thumbnail((opts.image_side, opts.image_side))
            imgs.append(im)
            keys.append(k)
            first_key_quality[k] = (sharpness(im), exposure(im))
        if imgs:
            for k, v in zip(keys, embedder.embed_images(imgs)):
                cache.put(k, v)
        prog("embed", min(b + B, len(pending)), len(pending))
    cache.save()
    emb_rows, keep = [], []
    for u in units:
        vecs = [cache.get(k) for k in unit_keys[u.uid] if cache.get(k) is not None]
        if not vecs:
            continue
        v = np.mean(vecs, axis=0)
        emb_rows.append(v / max(np.linalg.norm(v), 1e-12))
        keep.append(u)
        q = first_key_quality.get(unit_keys[u.uid][0])
        if q is None:  # cached embedding: recompute quality cheaply
            try:
                im = load_image(u.path, 512) if u.kind == "image" else grab_frame(u.path, u.keyframes_s[0])
                q = (sharpness(im), exposure(im))
            except Exception:
                q = (0.0, 0.5)
        quality_raw[u.uid] = q
    units = keep
    E = np.asarray(emb_rows) if emb_rows else np.zeros((0, getattr(embedder, "dim", 1)))
    timings["embed"] = time.perf_counter() - tick

    # S5: clustering
    tick = time.perf_counter()
    groups: list[tuple[int | None, list[int], bool]] = []  # (session index, unit indices, is_misc)
    scopes = ([(si, [k for k, u in enumerate(units) if session_of[u.item_id] == si]) for si in range(len(sessions))]
              if recipe["per_session"] else [(None, list(range(len(units))))])
    for si, idx in scopes:
        if not idx:
            continue
        sub_E = E[idx]
        t = np.array([units[k].t_ms for k in idx])
        g = [units[k].geo for k in idx]
        if len(idx) <= params.min_size:
            labels = [0] * len(idx)
        else:
            labels = cluster_units(sub_E, t, g, params, contiguous=recipe["contiguous"])
        for c in sorted(set(labels), key=lambda c: (c < 0, c)):
            groups.append((si, [idx[i] for i, l in enumerate(labels) if l == c], c < 0))
    timings["cluster"] = time.perf_counter() - tick

    # S6: labels, names, best shots
    tick = time.perf_counter()
    protos = None
    if getattr(embedder, "supports_text", False) and recipe["bank"]:
        protos = build_prototypes(LABEL_BANKS[recipe["bank"]], embedder, prompt_name=opts.label_prompt)
    labelled = []
    for si, idx, misc in groups:
        cen = E[idx].mean(axis=0)
        key, score = None, 0.0
        if protos and not misc:
            key, score, _ = assign_label(cen, protos, opts.label_min_score, opts.label_min_margin)
        labelled.append((si, idx, misc, key, score))
    if recipe["group_by_label"]:
        merged: dict[str, list] = {}
        rest = []
        for si, idx, misc, key, score in labelled:
            if key:
                m = merged.setdefault(key, [None, [], False, key, []])
                m[1] += idx
                m[4].append(score)
            else:
                rest.append((si, idx, misc, key, score))
        labelled = [(None, sorted(v[1], key=lambda k: units[k].t_ms), False, k, float(np.mean(v[4])))
                    for k, v in merged.items()] + rest
    folders: list[Folder] = []
    n = 0
    for si, idx, misc, key, score in labelled:
        us = [units[k] for k in idx]
        cen = E[idx].mean(axis=0)
        cen = cen / max(np.linalg.norm(cen), 1e-12)
        centrality = [float(E[k] @ cen) for k in idx]
        q = quality_scores([quality_raw[u.uid][0] for u in us], [quality_raw[u.uid][1] for u in us], centrality)
        best = [us[i].uid for i in pick_best(E[idx], q, k=opts.best_k)]
        start, end = min(u.t_ms for u in us), max(u.t_ms for u in us)
        if misc:
            title = f"Lainnya · Sesi {si + 1}" if si is not None else "Lainnya"
        else:
            n += 1
            name = key or ("Momen" if recipe["per_session"] else "Grup")
            title = f"{n:02d} {name} · {hhmm(start, opts.zone)}" if recipe["per_session"] else f"{name}"
        folders.append(Folder(title, si, key, score, us, best, start, end, misc))
    if recipe["per_session"]:
        folders.sort(key=lambda f: (f.session_index, f.is_misc, f.start_ms))
    timings["label_best"] = time.perf_counter() - tick
    return Proposal(opts.recipe, opts.zone, embedder.sig, by_id, sessions, units, folders, timings)

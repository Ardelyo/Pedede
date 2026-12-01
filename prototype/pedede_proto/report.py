"""Outputs: console tree, manifest JSON, shot-log CSV, HTML contact sheet, optional symlink/copy tree.
Originals are never moved or modified."""
from __future__ import annotations

import csv
import html
import json
import os
import re
import shutil
from datetime import datetime
from pathlib import Path

from .pipeline import Proposal

HARI = ["Sen", "Sel", "Rab", "Kam", "Jum", "Sab", "Min"]
BULAN = ["Jan", "Feb", "Mar", "Apr", "Mei", "Jun", "Jul", "Agu", "Sep", "Okt", "Nov", "Des"]


def _local(prop: Proposal, ms: int) -> datetime:
    return datetime.fromtimestamp(ms / 1000, prop.zone)


def _day(dt: datetime) -> str:
    return f"{HARI[dt.weekday()]} {dt.day} {BULAN[dt.month - 1]} {dt.year}"


def _hm(dt: datetime) -> str:
    return dt.strftime("%H.%M")


def _entries(prop: Proposal, folder):
    """Yield (item, unit, is_best) for every photo (burst members expanded) and shot in a folder."""
    best = set(folder.best)
    for u in folder.units:
        ids = [u.item_id] if u.kind == "shot" else (u.members or [u.item_id])
        for iid in ids:
            yield prop.items[iid], u, (u.uid in best and iid == u.item_id)


def render_tree(prop: Proposal) -> str:
    lines = []
    if prop.recipe == "timeline":
        last_day = None
        for si, s in enumerate(prop.sessions):
            d0, d1 = _local(prop, s.start_ms), _local(prop, s.end_ms)
            if _day(d0) != last_day:
                last_day = _day(d0)
                lines.append(f"📅 {last_day}")
            n = len(s.item_ids)
            lines.append(f"  ▸ Sesi {si + 1} · {_hm(d0)}–{_hm(d1)} · {n} item")
            for f in (f for f in prop.folders if f.session_index == si):
                lines.append(_folder_line(prop, f, "      "))
    else:
        for f in prop.folders:
            lines.append(_folder_line(prop, f, "  "))
    return "\n".join(lines)


def _folder_line(prop: Proposal, f, indent: str) -> str:
    n = sum(1 for _ in _entries(prop, f))
    shots = sum(1 for u in f.units if u.kind == "shot")
    tag = f" [{f.label} {f.label_score:.2f}]" if f.label else ""
    extra = f", {shots} shot video" if shots else ""
    by_uid = {u.uid: u for u in f.units}

    def name(uid):
        u = by_uid[uid]
        base = Path(prop.items[u.item_id].path).name
        return f"{base}@{u.start_s:.1f}s" if u.kind == "shot" else base

    best = ", ".join(name(b) for b in f.best[:3])
    return f"{indent}📁 {f.title}{tag} — {n} item{extra} · ★ {best}"


def _safe(name: str) -> str:
    return re.sub(r'[\\/:*?"<>|]+', "-", name).strip() or "folder"


def write_outputs(prop: Proposal, out_dir, materialize: str | None = None) -> None:
    out = Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)
    folders_json, rows = [], []
    for fi, f in enumerate(prop.folders):
        entries = []
        for it, u, is_best in _entries(prop, f):
            start = _local(prop, u.t_ms if u.kind == "shot" else it.t_ms)
            e = {"file": it.path, "kind": u.kind, "time_local": start.isoformat(), "time_source": it.time_source.value,
                 "best": is_best}
            if u.kind == "shot":
                e.update(shot_start_s=round(u.start_s, 2), shot_end_s=round(u.end_s, 2))
            entries.append(e)
            rows.append({"file": it.path, "folder": f.title, "kind": u.kind, "start_local": start.isoformat(),
                         "shot_start_s": round(u.start_s, 2) if u.kind == "shot" else "",
                         "shot_end_s": round(u.end_s, 2) if u.kind == "shot" else "",
                         "label": f.label or "", "score": round(f.label_score, 3), "best": int(is_best),
                         "time_source": it.time_source.value})
        folders_json.append({"index": fi, "title": f.title, "session": f.session_index, "label": f.label,
                             "label_score": round(f.label_score, 4), "misc": f.is_misc, "entries": entries})
    manifest = {"schema": 1, "generator": "pedede-proto", "recipe": prop.recipe, "embedder": prop.embedder_sig,
                "zone": str(prop.zone), "timings_s": {k: round(v, 2) for k, v in prop.timings.items()},
                "sessions": [{"index": i, "start": _local(prop, s.start_ms).isoformat(),
                              "end": _local(prop, s.end_ms).isoformat(), "items": len(s.item_ids)}
                             for i, s in enumerate(prop.sessions)],
                "folders": folders_json}
    (out / "pedede-manifest.json").write_text(json.dumps(manifest, indent=2, ensure_ascii=False))
    with open(out / "shotlog.csv", "w", newline="") as fh:
        w = csv.DictWriter(fh, fieldnames=list(rows[0]) if rows else ["file"])
        w.writeheader()
        w.writerows(rows)
    (out / "proposal.html").write_text(_html(prop, out))
    if materialize:
        root = out / "folders"
        for fi, f in enumerate(prop.folders):
            d = root / _safe(f"{fi + 1:02d} {f.title}" if prop.recipe != "timeline" else
                             (f"Sesi {f.session_index + 1}/" if f.session_index is not None else "") + f.title)
            d.mkdir(parents=True, exist_ok=True)
            for it, u, _ in _entries(prop, f):
                dst = d / Path(it.path).name
                if dst.exists() or dst.is_symlink():
                    continue
                if materialize == "symlink":
                    os.symlink(os.path.abspath(it.path), dst)
                else:
                    shutil.copy2(it.path, dst)


def _html(prop: Proposal, out: Path) -> str:
    css = ("body{font-family:system-ui,sans-serif;margin:16px;background:#fafafa;color:#222}"
           "h2{margin:24px 0 4px}h3{margin:16px 0 6px;font-size:15px}.g{display:flex;flex-wrap:wrap;gap:6px}"
           "figure{margin:0;width:150px}img{width:150px;height:110px;object-fit:cover;border-radius:6px;"
           "border:3px solid transparent}img.best{border-color:#e0a800}figcaption{font-size:11px;color:#555;"
           "overflow:hidden;white-space:nowrap;text-overflow:ellipsis}.tag{background:#e8eefc;border-radius:4px;"
           "padding:1px 6px;font-size:12px;margin-left:6px}")
    parts = [f"<!doctype html><meta charset=utf-8><title>Usulan Pedede</title><style>{css}</style>",
             f"<h1>Usulan Pedede · {html.escape(prop.recipe)}</h1><p>{html.escape(prop.embedder_sig)}</p>"]
    for f in prop.folders:
        tag = f"<span class=tag>{html.escape(f.label)} {f.label_score:.2f}</span>" if f.label else ""
        sess = f"Sesi {f.session_index + 1} · " if f.session_index is not None else ""
        parts.append(f"<h3>{html.escape(sess + f.title)}{tag}</h3><div class=g>")
        for it, u, is_best in _entries(prop, f):
            src = os.path.relpath(it.path, out)
            cap = Path(it.path).name + (f" @{u.start_s:.1f}s" if u.kind == "shot" else "")
            if u.kind == "shot":
                parts.append(f"<figure><video src='{html.escape(src)}#t={u.start_s:.1f}' preload=metadata "
                             f"style='width:150px;height:110px;object-fit:cover'></video>"
                             f"<figcaption>🎬 {html.escape(cap)}</figcaption></figure>")
            else:
                cls = " class=best" if is_best else ""
                parts.append(f"<figure><img loading=lazy{cls} src='{html.escape(src)}' alt=''>"
                             f"<figcaption>{html.escape(cap)}</figcaption></figure>")
        parts.append("</div>")
    return "\n".join(parts)

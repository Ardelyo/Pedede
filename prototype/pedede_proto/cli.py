"""Command line: organize | evaluate | tune | bench."""
from __future__ import annotations

import argparse
import itertools
import json
import resource
import sys
import time
from dataclasses import replace
from datetime import datetime
from pathlib import Path
from zoneinfo import ZoneInfo

from .model import Origin
from .pipeline import Options, RECIPES, default_params, organize
from .scan import scan_folder
from .sessions import SessionConfig


def _embedder(a):
    if a.embedder == "colorhist":
        from .embed import ColorHistEmbedder
        return ColorHistEmbedder()
    from .embed import GemmaEmbedder
    return GemmaEmbedder(dim=a.dim, vision_tokens=a.vision_tokens, threads=a.threads)


def _dt(s: str | None, zone: ZoneInfo):
    if not s:
        return None
    d = datetime.fromisoformat(s)
    return d if d.tzinfo else d.replace(tzinfo=zone)


def _progress(stage, done, total):
    if total and (done == total or done % 16 == 0):
        print(f"\r  {stage}: {done}/{total}", end="\n" if done == total else "", file=sys.stderr, flush=True)


def _options(a, emb) -> Options:
    zone = ZoneInfo(a.tz)
    include = {Origin.CAMERA, Origin.OTHER, Origin.DOWNLOAD}
    if a.include_whatsapp:
        include.add(Origin.WHATSAPP)
    if a.include_screenshots:
        include.add(Origin.SCREENSHOT)
    cp = default_params(a.recipe, emb, a.tau, a.min_size)
    return Options(recipe=a.recipe, zone=zone, start=_dt(a.start, zone), end=_dt(a.end, zone), include=include,
                   session=SessionConfig(gap_minutes=a.gap), cluster=cp, cache_dir=a.cache,
                   label_min_score=a.label_min_score, label_min_margin=a.label_min_margin, progress=_progress)


def _common(p):
    p.add_argument("root")
    p.add_argument("--recipe", choices=list(RECIPES), default="timeline")
    p.add_argument("--start", help="ISO date/time, local zone if no offset (inclusive)")
    p.add_argument("--end", help="ISO date/time (exclusive)")
    p.add_argument("--tz", default="Asia/Jakarta")
    p.add_argument("--include-whatsapp", action="store_true")
    p.add_argument("--include-screenshots", action="store_true")
    p.add_argument("--embedder", choices=["gemma", "colorhist"], default="gemma")
    p.add_argument("--dim", type=int, default=256)
    p.add_argument("--vision-tokens", type=int, default=70)
    p.add_argument("--threads", type=int)
    p.add_argument("--gap", type=float, default=45, help="session gap in minutes")
    p.add_argument("--tau", type=float, help="cluster distance threshold")
    p.add_argument("--min-size", type=int)
    p.add_argument("--label-min-score", type=float, default=0.0)
    p.add_argument("--label-min-margin", type=float, default=0.01)
    p.add_argument("--cache", default=".pedede_cache")


def cmd_organize(a):
    from .report import render_tree, write_outputs
    t = time.perf_counter()
    emb = _embedder(a)
    prop = organize(scan_folder(a.root), emb, _options(a, emb))
    print(render_tree(prop))
    if a.out:
        write_outputs(prop, a.out, materialize=a.materialize)
        print(f"\n→ {a.out}/proposal.html, pedede-manifest.json, shotlog.csv" + (f", folders/ ({a.materialize})" if a.materialize else ""))
    print(f"\n⏱ {time.perf_counter() - t:.1f}s total · " + ", ".join(f"{k} {v:.1f}s" for k, v in prop.timings.items()))


def cmd_evaluate(a):
    from .evaluate import evaluate_proposal, time_only_baseline
    emb = _embedder(a)
    prop = organize(scan_folder(a.root), emb, _options(a, emb))
    res = {"embedder": prop.embedder_sig, "recipe": a.recipe, "model": evaluate_proposal(prop, a.root),
           "time_only_baseline": time_only_baseline(prop, a.root), "timings_s": {k: round(v, 2) for k, v in prop.timings.items()}}
    print(json.dumps(res, indent=2))


def cmd_tune(a):
    """Grid search over clustering parameters; embeddings come from the cache after the first run."""
    from .evaluate import evaluate_proposal
    emb = _embedder(a)
    base = _options(a, emb)
    raws = scan_folder(a.root)
    rows = []
    for tau, beta, min_size in itertools.product(a.taus, a.betas, a.min_sizes):
        cp = replace(base.cluster, threshold=tau, beta=beta, alpha=1 - beta - base.cluster.gamma, min_size=min_size)
        o = replace(base, cluster=cp, progress=None, best_k=1)
        m = evaluate_proposal(organize(raws, emb, o), a.root)
        rows.append((m["pairwise_f1"], m["ari"], tau, beta, min_size, m["n_pred"], m["n_gt"]))
        print(f"tau={tau:.2f} beta={beta:.2f} min={min_size}  F1={m['pairwise_f1']:.3f} ARI={m['ari']:.3f} "
              f"folders={m['n_pred']}/{m['n_gt']}", flush=True)
    best = max(rows)
    print(f"\nBEST F1={best[0]:.3f} ARI={best[1]:.3f} tau={best[2]} beta={best[3]} min_size={best[4]} folders={best[5]}/{best[6]}")


def cmd_bench(a):
    """Embedding throughput and peak RSS on N images at several vision-token budgets."""
    from .embed import GemmaEmbedder
    from .pipeline import load_image
    paths = [p for p in sorted(Path(a.root).rglob("*")) if p.suffix.lower() in (".jpg", ".jpeg", ".png")][: a.n]
    imgs = [load_image(str(p), 768) for p in paths]
    t = time.perf_counter()
    e = GemmaEmbedder(dim=a.dim, vision_tokens=a.budgets[0], threads=a.threads)
    print(f"load {time.perf_counter() - t:.1f}s, RSS {resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024:.0f} MB")
    for b in a.budgets:
        ip = e.model[0].processor.image_processor
        ip.max_soft_tokens = ip.image_seq_length = b
        e.embed_images(imgs[:2])  # warm-up
        t = time.perf_counter()
        e.embed_images(imgs)
        dt = (time.perf_counter() - t) / len(imgs)
        print(f"vision_tokens={b:4d}: {dt * 1000:.0f} ms/img, {1 / dt:.2f} img/s, peak RSS "
              f"{resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024:.0f} MB")


def main(argv=None):
    ap = argparse.ArgumentParser(prog="pedede-proto", description="Pedede M0 prototype")
    sub = ap.add_subparsers(dest="cmd", required=True)
    p = sub.add_parser("organize", help="propose a folder structure for a folder of photos/videos")
    _common(p)
    p.add_argument("--out")
    p.add_argument("--materialize", choices=["symlink", "copy"])
    p.set_defaults(fn=cmd_organize)
    p = sub.add_parser("evaluate", help="score against ground truth (first-level subfolders = true scenes)")
    _common(p)
    p.set_defaults(fn=cmd_evaluate)
    p = sub.add_parser("tune", help="grid-search clustering parameters against ground truth")
    _common(p)
    p.add_argument("--taus", type=float, nargs="+", default=[0.15, 0.2, 0.25, 0.3, 0.35, 0.4, 0.45, 0.5])
    p.add_argument("--betas", type=float, nargs="+", default=[0.1, 0.2, 0.3])
    p.add_argument("--min-sizes", type=int, nargs="+", default=[1, 2, 3])
    p.set_defaults(fn=cmd_tune)
    p = sub.add_parser("bench", help="embedding speed / memory")
    p.add_argument("root")
    p.add_argument("-n", type=int, default=32)
    p.add_argument("--dim", type=int, default=256)
    p.add_argument("--threads", type=int)
    p.add_argument("--budgets", type=int, nargs="+", default=[70, 140, 280])
    p.set_defaults(fn=cmd_bench)
    a = ap.parse_args(argv)
    a.fn(a)


if __name__ == "__main__":
    main()

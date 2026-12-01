"""Evaluate a proposal against a hand-sorted copy of an event: <root>/<scene folder>/<files>."""
from __future__ import annotations

import os

from .metrics import ari, pairwise_scores
from .pipeline import Proposal


def ground_truth(root: str, paths: list[str]) -> list[str]:
    out = []
    for p in paths:
        rel = os.path.relpath(p, root)
        parts = rel.split(os.sep)
        out.append(parts[0] if len(parts) > 1 else ".")
    return out


def _score(pred: list, gt: list) -> dict:
    p, r, f = pairwise_scores(pred, gt)
    return {"pairwise_precision": round(p, 4), "pairwise_recall": round(r, 4), "pairwise_f1": round(f, 4),
            "ari": round(ari(pred, gt), 4), "n_leaves": len(pred), "n_pred": len(set(pred)), "n_gt": len(set(gt))}


def evaluate_proposal(prop: Proposal, root: str) -> dict:
    leaves = prop.leaves()
    gt = ground_truth(root, [prop.items[iid].path for _, iid, _ in leaves])
    return _score([fi for _, _, fi in leaves], gt)


def time_only_baseline(prop: Proposal, root: str) -> dict:
    """Same leaves, but each session is one folder (what you get without any content understanding)."""
    session_of = {iid: si for si, s in enumerate(prop.sessions) for iid in s.item_ids}
    leaves = prop.leaves()
    gt = ground_truth(root, [prop.items[iid].path for _, iid, _ in leaves])
    return _score([session_of[iid] for _, iid, _ in leaves], gt)

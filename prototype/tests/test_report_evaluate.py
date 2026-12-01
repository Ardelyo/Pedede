import csv
import json
import os

from pedede_proto.embed import ColorHistEmbedder
from pedede_proto.evaluate import ground_truth, evaluate_proposal, time_only_baseline
from pedede_proto.pipeline import organize, Options
from pedede_proto.report import render_tree, write_outputs
from pedede_proto.scan import scan_folder

from test_scan_and_pipeline import write_jpeg, JKT


def _gt_event(tmp_path):
    # ground truth = first-level folder name; the organizer never looks at it
    for k in range(4):
        write_jpeg(tmp_path / "Upacara" / f"u{k}.jpg", (210, 40, 40), f"2026:12:01 07:0{k}:00", seed=k)
        write_jpeg(tmp_path / "Lomba" / f"l{k}.jpg", (40, 40, 210), f"2026:12:01 07:1{k}:00", seed=10 + k)
    return organize(scan_folder(tmp_path), ColorHistEmbedder(), Options(zone=JKT))


def test_ground_truth_is_first_folder_component(tmp_path):
    root = tmp_path
    assert ground_truth(str(root), [str(root / "A" / "x" / "1.jpg"), str(root / "B" / "2.jpg"), str(root / "3.jpg")]) == ["A", "B", "."]


def test_evaluate_perfect_split(tmp_path):
    prop = _gt_event(tmp_path)
    m = evaluate_proposal(prop, str(tmp_path))
    assert m["pairwise_f1"] == 1.0 and m["ari"] == 1.0 and m["n_leaves"] == 8 and m["n_pred"] == 2 and m["n_gt"] == 2


def test_time_only_baseline_merges_one_session(tmp_path):
    prop = _gt_event(tmp_path)
    m = time_only_baseline(prop, str(tmp_path))
    assert m["n_pred"] == 1 and m["pairwise_recall"] == 1.0 and m["pairwise_precision"] < 0.5


def test_render_tree_mentions_sessions_and_folders(tmp_path):
    prop = _gt_event(tmp_path)
    txt = render_tree(prop)
    assert "Sesi 1" in txt and "01 Momen · 07.00" in txt and "02 Momen · 07.10" in txt


def test_write_outputs_manifest_csv_html_and_symlinks(tmp_path):
    prop = _gt_event(tmp_path / "in")
    out = tmp_path / "out"
    write_outputs(prop, out, materialize="symlink")
    man = json.loads((out / "pedede-manifest.json").read_text())
    assert man["schema"] == 1 and len(man["folders"]) == 2
    assert sum(len(f["entries"]) for f in man["folders"]) == 8
    rows = list(csv.DictReader(open(out / "shotlog.csv")))
    assert len(rows) == 8 and {"file", "folder", "start_local", "label", "score", "best"} <= set(rows[0])
    assert (out / "proposal.html").read_text().count("<img") == 8
    links = [p for p in (out / "folders").rglob("*") if p.is_symlink()]
    assert len(links) == 8 and all(os.path.exists(p) for p in links)


def test_default_params_follow_embedder_calibration():
    from pedede_proto.pipeline import default_params

    class FakeGemma:
        default_tau, default_min_size = 0.18, 3

    p = default_params("timeline", FakeGemma())
    assert (p.threshold, p.min_size, p.beta, p.gamma) == (0.18, 3, 0.20, 0.10)
    assert abs(p.alpha + p.beta + p.gamma - 1) < 1e-9
    assert default_params("timeline", ColorHistEmbedder()).threshold == 0.35
    assert default_params("timeline", ColorHistEmbedder(), tau=0.5, min_size=1).threshold == 0.5


def test_best_shots_show_video_timestamp(tmp_path):
    from test_scan_and_pipeline import make_video
    make_video(tmp_path / "Camera" / "VID_20261201_090000.mp4", colors=("red", "blue"), seconds=3)
    prop = organize(scan_folder(tmp_path), ColorHistEmbedder(), Options(zone=JKT))
    txt = render_tree(prop)
    assert "VID_20261201_090000.mp4@0.0s" in txt and "VID_20261201_090000.mp4@3.0s" in txt

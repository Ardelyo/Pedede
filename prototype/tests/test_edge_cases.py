import json
from datetime import datetime

import numpy as np

from pedede_proto.cli import main as cli_main
from pedede_proto.embed import ColorHistEmbedder
from pedede_proto.pipeline import Options, organize
from pedede_proto.report import render_tree, write_outputs
from pedede_proto.scan import scan_folder

from test_scan_and_pipeline import JKT, write_jpeg, make_video


class LabelingEmbedder(ColorHistEmbedder):
    """Colour histogram for images + a text side that knows 'makanan' (red) vs 'pemandangan' (blue)."""
    sig = "fake-labeling"
    supports_text = True

    def embed_texts(self, texts, prompt_name=None):
        red = self.embed_images([__import__("PIL.Image", fromlist=["Image"]).new("RGB", (8, 8), (210, 40, 40))])[0]
        blue = self.embed_images([__import__("PIL.Image", fromlist=["Image"]).new("RGB", (8, 8), (40, 40, 210))])[0]
        out = []
        for t in texts:
            out.append(red if "makanan" in t or "food" in t else blue if "pemandangan" in t or "landscape" in t
                       else np.full_like(red, 1 / np.sqrt(len(red))))
        return np.asarray(out)


def test_empty_folder_gives_empty_proposal_and_outputs(tmp_path):
    prop = organize(scan_folder(tmp_path), ColorHistEmbedder(), Options(zone=JKT))
    assert prop.folders == [] and prop.sessions == []
    write_outputs(prop, tmp_path / "out", materialize="symlink")
    assert json.loads((tmp_path / "out" / "pedede-manifest.json").read_text())["folders"] == []
    assert render_tree(prop) == ""


def test_range_without_items(tmp_path):
    write_jpeg(tmp_path / "Camera" / "a.jpg", (200, 30, 30), "2026:12:01 09:00:00")
    o = Options(zone=JKT, start=datetime(2025, 1, 1, tzinfo=JKT), end=datetime(2025, 1, 2, tzinfo=JKT))
    assert organize(scan_folder(tmp_path), ColorHistEmbedder(), o).folders == []


def test_corrupt_image_is_skipped_not_fatal(tmp_path):
    write_jpeg(tmp_path / "Camera" / "ok.jpg", (200, 30, 30), "2026:12:01 09:00:00")
    (tmp_path / "Camera" / "IMG_20261201_090100.jpg").write_bytes(b"not a jpeg at all")
    prop = organize(scan_folder(tmp_path), ColorHistEmbedder(), Options(zone=JKT))
    names = [prop.items[u.item_id].path.split("/")[-1] for f in prop.folders for u in f.units]
    assert names == ["ok.jpg"]


def test_video_without_metadata_falls_back_to_filename(tmp_path):
    make_video(tmp_path / "Camera" / "VID_20261201_090000.mp4", creation="1970-01-01T00:00:00Z")
    prop = organize(scan_folder(tmp_path), ColorHistEmbedder(), Options(zone=JKT))
    [item] = prop.items.values()
    assert item.time_source.value == "FILENAME_LOCAL"
    assert datetime.fromtimestamp(item.t_ms / 1000, JKT).hour == 9


def _two_colour_day(tmp_path):
    for k in range(4):
        write_jpeg(tmp_path / "Camera" / f"r{k}.jpg", (210, 40, 40), f"2026:12:01 09:0{k}:00", seed=k)
        write_jpeg(tmp_path / "Camera" / f"b{k}.jpg", (40, 40, 210), f"2026:12:01 13:0{k}:00", seed=9 + k)
        write_jpeg(tmp_path / "Camera" / f"r2{k}.jpg", (210, 40, 40), f"2026:12:01 17:0{k}:00", seed=20 + k)


def test_category_recipe_groups_by_label_across_sessions(tmp_path):
    _two_colour_day(tmp_path)
    prop = organize(scan_folder(tmp_path), LabelingEmbedder(), Options(zone=JKT, recipe="category"))
    by_label = {f.label: sorted(prop.items[u.item_id].path.split("/")[-1][:2] for u in f.units) for f in prop.folders}
    assert set(by_label) == {"makanan", "pemandangan"}
    assert len(by_label["makanan"]) == 8 and len(by_label["pemandangan"]) == 4


def test_video_bins_recipe_without_text_side_still_produces_groups(tmp_path):
    _two_colour_day(tmp_path)
    prop = organize(scan_folder(tmp_path), ColorHistEmbedder(), Options(zone=JKT, recipe="video_bins"))
    assert len(prop.folders) >= 2
    assert sum(len(f.units) for f in prop.folders) == 12
    assert all(f.title.startswith("Grup") or f.title.startswith("Lainnya") for f in prop.folders)


def test_cli_organize_writes_outputs(tmp_path, capsys):
    _two_colour_day(tmp_path / "in")
    cli_main(["organize", str(tmp_path / "in"), "--embedder", "colorhist", "--start", "2026-12-01",
              "--end", "2026-12-02", "--out", str(tmp_path / "out"), "--cache", str(tmp_path / "cache")])
    out = capsys.readouterr().out
    assert "Sesi 1" in out and "Sesi 3" in out
    assert (tmp_path / "out" / "proposal.html").exists()

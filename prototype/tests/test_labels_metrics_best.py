import numpy as np
import pytest
from PIL import Image, ImageDraw, ImageFilter

from pedede_proto.labels import build_prototypes, assign_label, LABEL_BANKS
from pedede_proto.metrics import pairwise_scores, ari
from pedede_proto.best import sharpness, pick_best


class TinyTextEmbedder:
    """Maps known words to fixed axes so label logic can be tested without a model."""
    axes = {"drone": 0, "interview": 1, "food": 2}

    def embed_texts(self, texts, prompt_name=None):
        out = np.zeros((len(texts), 3))
        for i, t in enumerate(texts):
            for w, ax in self.axes.items():
                if w in t:
                    out[i, ax] = 1
        return out


def test_prototypes_are_normalised_mean_of_templates():
    p = build_prototypes({"drone": ["a drone shot", "drone view"], "food": ["food"]}, TinyTextEmbedder())
    assert set(p) == {"drone", "food"}
    assert np.linalg.norm(p["drone"]) == pytest.approx(1)
    assert p["drone"] == pytest.approx([1, 0, 0])


def test_assign_label_accepts_confident_winner():
    protos = {"drone": np.array([1., 0, 0]), "food": np.array([0, 0, 1.])}
    key, score, second = assign_label(np.array([0.9, 0.1, 0.2]), protos, min_score=0.3, min_margin=0.05)
    assert key == "drone" and score > second


def test_assign_label_rejects_ambiguous():
    protos = {"drone": np.array([1., 0, 0]), "food": np.array([0, 0, 1.])}
    key, _, _ = assign_label(np.array([0.7, 0, 0.69]), protos, min_score=0.3, min_margin=0.05)
    assert key is None


def test_label_banks_have_indonesian_and_english_templates():
    for recipe, bank in LABEL_BANKS.items():
        for key, templates in bank.items():
            assert len(templates) >= 3, (recipe, key)


def test_pairwise_perfect_and_all_merged():
    assert pairwise_scores([0, 0, 1, 1], [5, 5, 7, 7]) == pytest.approx((1, 1, 1))
    p, r, f = pairwise_scores([0, 0, 0, 0], [5, 5, 7, 7])
    assert (p, r) == pytest.approx((2 / 6, 1))
    assert ari([0, 0, 1, 1], [1, 1, 0, 0]) == pytest.approx(1)


def _checker(blur=0):
    im = Image.new("L", (128, 128), 255)
    d = ImageDraw.Draw(im)
    for x in range(0, 128, 16):
        for y in range(0, 128, 16):
            if (x + y) // 16 % 2:
                d.rectangle([x, y, x + 15, y + 15], fill=0)
    return im.filter(ImageFilter.GaussianBlur(blur)) if blur else im


def test_sharp_image_scores_higher_than_blurred():
    assert sharpness(_checker()) > sharpness(_checker(blur=4)) * 3


def test_pick_best_prefers_quality_but_keeps_diversity():
    emb = np.array([[1, 0], [1, 0], [0, 1.]])   # two duplicates + one different
    quality = np.array([0.9, 0.85, 0.5])
    assert pick_best(emb, quality, k=2, lam=0.7) == [0, 2]

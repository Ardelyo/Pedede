"""Embedders: EmbeddingGemma 2 (the real model) and a colour-histogram baseline (no ML)."""
from __future__ import annotations

import hashlib
import os
from pathlib import Path

import numpy as np
from PIL import Image


class ColorHistEmbedder:
    """HSV histogram baseline. Shows how far you get with no AI; also used in tests."""
    sig = "colorhist-hsv-8x4x4"
    dim = 128
    default_tau, default_min_size = 0.35, 2  # tuned on the landmark benchmark
    supports_text = False

    def embed_images(self, images: list[Image.Image]) -> np.ndarray:
        out = []
        for im in images:
            hsv = np.asarray(im.convert("RGB").resize((64, 64)).convert("HSV"), float)
            h, _ = np.histogramdd(hsv.reshape(-1, 3), bins=(8, 4, 4), range=((0, 256), (0, 256), (0, 256)))
            v = np.sqrt(h.flatten() / h.sum())  # Hellinger-style
            out.append(v / np.linalg.norm(v))
        return np.asarray(out)

    def embed_texts(self, texts, prompt_name=None):
        raise NotImplementedError("colour histograms have no text side")


class GemmaEmbedder:
    """google/embeddinggemma-2 through sentence-transformers.

    modalities="vision" loads text+vision only (~440M params); vision_tokens is the per-image
    soft-token budget (70/140/280/...); dim uses Matryoshka truncation (768/512/256/128)."""
    supports_text = True
    default_tau, default_min_size = 0.18, 3  # tuned on the landmark benchmark (70 tokens, 256 dims)

    def __init__(self, model_id: str = "google/embeddinggemma-2", dim: int = 256, vision_tokens: int = 70,
                 modalities: str = "vision", device: str = "cpu", threads: int | None = None, batch_size: int = 8):
        import torch
        from sentence_transformers import SentenceTransformer
        if threads:
            torch.set_num_threads(threads)
        cfg = {"audio_config": None} if modalities == "vision" else {}
        self.model = SentenceTransformer(model_id, device=device, config_kwargs=cfg,
                                         model_kwargs={"torch_dtype": torch.float32})
        ip = self.model[0].processor.image_processor
        ip.max_soft_tokens = vision_tokens
        ip.image_seq_length = vision_tokens
        self.dim, self.vision_tokens, self.batch_size = dim, vision_tokens, batch_size
        self.sig = f"embeddinggemma2-{modalities}-v{vision_tokens}-d{dim}"

    def embed_images(self, images: list[Image.Image]) -> np.ndarray:
        rgb = [im.convert("RGB") for im in images]
        return self.model.encode(rgb, batch_size=self.batch_size, truncate_dim=self.dim, normalize_embeddings=True)

    def embed_texts(self, texts: list[str], prompt_name: str | None = "SearchQuery") -> np.ndarray:
        return self.model.encode(texts, prompt_name=prompt_name, batch_size=32, truncate_dim=self.dim,
                                 normalize_embeddings=True)


class EmbeddingCache:
    """Persistent key -> vector store (one .npz per embedder signature)."""

    def __init__(self, cache_dir: str | os.PathLike | None, sig: str):
        self.path = Path(cache_dir) / f"emb-{sig}.npz" if cache_dir else None
        self.data: dict[str, np.ndarray] = {}
        if self.path and self.path.exists():
            with np.load(self.path) as z:
                self.data = {k: z[k] for k in z.files}
        self.dirty = False

    @staticmethod
    def key(path: str, mtime: float, t_s: float = 0.0) -> str:
        return hashlib.sha1(f"{path}|{mtime:.3f}|{t_s:.2f}".encode()).hexdigest()

    def get(self, k):
        return self.data.get(k)

    def put(self, k, v):
        self.data[k] = np.asarray(v, np.float32)
        self.dirty = True

    def save(self):
        if self.path and self.dirty:
            self.path.parent.mkdir(parents=True, exist_ok=True)
            np.savez(self.path, **self.data)
            self.dirty = False

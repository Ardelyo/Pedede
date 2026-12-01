"""Zero-shot labelling against text prototypes in the shared embedding space (docs/04 §3.6)."""
from __future__ import annotations

import numpy as np

# Each label: Indonesian + English templates. Embedded with the query-side prompt and averaged.
LABEL_BANKS: dict[str, dict[str, list[str]]] = {
    "video_bins": {
        "interview": ["foto orang sedang diwawancarai menghadap kamera", "a person being interviewed, talking to the camera",
                      "talking head interview shot", "wawancara narasumber duduk berbicara"],
        "b-roll jalan": ["suasana jalan kota dengan kendaraan dan orang lewat", "street b-roll with traffic and pedestrians",
                         "city street scene", "jalanan ramai"],
        "b-roll alam": ["pemandangan alam, pohon, gunung atau sawah", "nature landscape with trees, mountains or fields",
                        "scenic outdoor landscape", "pemandangan pantai dan laut"],
        "drone": ["foto udara dari drone, tampak atas", "an aerial drone shot from high above",
                  "bird's eye view of the ground", "pemandangan dari ketinggian"],
        "crowd": ["kerumunan banyak orang di sebuah acara", "a large crowd of people at an event",
                  "audience gathered together", "massa penonton"],
        "detail": ["foto close-up detail sebuah benda", "a close-up detail shot of an object",
                   "macro shot of hands or small objects", "detail tangan dan benda kecil"],
        "panggung": ["panggung dengan pembicara atau penampil", "a stage with a speaker or performer",
                     "performance on stage with lights", "acara di atas panggung"],
        "makanan": ["foto makanan dan minuman di meja", "food and drinks on a table",
                    "a plate of food", "hidangan makanan"],
        "dokumen": ["foto dokumen, kertas, atau layar berisi tulisan", "a photo of a document, paper or a screen with text",
                    "printed text or a sign", "tulisan pada spanduk atau kertas"],
    },
    "category": {
        "orang": ["foto orang atau kelompok orang", "a photo of people", "portrait of a person", "group photo of friends"],
        "makanan": ["foto makanan dan minuman", "food and drinks", "a plate of food", "hidangan di meja"],
        "pemandangan": ["pemandangan alam atau kota", "a landscape or cityscape", "scenic view outdoors", "pemandangan indah"],
        "dokumen": ["foto dokumen atau tulisan", "a document or text", "a screenshot or a sign with text", "kertas berisi tulisan"],
        "hewan": ["foto hewan", "an animal", "a pet cat or dog", "binatang"],
        "kendaraan": ["foto kendaraan, mobil, motor", "a vehicle such as a car or motorbike", "transportation", "kendaraan di jalan"],
    },
}


def _norm(v: np.ndarray) -> np.ndarray:
    n = np.linalg.norm(v, axis=-1, keepdims=True)
    return v / np.clip(n, 1e-12, None)


def build_prototypes(bank: dict[str, list[str]], embedder, prompt_name: str | None = "SearchQuery") -> dict[str, np.ndarray]:
    keys = list(bank)
    flat = [t for k in keys for t in bank[k]]
    E = _norm(np.asarray(embedder.embed_texts(flat, prompt_name=prompt_name), float))
    out, i = {}, 0
    for k in keys:
        n = len(bank[k])
        out[k] = _norm(E[i:i + n].mean(axis=0))
        i += n
    return out


def assign_label(centroid: np.ndarray, protos: dict[str, np.ndarray], min_score: float, min_margin: float):
    """Returns (label or None, best score, runner-up score)."""
    c = _norm(np.asarray(centroid, float))
    scored = sorted(((float(c @ p), k) for k, p in protos.items()), reverse=True)
    if not scored:
        return None, 0.0, 0.0
    best, key = scored[0]
    second = scored[1][0] if len(scored) > 1 else -1.0
    if best >= min_score and best - second >= min_margin:
        return key, best, second
    return None, best, second

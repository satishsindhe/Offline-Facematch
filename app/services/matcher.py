"""
FaceMatcher — cosine similarity between two L2-normalised face embeddings.

face_similarity_score
    Sigmoid-calibrated score [0, 100].

    Raw cosine between buffalo_sc (MobileFaceNet / ArcFace) embeddings:
      - Genuine (same-person) pairs typically land at  0.38 – 0.65
      - Impostor (different-person) pairs typically at 0.05 – 0.32

    A sigmoid centred at the genuine/impostor boundary (MID = 0.35) is
    applied so the score sits in a meaningful human-readable range:

        score = sigmoid(K * (raw_cosine - MID)) * 100
        K = 15,  MID = 0.35

    Key calibration points:
      raw 0.44  ->  ~80 %   (Match boundary)
      raw 0.39  ->  ~65 %   (Possible Match boundary)
      raw 0.65  ->  ~98 %   (strong genuine pair)
      raw 0.20  ->  ~5 %    (clear impostor)

    >=  80 %  ->  Match
    65-79 %   ->  Possible Match
    <   65 %  ->  No Match
"""

from __future__ import annotations

import math
from dataclasses import dataclass
from typing import Literal

import numpy as np

from app.logger import get_logger
from app.services.model_loader import ModelLoader

logger = get_logger(__name__)

_SCALE = 100.0
# Sigmoid calibration parameters for buffalo_sc (MobileFaceNet / ArcFace).
# MID  — raw cosine at which the score equals exactly 50 %.
#        Chosen to sit at the genuine/impostor decision boundary.
# K    — steepness; higher values create a sharper boundary.
_SIG_MID = 0.35
_SIG_K   = 15.0


def _sigmoid_score(raw_cosine: float) -> float:
    """Map a raw cosine value in [0, 1] to a calibrated score in [0, 100]."""
    return 1.0 / (1.0 + math.exp(-_SIG_K * (raw_cosine - _SIG_MID))) * _SCALE

MatchStatus = Literal["Match", "Possible Match", "No Match"]


@dataclass(frozen=True)
class CompareResult:
    face_similarity_score: float   # 0.0 – 100.0
    match_status: MatchStatus
    is_match: bool


def _match_status(score: float) -> tuple[MatchStatus, bool]:
    if score >= 80.0:
        return "Match", True
    if score >= 65.0:
        return "Possible Match", False
    return "No Match", False


class FaceMatcher:
    """Stateless face comparator. Embeddings must be L2-normalised."""

    def __init__(self, model_loader: ModelLoader) -> None:  # noqa: ARG002
        pass

    def compare(
        self,
        embedding1: np.ndarray,
        embedding2: np.ndarray,
    ) -> CompareResult:
        """
        Compute cosine similarity between two L2-normalised embeddings.

        Returns
        -------
        CompareResult
            face_similarity_score — cosine similarity [0, 100]
            match_status          — "Match" / "Possible Match" / "No Match"
            is_match              — True only for "Match" (≥ 80 %)
        """
        if embedding1.shape != embedding2.shape:
            raise ValueError(
                f"Embedding shape mismatch: {embedding1.shape} vs {embedding2.shape}"
            )

        raw_dot: float = float(
            np.dot(embedding1.astype(np.float64), embedding2.astype(np.float64))
        )
        raw_cosine: float = max(0.0, min(1.0, raw_dot))

        euclidean_dist: float = float(
            np.linalg.norm(embedding1.astype(np.float64) - embedding2.astype(np.float64))
        )

        face_similarity_score = round(_sigmoid_score(raw_cosine), 2)
        match_status, is_match = _match_status(face_similarity_score)

        logger.info(
            "face_comparison",
            extra={
                "event": "cosine_compare",
                "raw_cosine": round(raw_cosine, 6),
                "euclidean_distance": round(euclidean_dist, 6),
                "face_similarity_score": face_similarity_score,
                "match_status": match_status,
                "threshold_match": 80.0,
                "threshold_possible": 65.0,
                "sig_mid": _SIG_MID,
                "sig_k": _SIG_K,
            },
        )

        return CompareResult(
            face_similarity_score=face_similarity_score,
            match_status=match_status,
            is_match=is_match,
        )

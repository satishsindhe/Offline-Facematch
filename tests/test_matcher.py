"""
Pure unit tests for FaceMatcher.

No HTTP, no model loading — only numpy and the matcher logic.
These run in milliseconds and require no mocking of heavy dependencies.
"""

from __future__ import annotations

import numpy as np
import pytest

from app.services.matcher import FaceMatcher
from tests.conftest import make_embedding


# ---------------------------------------------------------------------------
# Helpers
# ---------------------------------------------------------------------------


def _matcher() -> FaceMatcher:
    """Return a FaceMatcher instance with a None model_loader (unused)."""
    return FaceMatcher(model_loader=None)  # type: ignore[arg-type]


# ---------------------------------------------------------------------------
# Identical embeddings
# ---------------------------------------------------------------------------


class TestMatcherIdentical:
    def test_score_is_100_for_identical_embeddings(self) -> None:
        emb = make_embedding(seed=0)
        result = _matcher().compare(emb, emb)
        # sigmoid at raw_cosine=1.0 → ~99.99%; use generous tolerance
        assert result.face_similarity_score >= 99.9

    def test_is_match_true_for_identical_embeddings(self) -> None:
        emb = make_embedding(seed=1)
        result = _matcher().compare(emb, emb)
        assert result.is_match is True

    def test_match_status_is_match_for_identical_embeddings(self) -> None:
        emb = make_embedding(seed=2)
        result = _matcher().compare(emb, emb)
        assert result.match_status == "Match"


# ---------------------------------------------------------------------------
# Orthogonal embeddings
# ---------------------------------------------------------------------------


class TestMatcherOrthogonal:
    def test_score_is_zero_for_orthogonal_embeddings(self) -> None:
        e1 = np.zeros(512, dtype=np.float32)
        e2 = np.zeros(512, dtype=np.float32)
        e1[0] = 1.0
        e2[1] = 1.0
        result = _matcher().compare(e1, e2)
        # sigmoid at raw_cosine=0.0 → ~0.52%; threshold is well above No-Match band
        assert result.face_similarity_score < 5.0

    def test_is_match_false_for_orthogonal_embeddings(self) -> None:
        e1 = np.zeros(512, dtype=np.float32)
        e2 = np.zeros(512, dtype=np.float32)
        e1[0] = 1.0
        e2[1] = 1.0
        result = _matcher().compare(e1, e2)
        assert result.is_match is False

    def test_match_status_no_match_for_orthogonal_embeddings(self) -> None:
        e1 = np.zeros(512, dtype=np.float32)
        e2 = np.zeros(512, dtype=np.float32)
        e1[0] = 1.0
        e2[1] = 1.0
        result = _matcher().compare(e1, e2)
        assert result.match_status == "No Match"


# ---------------------------------------------------------------------------
# Anti-parallel embeddings (cosine = -1, clamped to 0)
# ---------------------------------------------------------------------------


class TestMatcherAntiParallel:
    def test_score_clamped_to_zero_for_opposite_embeddings(self) -> None:
        emb = make_embedding(seed=42)
        result = _matcher().compare(emb, -emb)
        # sigmoid at raw_cosine=0 (clamped from -1) → ~0.52%; well into No-Match band
        assert result.face_similarity_score < 5.0


# ---------------------------------------------------------------------------
# Score scale and type
# ---------------------------------------------------------------------------


class TestMatcherScale:
    def test_score_is_in_0_to_100_range(self) -> None:
        for seed in range(10):
            e1 = make_embedding(seed=seed)
            e2 = make_embedding(seed=seed + 100)
            result = _matcher().compare(e1, e2)
            assert 0.0 <= result.face_similarity_score <= 100.0, (
                f"score out of range: {result.face_similarity_score}"
            )

    def test_score_is_float(self) -> None:
        emb = make_embedding(seed=5)
        result = _matcher().compare(emb, emb)
        assert isinstance(result.face_similarity_score, float)

    def test_is_match_is_bool(self) -> None:
        emb = make_embedding(seed=6)
        result = _matcher().compare(emb, emb)
        assert isinstance(result.is_match, bool)


# ---------------------------------------------------------------------------
# Shape mismatch guard
# ---------------------------------------------------------------------------


class TestMatcherShapeMismatch:
    def test_raises_value_error_on_shape_mismatch(self) -> None:
        e1 = make_embedding(size=512, seed=0)
        e2 = make_embedding(size=256, seed=1)
        with pytest.raises(ValueError, match="shape mismatch"):
            _matcher().compare(e1, e2)


# ---------------------------------------------------------------------------
# New threshold tiers: ≥80% Match, 65–79% Possible Match, <65% No Match
# ---------------------------------------------------------------------------


class TestMatcherThresholdTiers:
    def _make_embedding_with_cosine(self, cosine: float) -> tuple[np.ndarray, np.ndarray]:
        """Return (e1, e2) whose cosine similarity equals `cosine`."""
        e1 = np.zeros(512, dtype=np.float32)
        e1[0] = 1.0
        e2 = np.zeros(512, dtype=np.float32)
        sin_val = float(np.sqrt(max(0.0, 1.0 - cosine ** 2)))
        e2[0] = cosine
        e2[1] = sin_val
        return e1, e2.astype(np.float32)

    def test_above_80_is_match(self) -> None:
        # raw cosine 0.50 → sigmoid score ≈ 90.5% → Match
        e1, e2 = self._make_embedding_with_cosine(0.50)
        result = _matcher().compare(e1, e2)
        assert result.match_status == "Match"
        assert result.is_match is True

    def test_score_in_match_range(self) -> None:
        # raw cosine 0.45 → sigmoid score ≈ 81.8% → Match
        e1, e2 = self._make_embedding_with_cosine(0.45)
        result = _matcher().compare(e1, e2)
        assert result.match_status == "Match"
        assert result.is_match is True

    def test_between_65_and_79_is_possible_match(self) -> None:
        # raw cosine 0.42 → sigmoid score ≈ 74.1% → Possible Match
        e1, e2 = self._make_embedding_with_cosine(0.42)
        result = _matcher().compare(e1, e2)
        assert result.match_status == "Possible Match"
        assert result.is_match is False

    def test_score_at_possible_match_lower_bound(self) -> None:
        # raw cosine 0.393 → sigmoid score ≈ 65.6% → Possible Match
        e1, e2 = self._make_embedding_with_cosine(0.393)
        result = _matcher().compare(e1, e2)
        assert result.match_status == "Possible Match"
        assert result.is_match is False

    def test_below_65_is_no_match(self) -> None:
        # raw cosine 0.30 → sigmoid score ≈ 32.1% → No Match
        e1, e2 = self._make_embedding_with_cosine(0.30)
        result = _matcher().compare(e1, e2)
        assert result.match_status == "No Match"
        assert result.is_match is False

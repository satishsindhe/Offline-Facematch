"""
Unit tests for app/services/face_detector.py  (FaceDetector class)

Strategy
--------
``ModelLoader.face_analysis.get()`` is replaced with a ``MagicMock`` so no
ONNX weights, InsightFace, or GPU are needed.  Every ``Face`` object is
constructed as a SimpleNamespace that exposes only the attributes
FaceDetector reads: ``det_score`` and ``normed_embedding``.

Coverage
--------
FaceDetector.get_embedding:
  - No face found       → returns None
  - Single face         → returns unit-norm float32 array
  - Multiple faces, ALLOW_MULTIPLE_FACES=False  → raises HTTP 422
  - Multiple faces, ALLOW_MULTIPLE_FACES=True   → returns best-confidence face
  - CLAHE fallback selected when first attempt yields low det_score
  - CLAHE fallback NOT selected when enhanced result is worse
  - Zero-norm embedding → returns None
  - Returned embedding is L2-normalised (unit norm)
  - Non-unit input embedding is re-normalised
"""

from __future__ import annotations

import types
from types import SimpleNamespace
from unittest.mock import MagicMock, patch

import numpy as np
import pytest

from app.services.face_detector import FaceDetector
from app.services.model_loader import ModelLoader


# ---------------------------------------------------------------------------
# Helpers
# ---------------------------------------------------------------------------

def _unit_embedding(seed: int = 0, size: int = 512) -> np.ndarray:
    rng = np.random.default_rng(seed)
    v = rng.standard_normal(size).astype(np.float32)
    return v / np.linalg.norm(v)


def _make_face(det_score: float = 0.95, seed: int = 0) -> SimpleNamespace:
    return SimpleNamespace(
        det_score=det_score,
        normed_embedding=_unit_embedding(seed),
    )


def _make_detector(
    faces_first: list,
    faces_second: list | None = None,
    allow_multiple: bool = False,
) -> FaceDetector:
    """
    Build a FaceDetector whose internal face_analysis.get() returns
    `faces_first` on the first call and `faces_second` on the second call
    (CLAHE fallback).  If `faces_second` is None the mock always returns
    `faces_first`.
    """
    mock_loader = MagicMock(spec=ModelLoader)
    if faces_second is None:
        mock_loader.face_analysis.get.return_value = faces_first
    else:
        mock_loader.face_analysis.get.side_effect = [faces_first, faces_second]

    dummy_bgr = np.zeros((100, 100, 3), dtype=np.uint8)

    with patch("app.services.face_detector.settings") as mock_settings:
        mock_settings.ALLOW_MULTIPLE_FACES = allow_multiple
        detector = FaceDetector(mock_loader)
        detector._model_loader = mock_loader
        detector._allow = allow_multiple
        # Store patched settings on the detector so we can re-patch in tests
        detector.__test_allow = allow_multiple

    return detector, mock_loader


def _run(detector: FaceDetector, allow_multiple: bool = False) -> np.ndarray | None:
    dummy = np.zeros((100, 100, 3), dtype=np.uint8)
    with patch("app.services.face_detector.settings") as s:
        s.ALLOW_MULTIPLE_FACES = allow_multiple
        return detector.get_embedding(dummy)


# ---------------------------------------------------------------------------
# No face detected
# ---------------------------------------------------------------------------

class TestNoFaceDetected:
    def test_returns_none_when_no_face_found(self) -> None:
        detector, _ = _make_detector(faces_first=[], faces_second=[])
        result = _run(detector)
        assert result is None

    def test_returns_none_when_both_attempts_fail(self) -> None:
        detector, _ = _make_detector(faces_first=[], faces_second=[])
        result = _run(detector)
        assert result is None


# ---------------------------------------------------------------------------
# Single face
# ---------------------------------------------------------------------------

class TestSingleFace:
    def test_returns_ndarray_for_single_face(self) -> None:
        face = _make_face(det_score=0.95, seed=1)
        detector, _ = _make_detector(faces_first=[face])
        result = _run(detector)
        assert isinstance(result, np.ndarray)

    def test_returned_embedding_is_unit_norm(self) -> None:
        face = _make_face(det_score=0.95, seed=2)
        detector, _ = _make_detector(faces_first=[face])
        result = _run(detector)
        assert result is not None
        assert abs(float(np.linalg.norm(result)) - 1.0) < 1e-5

    def test_returned_embedding_is_float32(self) -> None:
        face = _make_face(det_score=0.95, seed=3)
        detector, _ = _make_detector(faces_first=[face])
        result = _run(detector)
        assert result is not None
        assert result.dtype == np.float32

    def test_returned_embedding_length_is_512(self) -> None:
        face = _make_face(det_score=0.95, seed=4)
        detector, _ = _make_detector(faces_first=[face])
        result = _run(detector)
        assert result is not None
        assert result.shape == (512,)

    def test_non_unit_input_embedding_is_renormalised(self) -> None:
        face = _make_face(det_score=0.95, seed=5)
        # Scale the embedding so it is NOT unit-norm going in
        face.normed_embedding = face.normed_embedding * 3.0
        detector, _ = _make_detector(faces_first=[face])
        result = _run(detector)
        assert result is not None
        assert abs(float(np.linalg.norm(result)) - 1.0) < 1e-5


# ---------------------------------------------------------------------------
# Zero-norm embedding
# ---------------------------------------------------------------------------

class TestZeroNormEmbedding:
    def test_returns_none_for_zero_norm_embedding(self) -> None:
        face = SimpleNamespace(
            det_score=0.95,
            normed_embedding=np.zeros(512, dtype=np.float32),
        )
        detector, _ = _make_detector(faces_first=[face])
        result = _run(detector)
        assert result is None


# ---------------------------------------------------------------------------
# Multiple faces
# ---------------------------------------------------------------------------

class TestMultipleFaces:
    def test_raises_422_when_multiple_faces_not_allowed(self) -> None:
        from fastapi import HTTPException
        faces = [_make_face(0.9, seed=1), _make_face(0.8, seed=2)]
        detector, _ = _make_detector(faces_first=faces, allow_multiple=False)
        with pytest.raises(HTTPException) as exc:
            _run(detector, allow_multiple=False)
        assert exc.value.status_code == 422

    def test_422_detail_mentions_face_count(self) -> None:
        from fastapi import HTTPException
        faces = [_make_face(0.9, seed=1), _make_face(0.8, seed=2)]
        detector, _ = _make_detector(faces_first=faces, allow_multiple=False)
        with pytest.raises(HTTPException) as exc:
            _run(detector, allow_multiple=False)
        assert "2" in exc.value.detail or "Multiple" in exc.value.detail

    def test_returns_best_face_when_multiple_allowed(self) -> None:
        # Face with seed=10 has higher det_score → its embedding should be returned
        face_low  = _make_face(det_score=0.70, seed=10)
        face_high = _make_face(det_score=0.95, seed=20)
        detector, _ = _make_detector(
            faces_first=[face_low, face_high],
            allow_multiple=True,
        )
        result = _run(detector, allow_multiple=True)
        assert result is not None
        expected = face_high.normed_embedding / np.linalg.norm(face_high.normed_embedding)
        np.testing.assert_allclose(result, expected.astype(np.float32), atol=1e-5)


# ---------------------------------------------------------------------------
# CLAHE fallback
# ---------------------------------------------------------------------------

class TestClaheFallback:
    def test_clahe_result_used_when_it_improves_det_score(self) -> None:
        """First attempt: low score face. Second (CLAHE): high score face."""
        face_weak   = _make_face(det_score=0.40, seed=30)   # below DET_SCORE_FALLBACK=0.65
        face_strong = _make_face(det_score=0.92, seed=40)
        detector, mock_loader = _make_detector(
            faces_first=[face_weak],
            faces_second=[face_strong],
        )
        result = _run(detector)
        assert result is not None
        # Result should match the CLAHE-enhanced face's embedding
        expected = face_strong.normed_embedding / np.linalg.norm(face_strong.normed_embedding)
        np.testing.assert_allclose(result, expected.astype(np.float32), atol=1e-5)

    def test_original_result_kept_when_clahe_is_worse(self) -> None:
        """Original strong face; CLAHE returns a weaker one — keep original."""
        face_strong = _make_face(det_score=0.92, seed=50)
        face_weak   = _make_face(det_score=0.30, seed=60)
        detector, _ = _make_detector(
            faces_first=[face_strong],
            faces_second=[face_weak],
        )
        result = _run(detector)
        assert result is not None
        expected = face_strong.normed_embedding / np.linalg.norm(face_strong.normed_embedding)
        np.testing.assert_allclose(result, expected.astype(np.float32), atol=1e-5)

    def test_no_face_then_clahe_finds_face(self) -> None:
        """No face first, CLAHE recovers one — result must not be None."""
        face = _make_face(det_score=0.88, seed=70)
        detector, _ = _make_detector(faces_first=[], faces_second=[face])
        result = _run(detector)
        assert result is not None

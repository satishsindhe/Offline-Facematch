"""
Shared pytest fixtures and helper factories used across the test suite.

Design decisions
----------------
* ``ModelLoader.load`` is patched to a no-op so no ONNX weights are needed.
* ``client`` is function-scoped so each test gets a clean lifespan.
* Image byte factories (JPEG / PNG) use cv2 in-memory encoding — no disk I/O.
* ``make_embedding`` always returns a unit-norm vector so cosine tests are
  predictable.
* Service overrides use ``app.dependency_overrides`` — the FastAPI-idiomatic
  way to replace injected dependencies in tests.  This guarantees that
  FaceDetector and FaceMatcher are overridden at the DI layer, not by
  patching private import paths.
"""

from __future__ import annotations

import io
from typing import Optional
from unittest.mock import MagicMock

import cv2
import numpy as np
import pytest
from fastapi.testclient import TestClient

from app.dependencies import get_face_detector, get_face_matcher
from app.main import app
from app.services.face_detector import FaceDetector
from app.services.matcher import CompareResult, FaceMatcher
from app.services.model_loader import ModelLoader


# ---------------------------------------------------------------------------
# App / HTTP client
# ---------------------------------------------------------------------------


@pytest.fixture()
def client(monkeypatch: pytest.MonkeyPatch) -> TestClient:
    """
    FastAPI TestClient with the ModelLoader singleton stubbed out.

    ``ModelLoader.load`` is monkeypatched to a no-op that sets
    ``_loaded = True``, so the lifespan completes without importing
    insightface or touching the filesystem.

    The singleton (``app/dependencies.py::_model_loader``) persists across
    tests in the same session; the idempotency guard in ``ModelLoader.load``
    means subsequent lifespan runs skip the real load path safely.
    """

    def _noop_load(self: ModelLoader) -> None:
        self._loaded = True  # noqa: SLF001

    monkeypatch.setattr(ModelLoader, "load", _noop_load)

    with TestClient(app, raise_server_exceptions=True) as c:
        yield c


# ---------------------------------------------------------------------------
# Image byte factories
# ---------------------------------------------------------------------------


def make_jpeg_bytes(width: int = 20, height: int = 20) -> bytes:
    """Return a valid JPEG image encoded entirely in memory."""
    img = np.full((height, width, 3), 180, dtype=np.uint8)
    ok, buf = cv2.imencode(".jpg", img)
    assert ok, "cv2.imencode failed for JPEG"
    return buf.tobytes()


def make_png_bytes(width: int = 20, height: int = 20) -> bytes:
    """Return a valid PNG image encoded entirely in memory."""
    img = np.full((height, width, 3), 180, dtype=np.uint8)
    ok, buf = cv2.imencode(".png", img)
    assert ok, "cv2.imencode failed for PNG"
    return buf.tobytes()


def make_corrupt_jpeg_bytes() -> bytes:
    """JPEG magic bytes followed by garbage — cv2.imdecode returns None."""
    return b"\xff\xd8\xff\xe0" + b"\xde\xad\xbe\xef" * 20


# ---------------------------------------------------------------------------
# Embedding factory
# ---------------------------------------------------------------------------


def make_embedding(size: int = 512, seed: Optional[int] = None) -> np.ndarray:
    """
    Return a unit-norm float32 embedding vector.

    Parameters
    ----------
    size:
        Dimensionality (default 512 matches InsightFace buffalo_sc output).
    seed:
        Optional random seed for reproducible embeddings.
    """
    rng = np.random.default_rng(seed)
    vec = rng.standard_normal(size).astype(np.float32)
    return vec / np.linalg.norm(vec)


# ---------------------------------------------------------------------------
# Compare endpoint helper
# ---------------------------------------------------------------------------


def post_compare(
    client: TestClient,
    *,
    img1_bytes: bytes,
    img1_ct: str,
    img2_bytes: bytes,
    img2_ct: str,
    embedding1: Optional[np.ndarray] = None,
    embedding2: Optional[np.ndarray] = None,
    score: float = 87.5,
    match: bool = True,
):
    """
    POST /api/v1/compare with FaceDetector and FaceMatcher overridden via
    ``app.dependency_overrides`` — the FastAPI-idiomatic DI test pattern.

    ``embedding1`` / ``embedding2`` control what the mocked detector returns
    for each image.  Passing ``None`` simulates no-face-detected.
    The overrides are always cleaned up after the request, even on failure.
    """
    mock_detector = MagicMock(spec=FaceDetector)
    mock_detector.get_embedding.side_effect = [embedding1, embedding2]

    mock_matcher = MagicMock(spec=FaceMatcher)
    if embedding1 is not None and embedding2 is not None:
        mock_matcher.compare.return_value = CompareResult(
            face_similarity_score=score,
            match_status="Match" if match else "No Match",
            is_match=match,
        )

    # Override the DI callables for this request only
    original_overrides = dict(app.dependency_overrides)
    app.dependency_overrides[get_face_detector] = lambda: mock_detector
    app.dependency_overrides[get_face_matcher] = lambda: mock_matcher
    try:
        return client.post(
            "/api/v1/compare",
            files={
                "image1": ("image1", io.BytesIO(img1_bytes), img1_ct),
                "image2": ("image2", io.BytesIO(img2_bytes), img2_ct),
            },
        )
    finally:
        app.dependency_overrides = original_overrides

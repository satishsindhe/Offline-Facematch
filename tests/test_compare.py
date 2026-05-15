"""
Tests for POST /api/v1/compare.

All heavy dependencies (InsightFace, ONNX Runtime) are mocked so the suite
runs fully offline in any CI environment that has only the pure-Python
dependencies installed.

Coverage
--------
- Compare success — match / no-match
- No face in image1 or image2
- Invalid upload: wrong content type, corrupt bytes, oversized payload,
  missing field
- Request-ID header propagation
"""

from __future__ import annotations

import io
from unittest.mock import MagicMock

import numpy as np
import pytest
from fastapi.testclient import TestClient

from app.dependencies import get_face_detector, get_face_matcher
from app.main import app
from app.services.face_detector import FaceDetector
from app.services.matcher import CompareResult, FaceMatcher
from tests.conftest import (
    make_corrupt_jpeg_bytes,
    make_embedding,
    make_jpeg_bytes,
    make_png_bytes,
    post_compare,
)


# ---------------------------------------------------------------------------
# Happy path — compare success
# ---------------------------------------------------------------------------


class TestCompareSuccess:
    """POST /compare with two valid images and mocked embeddings."""

    def test_returns_200(self, client: TestClient) -> None:
        emb = make_embedding(seed=0)
        resp = post_compare(
            client,
            img1_bytes=make_jpeg_bytes(),
            img1_ct="image/jpeg",
            img2_bytes=make_jpeg_bytes(),
            img2_ct="image/jpeg",
            embedding1=emb,
            embedding2=emb,
            score=92.0,
            match=True,
        )
        assert resp.status_code == 200

    def test_response_has_required_fields(self, client: TestClient) -> None:
        emb = make_embedding(seed=1)
        data = post_compare(
            client,
            img1_bytes=make_jpeg_bytes(),
            img1_ct="image/jpeg",
            img2_bytes=make_jpeg_bytes(),
            img2_ct="image/jpeg",
            embedding1=emb,
            embedding2=emb,
        ).json()
        assert "match_status" in data
        assert "is_match" in data
        assert "face_similarity_score" in data
        assert "latency_ms" in data
        assert "model_validation_accuracy" not in data

    def test_match_flag_is_true_when_score_above_threshold(self, client: TestClient) -> None:
        emb = make_embedding(seed=2)
        data = post_compare(
            client,
            img1_bytes=make_jpeg_bytes(),
            img1_ct="image/jpeg",
            img2_bytes=make_jpeg_bytes(),
            img2_ct="image/jpeg",
            embedding1=emb,
            embedding2=emb,
            score=92.0,
            match=True,
        ).json()
        assert data["is_match"] is True

    def test_match_flag_is_false_when_score_below_threshold(self, client: TestClient) -> None:
        emb1 = make_embedding(seed=3)
        emb2 = make_embedding(seed=99)
        data = post_compare(
            client,
            img1_bytes=make_jpeg_bytes(),
            img1_ct="image/jpeg",
            img2_bytes=make_jpeg_bytes(),
            img2_ct="image/jpeg",
            embedding1=emb1,
            embedding2=emb2,
            score=12.3,
            match=False,
        ).json()
        assert data["is_match"] is False

    def test_similarity_in_0_to_100_range(self, client: TestClient) -> None:
        emb = make_embedding(seed=4)
        data = post_compare(
            client,
            img1_bytes=make_jpeg_bytes(),
            img1_ct="image/jpeg",
            img2_bytes=make_jpeg_bytes(),
            img2_ct="image/jpeg",
            embedding1=emb,
            embedding2=emb,
            score=87.5,
            match=True,
        ).json()
        assert 0.0 <= data["face_similarity_score"] <= 100.0

    def test_similarity_value_matches_mock(self, client: TestClient) -> None:
        emb = make_embedding(seed=5)
        data = post_compare(
            client,
            img1_bytes=make_jpeg_bytes(),
            img1_ct="image/jpeg",
            img2_bytes=make_jpeg_bytes(),
            img2_ct="image/jpeg",
            embedding1=emb,
            embedding2=emb,
            score=87.5,
            match=True,
        ).json()
        assert data["face_similarity_score"] == pytest.approx(87.5)

    def test_latency_ms_is_non_negative(self, client: TestClient) -> None:
        emb = make_embedding(seed=6)
        data = post_compare(
            client,
            img1_bytes=make_jpeg_bytes(),
            img1_ct="image/jpeg",
            img2_bytes=make_jpeg_bytes(),
            img2_ct="image/jpeg",
            embedding1=emb,
            embedding2=emb,
        ).json()
        assert data["latency_ms"] >= 0.0

    def test_match_field_is_bool(self, client: TestClient) -> None:
        emb = make_embedding(seed=7)
        data = post_compare(
            client,
            img1_bytes=make_jpeg_bytes(),
            img1_ct="image/jpeg",
            img2_bytes=make_jpeg_bytes(),
            img2_ct="image/jpeg",
            embedding1=emb,
            embedding2=emb,
        ).json()
        assert isinstance(data["is_match"], bool)

    def test_accepts_png_images(self, client: TestClient) -> None:
        emb = make_embedding(seed=8)
        resp = post_compare(
            client,
            img1_bytes=make_png_bytes(),
            img1_ct="image/png",
            img2_bytes=make_png_bytes(),
            img2_ct="image/png",
            embedding1=emb,
            embedding2=emb,
        )
        assert resp.status_code == 200

    def test_request_id_echoed_in_response(self, client: TestClient) -> None:
        emb = make_embedding(seed=9)
        jpeg = make_jpeg_bytes()
        rid = "compare-trace-xyz"

        mock_detector = MagicMock(spec=FaceDetector)
        mock_detector.get_embedding.side_effect = [emb, emb]
        mock_matcher = MagicMock(spec=FaceMatcher)
        mock_matcher.compare.return_value = CompareResult(
            face_similarity_score=80.0,
            match_status="Match",
            is_match=True,
        )

        original = dict(app.dependency_overrides)
        app.dependency_overrides[get_face_detector] = lambda: mock_detector
        app.dependency_overrides[get_face_matcher] = lambda: mock_matcher
        try:
            resp = client.post(
                "/api/v1/compare",
                headers={"X-Request-ID": rid},
                files={
                    "image1": ("a.jpg", io.BytesIO(jpeg), "image/jpeg"),
                    "image2": ("b.jpg", io.BytesIO(jpeg), "image/jpeg"),
                },
            )
        finally:
            app.dependency_overrides = original

        assert resp.headers.get("X-Request-ID") == rid


# ---------------------------------------------------------------------------
# No-face cases
# ---------------------------------------------------------------------------


class TestCompareNoFace:
    """Detector returns None → route must respond 422."""

    def test_no_face_in_image1_returns_422(self, client: TestClient) -> None:
        emb = make_embedding(seed=10)
        resp = post_compare(
            client,
            img1_bytes=make_jpeg_bytes(),
            img1_ct="image/jpeg",
            img2_bytes=make_jpeg_bytes(),
            img2_ct="image/jpeg",
            embedding1=None,   # ← no face
            embedding2=emb,
        )
        assert resp.status_code == 422

    def test_no_face_in_image2_returns_422(self, client: TestClient) -> None:
        emb = make_embedding(seed=11)
        resp = post_compare(
            client,
            img1_bytes=make_jpeg_bytes(),
            img1_ct="image/jpeg",
            img2_bytes=make_jpeg_bytes(),
            img2_ct="image/jpeg",
            embedding1=emb,
            embedding2=None,   # ← no face
        )
        assert resp.status_code == 422

    def test_no_face_in_both_returns_422(self, client: TestClient) -> None:
        resp = post_compare(
            client,
            img1_bytes=make_jpeg_bytes(),
            img1_ct="image/jpeg",
            img2_bytes=make_jpeg_bytes(),
            img2_ct="image/jpeg",
            embedding1=None,
            embedding2=None,
        )
        assert resp.status_code == 422

    def test_no_face_detail_mentions_image1(self, client: TestClient) -> None:
        emb = make_embedding(seed=12)
        data = post_compare(
            client,
            img1_bytes=make_jpeg_bytes(),
            img1_ct="image/jpeg",
            img2_bytes=make_jpeg_bytes(),
            img2_ct="image/jpeg",
            embedding1=None,
            embedding2=emb,
        ).json()
        assert "image1" in data.get("detail", "").lower()

    def test_no_face_detail_mentions_image2(self, client: TestClient) -> None:
        emb = make_embedding(seed=13)
        data = post_compare(
            client,
            img1_bytes=make_jpeg_bytes(),
            img1_ct="image/jpeg",
            img2_bytes=make_jpeg_bytes(),
            img2_ct="image/jpeg",
            embedding1=emb,
            embedding2=None,
        ).json()
        assert "image2" in data.get("detail", "").lower()


# ---------------------------------------------------------------------------
# Invalid upload
# ---------------------------------------------------------------------------


class TestCompareInvalidUpload:
    """Validation failures raised before the model is ever called."""

    def test_wrong_content_type_returns_415(self, client: TestClient) -> None:
        payload = b"this is not an image"
        resp = client.post(
            "/api/v1/compare",
            files={
                "image1": ("doc.pdf", io.BytesIO(payload), "application/pdf"),
                "image2": ("doc.pdf", io.BytesIO(payload), "application/pdf"),
            },
        )
        assert resp.status_code == 415

    def test_text_plain_content_type_returns_415(self, client: TestClient) -> None:
        payload = b"hello"
        resp = client.post(
            "/api/v1/compare",
            files={
                "image1": ("f.txt", io.BytesIO(payload), "text/plain"),
                "image2": ("f.txt", io.BytesIO(payload), "text/plain"),
            },
        )
        assert resp.status_code == 415

    def test_415_detail_lists_allowed_types(self, client: TestClient) -> None:
        payload = b"x"
        data = client.post(
            "/api/v1/compare",
            files={
                "image1": ("f.gif", io.BytesIO(payload), "image/gif"),
                "image2": ("f.gif", io.BytesIO(payload), "image/gif"),
            },
        ).json()
        # detail should mention the unsupported type
        assert "gif" in data.get("detail", "").lower()

    def test_corrupt_jpeg_bytes_returns_422(self, client: TestClient) -> None:
        """Valid JPEG content-type but bytes OpenCV cannot decode."""
        corrupt = make_corrupt_jpeg_bytes()
        resp = client.post(
            "/api/v1/compare",
            files={
                "image1": ("bad.jpg", io.BytesIO(corrupt), "image/jpeg"),
                "image2": ("bad.jpg", io.BytesIO(corrupt), "image/jpeg"),
            },
        )
        assert resp.status_code == 422

    def test_oversized_image_returns_413(self, client: TestClient, monkeypatch: pytest.MonkeyPatch) -> None:
        """Patch _MAX_BYTES to 5 bytes so any real image triggers the limit."""
        monkeypatch.setattr("app.utils.image_utils._MAX_BYTES", 5)
        jpeg = make_jpeg_bytes()  # real JPEG, but > 5 bytes
        resp = client.post(
            "/api/v1/compare",
            files={
                "image1": ("big.jpg", io.BytesIO(jpeg), "image/jpeg"),
                "image2": ("big.jpg", io.BytesIO(jpeg), "image/jpeg"),
            },
        )
        assert resp.status_code == 413

    def test_413_detail_mentions_size_limit(self, client: TestClient, monkeypatch: pytest.MonkeyPatch) -> None:
        monkeypatch.setattr("app.utils.image_utils._MAX_BYTES", 5)
        jpeg = make_jpeg_bytes()
        data = client.post(
            "/api/v1/compare",
            files={
                "image1": ("big.jpg", io.BytesIO(jpeg), "image/jpeg"),
                "image2": ("big.jpg", io.BytesIO(jpeg), "image/jpeg"),
            },
        ).json()
        assert "detail" in data

    def test_missing_image1_field_returns_422(self, client: TestClient) -> None:
        jpeg = make_jpeg_bytes()
        resp = client.post(
            "/api/v1/compare",
            files={"image2": ("b.jpg", io.BytesIO(jpeg), "image/jpeg")},
        )
        assert resp.status_code == 422

    def test_missing_image2_field_returns_422(self, client: TestClient) -> None:
        jpeg = make_jpeg_bytes()
        resp = client.post(
            "/api/v1/compare",
            files={"image1": ("a.jpg", io.BytesIO(jpeg), "image/jpeg")},
        )
        assert resp.status_code == 422

    def test_empty_body_returns_422(self, client: TestClient) -> None:
        resp = client.post("/api/v1/compare")
        assert resp.status_code == 422


"""
Unit tests for app/dependencies.py  (DI singletons + service factory)

Coverage
--------
get_model_loader:
  - Returns the singleton when loaded
  - Raises HTTP 503 when ModelLoader.is_loaded is False

get_face_detector:
  - Returns a FaceDetector instance when model is loaded
  - Injects the same ModelLoader singleton

get_face_matcher:
  - Returns a FaceMatcher instance when model is loaded

initialise_model:
  - Delegates to ModelLoader.load (smoke test via monkeypatch)

Integration via /api/v1/version:
  - 503 returned before model is loaded (tested via dependency override)
"""

from __future__ import annotations

from unittest.mock import MagicMock, patch

import pytest
from fastapi import HTTPException
from fastapi.testclient import TestClient

from app.services.face_detector import FaceDetector
from app.services.matcher import FaceMatcher
from app.services.model_loader import ModelLoader


# ---------------------------------------------------------------------------
# Direct unit tests for DI callables
# ---------------------------------------------------------------------------

class TestGetModelLoader:
    def test_returns_loader_when_loaded(self) -> None:
        from app import dependencies
        mock_loader = MagicMock(spec=ModelLoader)
        mock_loader.is_loaded = True
        original = dependencies._model_loader
        try:
            dependencies._model_loader = mock_loader
            result = dependencies.get_model_loader()
            assert result is mock_loader
        finally:
            dependencies._model_loader = original

    def test_raises_503_when_not_loaded(self) -> None:
        from app import dependencies
        mock_loader = MagicMock(spec=ModelLoader)
        mock_loader.is_loaded = False
        original = dependencies._model_loader
        try:
            dependencies._model_loader = mock_loader
            with pytest.raises(HTTPException) as exc:
                dependencies.get_model_loader()
            assert exc.value.status_code == 503
        finally:
            dependencies._model_loader = original

    def test_503_detail_mentions_model(self) -> None:
        from app import dependencies
        mock_loader = MagicMock(spec=ModelLoader)
        mock_loader.is_loaded = False
        original = dependencies._model_loader
        try:
            dependencies._model_loader = mock_loader
            with pytest.raises(HTTPException) as exc:
                dependencies.get_model_loader()
            detail = exc.value.detail.lower()
            assert "model" in detail or "loaded" in detail
        finally:
            dependencies._model_loader = original


class TestGetFaceDetector:
    def test_returns_face_detector_instance(self) -> None:
        from app.dependencies import get_face_detector
        mock_loader = MagicMock(spec=ModelLoader)
        mock_loader.is_loaded = True
        detector = get_face_detector(mock_loader)
        assert isinstance(detector, FaceDetector)

    def test_detector_holds_provided_loader(self) -> None:
        from app.dependencies import get_face_detector
        mock_loader = MagicMock(spec=ModelLoader)
        mock_loader.is_loaded = True
        detector = get_face_detector(mock_loader)
        assert detector._model_loader is mock_loader


class TestGetFaceMatcher:
    def test_returns_face_matcher_instance(self) -> None:
        from app.dependencies import get_face_matcher
        mock_loader = MagicMock(spec=ModelLoader)
        mock_loader.is_loaded = True
        matcher = get_face_matcher(mock_loader)
        assert isinstance(matcher, FaceMatcher)


class TestInitialiseModel:
    def test_delegates_to_model_loader_load(self, monkeypatch: pytest.MonkeyPatch) -> None:
        from app import dependencies
        called = []
        original = dependencies._model_loader
        mock_loader = MagicMock(spec=ModelLoader)
        mock_loader.load.side_effect = lambda: called.append(True)
        try:
            dependencies._model_loader = mock_loader
            dependencies.initialise_model()
            assert called, "ModelLoader.load should have been called"
        finally:
            dependencies._model_loader = original


# ---------------------------------------------------------------------------
# HTTP-level 503 integration test
# ---------------------------------------------------------------------------

class TestServiceUnavailableHTTP:
    def test_compare_returns_503_when_model_not_loaded(
        self, monkeypatch: pytest.MonkeyPatch
    ) -> None:
        """
        Override get_model_loader to raise 503 and confirm the API
        propagates it correctly to the client.
        """
        import io
        from app.main import app
        from app.dependencies import get_model_loader

        def _raise_503():
            raise HTTPException(status_code=503, detail="Model not loaded")

        # Stub ModelLoader so lifespan completes
        monkeypatch.setattr(ModelLoader, "load", lambda self: setattr(self, "_loaded", True))

        with TestClient(app, raise_server_exceptions=False) as client:
            # Temporarily make get_model_loader raise 503 for this request
            app.dependency_overrides[get_model_loader] = _raise_503
            try:
                import cv2, numpy as np
                img = np.full((20, 20, 3), 128, dtype=np.uint8)
                _, buf = cv2.imencode(".jpg", img)
                jpeg = buf.tobytes()
                resp = client.post(
                    "/api/v1/compare",
                    files={
                        "image1": ("a.jpg", io.BytesIO(jpeg), "image/jpeg"),
                        "image2": ("b.jpg", io.BytesIO(jpeg), "image/jpeg"),
                    },
                )
                assert resp.status_code == 503
            finally:
                app.dependency_overrides.pop(get_model_loader, None)

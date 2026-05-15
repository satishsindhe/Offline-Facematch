"""
Tests for GET /health and GET /version.
"""

from __future__ import annotations

import pytest
from fastapi.testclient import TestClient


# ---------------------------------------------------------------------------
# GET /health
# ---------------------------------------------------------------------------


class TestHealth:
    def test_returns_200(self, client: TestClient) -> None:
        assert client.get("/api/v1/health").status_code == 200

    def test_content_type_is_json(self, client: TestClient) -> None:
        response = client.get("/api/v1/health")
        assert "application/json" in response.headers["content-type"]

    def test_status_field_is_ok(self, client: TestClient) -> None:
        data = client.get("/api/v1/health").json()
        assert data["status"] == "ok"

    def test_service_field_present(self, client: TestClient) -> None:
        data = client.get("/api/v1/health").json()
        assert isinstance(data.get("service"), str)
        assert len(data["service"]) > 0

    def test_no_extra_server_errors(self, client: TestClient) -> None:
        """Repeated calls must all succeed (no side-effects)."""
        for _ in range(3):
            assert client.get("/api/v1/health").status_code == 200

    def test_request_id_echoed_in_response_header(self, client: TestClient) -> None:
        rid = "test-request-id-abc"
        response = client.get("/api/v1/health", headers={"X-Request-ID": rid})
        assert response.headers.get("X-Request-ID") == rid

    def test_request_id_auto_generated_when_absent(self, client: TestClient) -> None:
        response = client.get("/api/v1/health")
        assert "X-Request-ID" in response.headers
        assert len(response.headers["X-Request-ID"]) > 0

    def test_method_not_allowed(self, client: TestClient) -> None:
        assert client.post("/api/v1/health").status_code == 405


# ---------------------------------------------------------------------------
# GET /version
# ---------------------------------------------------------------------------


class TestVersion:
    _REQUIRED_KEYS = ("version", "model", "device", "threshold", "allow_multiple_faces")

    def test_returns_200(self, client: TestClient) -> None:
        assert client.get("/api/v1/version").status_code == 200

    def test_content_type_is_json(self, client: TestClient) -> None:
        response = client.get("/api/v1/version")
        assert "application/json" in response.headers["content-type"]

    def test_all_required_keys_present(self, client: TestClient) -> None:
        data = client.get("/api/v1/version").json()
        for key in self._REQUIRED_KEYS:
            assert key in data, f"Missing key: {key}"

    def test_version_is_non_empty_string(self, client: TestClient) -> None:
        data = client.get("/api/v1/version").json()
        assert isinstance(data["version"], str)
        assert len(data["version"]) > 0

    def test_device_is_valid(self, client: TestClient) -> None:
        data = client.get("/api/v1/version").json()
        assert data["device"] in {"cpu", "cuda"}

    def test_threshold_is_float_in_range(self, client: TestClient) -> None:
        data = client.get("/api/v1/version").json()
        assert isinstance(data["threshold"], float)
        assert 0.0 <= data["threshold"] <= 1.0

    def test_allow_multiple_faces_is_bool(self, client: TestClient) -> None:
        data = client.get("/api/v1/version").json()
        assert isinstance(data["allow_multiple_faces"], bool)

    def test_model_is_non_empty_string(self, client: TestClient) -> None:
        data = client.get("/api/v1/version").json()
        assert isinstance(data["model"], str)
        assert len(data["model"]) > 0


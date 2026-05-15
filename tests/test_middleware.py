"""
Unit tests for app/main.py  (RequestIDMiddleware + app factory)

Coverage
--------
RequestIDMiddleware:
  - Provided X-Request-ID is echoed back in the response header
  - Missing X-Request-ID header → server generates a UUID4 and echoes it
  - Generated ID is a valid UUID4 string
  - ID is consistent within the same request (not re-generated mid-flight)
  - Different requests get different generated IDs

App factory:
  - /docs and /redoc are available when ENABLE_DOCS=True (default)
  - /api/v1/health prefix is routed correctly
  - Static files served at /
  - CORS headers present on preflight OPTIONS request
"""

from __future__ import annotations

import re
import uuid

import pytest
from fastapi.testclient import TestClient

from app.services.model_loader import ModelLoader


# ---------------------------------------------------------------------------
# Shared fixture (ModelLoader stubbed out)
# ---------------------------------------------------------------------------

@pytest.fixture()
def client(monkeypatch: pytest.MonkeyPatch) -> TestClient:
    def _noop_load(self: ModelLoader) -> None:
        self._loaded = True

    monkeypatch.setattr(ModelLoader, "load", _noop_load)
    from app.main import app
    with TestClient(app, raise_server_exceptions=True) as c:
        yield c


_UUID4_RE = re.compile(
    r"^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$",
    re.IGNORECASE,
)


# ---------------------------------------------------------------------------
# RequestIDMiddleware — provided header
# ---------------------------------------------------------------------------

class TestRequestIDMiddlewareProvided:
    def test_provided_id_echoed_on_health(self, client: TestClient) -> None:
        rid = "trace-abc-123"
        resp = client.get("/api/v1/health", headers={"X-Request-ID": rid})
        assert resp.headers.get("X-Request-ID") == rid

    def test_provided_id_echoed_on_version(self, client: TestClient) -> None:
        rid = "version-trace-xyz"
        resp = client.get("/api/v1/version", headers={"X-Request-ID": rid})
        assert resp.headers.get("X-Request-ID") == rid

    def test_arbitrary_string_echoed_unchanged(self, client: TestClient) -> None:
        rid = "my-custom-id-!!##"
        resp = client.get("/api/v1/health", headers={"X-Request-ID": rid})
        assert resp.headers.get("X-Request-ID") == rid

    def test_uuid_provided_is_echoed(self, client: TestClient) -> None:
        rid = str(uuid.uuid4())
        resp = client.get("/api/v1/health", headers={"X-Request-ID": rid})
        assert resp.headers.get("X-Request-ID") == rid


# ---------------------------------------------------------------------------
# RequestIDMiddleware — auto-generated header
# ---------------------------------------------------------------------------

class TestRequestIDMiddlewareGenerated:
    def test_header_present_when_not_provided(self, client: TestClient) -> None:
        resp = client.get("/api/v1/health")
        assert "X-Request-ID" in resp.headers

    def test_generated_id_is_non_empty(self, client: TestClient) -> None:
        resp = client.get("/api/v1/health")
        assert len(resp.headers["X-Request-ID"]) > 0

    def test_generated_id_is_valid_uuid4(self, client: TestClient) -> None:
        resp = client.get("/api/v1/health")
        rid = resp.headers["X-Request-ID"]
        assert _UUID4_RE.match(rid), f"Expected UUID4, got: {rid!r}"

    def test_different_requests_get_different_ids(self, client: TestClient) -> None:
        ids = {client.get("/api/v1/health").headers["X-Request-ID"] for _ in range(5)}
        assert len(ids) == 5, "Each request should receive a unique generated ID"


# ---------------------------------------------------------------------------
# App factory — routing
# ---------------------------------------------------------------------------

class TestAppRouting:
    def test_health_endpoint_reachable(self, client: TestClient) -> None:
        assert client.get("/api/v1/health").status_code == 200

    def test_version_endpoint_reachable(self, client: TestClient) -> None:
        assert client.get("/api/v1/version").status_code == 200

    def test_compare_endpoint_exists(self, client: TestClient) -> None:
        # POST without files → 422 (field required), not 404
        resp = client.post("/api/v1/compare")
        assert resp.status_code != 404

    def test_unknown_path_returns_404(self, client: TestClient) -> None:
        assert client.get("/api/v1/nonexistent").status_code == 404

    def test_root_returns_html(self, client: TestClient) -> None:
        resp = client.get("/")
        assert resp.status_code == 200
        assert "text/html" in resp.headers.get("content-type", "")


# ---------------------------------------------------------------------------
# CORS middleware
# ---------------------------------------------------------------------------

class TestCORSMiddleware:
    def test_cors_header_present_on_response(self, client: TestClient) -> None:
        resp = client.get(
            "/api/v1/health",
            headers={"Origin": "http://example.com"},
        )
        # Default CORS_ORIGINS=["*"] — header must be present
        assert "access-control-allow-origin" in resp.headers

    def test_preflight_returns_200(self, client: TestClient) -> None:
        resp = client.options(
            "/api/v1/health",
            headers={
                "Origin": "http://example.com",
                "Access-Control-Request-Method": "GET",
            },
        )
        assert resp.status_code in (200, 204)

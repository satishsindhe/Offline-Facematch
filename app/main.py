"""
Face Match API — Application Entry Point

Responsibilities:
- FastAPI app factory (create_app)
- Lifespan: model loading on startup via the DI singleton, graceful cleanup on shutdown
- Middleware: CORS, request-ID injection
"""

from __future__ import annotations

import uuid
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Awaitable, Callable

from fastapi import FastAPI, Request, Response
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import HTMLResponse
from fastapi.staticfiles import StaticFiles
from starlette.middleware.base import BaseHTTPMiddleware

from app.config import settings
from app.dependencies import initialise_model
from app.logger import get_logger, request_id_ctx
from app.routes import router

logger = get_logger(__name__)


# ---------------------------------------------------------------------------
# Middleware
# ---------------------------------------------------------------------------


class RequestIDMiddleware(BaseHTTPMiddleware):
    """
    Assign a unique request-ID to every incoming request.

    - Reads ``X-Request-ID`` from the request headers when present
      (allows callers to propagate a trace ID end-to-end).
    - Falls back to a freshly generated UUID4 when the header is absent.
    - Stores the ID in ``request_id_ctx`` so all log calls within the
      request scope automatically include it.
    - Echoes the ID back in the ``X-Request-ID`` response header.
    """

    async def dispatch(
        self,
        request: Request,
        call_next: Callable[[Request], Awaitable[Response]],
    ) -> Response:
        rid = request.headers.get("X-Request-ID") or str(uuid.uuid4())
        token = request_id_ctx.set(rid)
        try:
            response = await call_next(request)
            response.headers["X-Request-ID"] = rid
            return response
        finally:
            request_id_ctx.reset(token)


# ---------------------------------------------------------------------------
# Lifespan
# ---------------------------------------------------------------------------


@asynccontextmanager
async def lifespan(app: FastAPI):
    """Initialise the singleton model on startup; log cleanup on shutdown."""
    logger.info(
        "startup",
        extra={
            "event": "startup",
            "app": settings.APP_NAME,
            "version": settings.VERSION,
            "device": settings.DEVICE,
            "model": settings.INSIGHTFACE_MODEL_NAME,
            "threshold": settings.THRESHOLD,
            "allow_multiple_faces": settings.ALLOW_MULTIPLE_FACES,
        },
    )
    initialise_model()  # loads the module-level singleton in app/dependencies.py
    logger.info("startup_complete", extra={"event": "startup_complete"})

    yield  # ── application runs ──────────────────────────────────────────────

    logger.info(
        "shutdown",
        extra={"event": "shutdown", "app": settings.APP_NAME},
    )


# ---------------------------------------------------------------------------
# App factory
# ---------------------------------------------------------------------------


def create_app() -> FastAPI:
    """Construct and return the configured FastAPI application."""
    app = FastAPI(
        title=settings.APP_NAME,
        version=settings.VERSION,
        description=(
            "Fully offline face comparison REST API.\n\n"
            "Powered by **InsightFace** + **ONNX Runtime (CPU/CUDA)**.  "
            "No internet connection required at runtime."
        ),
        docs_url="/docs" if settings.ENABLE_DOCS else None,
        redoc_url="/redoc" if settings.ENABLE_DOCS else None,
        openapi_tags=[
            {"name": "Health", "description": "Liveness and readiness probes."},
            {"name": "Meta", "description": "Service metadata."},
            {"name": "Face Match", "description": "Face comparison endpoints."},
        ],
        lifespan=lifespan,
    )

    # Order matters: RequestIDMiddleware must wrap everything so the ID is
    # available to all downstream middleware and route handlers.
    app.add_middleware(RequestIDMiddleware)
    app.add_middleware(
        CORSMiddleware,
        allow_origins=settings.CORS_ORIGINS,
        allow_credentials=True,
        allow_methods=["*"],
        allow_headers=["*"],
    )

    # Include API routes
    app.include_router(router, prefix="/api/v1")

    # Mount static files
    static_dir = Path(__file__).parent / "static"
    if static_dir.exists():
        app.mount("/static", StaticFiles(directory=str(static_dir)), name="static")

    # Root route - serve the face match UI
    @app.get("/", response_class=HTMLResponse, include_in_schema=False)
    async def serve_ui():
        """Serve the face match web UI."""
        html_file = static_dir / "face_match.html"
        if html_file.exists():
            return HTMLResponse(content=html_file.read_text(encoding="utf-8"))
        return HTMLResponse(
            content="<h1>Face Match API</h1><p>UI not found. Visit <a href='/docs'>/docs</a> for API documentation.</p>"
        )

    return app


app = create_app()

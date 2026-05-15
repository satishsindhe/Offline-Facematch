"""
Dependency injection — process-level singletons and FastAPI Depends callables.

Architecture
------------
``_model_loader`` is a **module-level singleton** created once at import time
and fully initialised during the FastAPI lifespan (see ``main.py``).

All route handlers receive ``FaceDetector`` and ``FaceMatcher`` through
FastAPI's ``Depends`` system rather than constructing them inline, which:

- Makes the dependency graph explicit and visible in ``/docs``.
- Lets tests override any layer in isolation via ``app.dependency_overrides``.
- Keeps route handlers free of construction logic.

Public surface
--------------
``initialise_model()``        — called once from the lifespan.
``get_model_loader()``        — FastAPI dependency; raises 503 if not ready.
``get_face_detector()``       — FastAPI dependency; builds FaceDetector from loader.
``get_face_matcher()``        — FastAPI dependency; builds FaceMatcher from loader.
``ModelLoaderDep``            — Annotated alias for route signatures.
``FaceDetectorDep``           — Annotated alias for route signatures.
``FaceMatcherDep``            — Annotated alias for route signatures.
"""

from __future__ import annotations

from typing import Annotated

from fastapi import Depends, HTTPException, status

from app.logger import get_logger
from app.services.face_detector import FaceDetector
from app.services.matcher import FaceMatcher
from app.services.model_loader import ModelLoader

logger = get_logger(__name__)


# ---------------------------------------------------------------------------
# Process-level singleton
# ---------------------------------------------------------------------------

# Created at import time; loaded (heavy ONNX init) during the lifespan.
_model_loader: ModelLoader = ModelLoader()


def initialise_model() -> None:
    """
    Load the InsightFace pipeline into the singleton.

    Must be called exactly once from the FastAPI lifespan context manager
    before the first request is handled.  Subsequent calls are no-ops
    (``ModelLoader.load`` is idempotent).
    """
    _model_loader.load()


# ---------------------------------------------------------------------------
# Dependency callables
# ---------------------------------------------------------------------------


def get_model_loader() -> ModelLoader:
    """
    FastAPI dependency — return the loaded ``ModelLoader`` singleton.

    Raises ``HTTP 503`` when the lifespan has not completed successfully
    (e.g. the service is still warming up).
    """
    if not _model_loader.is_loaded:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="Model is not loaded yet. Please retry in a moment.",
        )
    return _model_loader


def get_face_detector(
    loader: Annotated[ModelLoader, Depends(get_model_loader)],
) -> FaceDetector:
    """
    FastAPI dependency — return a ``FaceDetector`` backed by the singleton pipeline.

    ``FaceDetector`` is stateless with respect to image data, so a new
    instance per request is cheap and avoids any shared-state concerns.
    """
    return FaceDetector(loader)


def get_face_matcher(
    loader: Annotated[ModelLoader, Depends(get_model_loader)],
) -> FaceMatcher:
    """
    FastAPI dependency — return a ``FaceMatcher`` configured with the active
    similarity threshold from settings.
    """
    return FaceMatcher(loader)


# ---------------------------------------------------------------------------
# Annotated type aliases
#
# Use these in route function signatures instead of ``= Depends(...)`` to
# keep signatures concise and to make overriding in tests straightforward:
#
#     async def compare_faces(
#         detector: FaceDetectorDep,
#         matcher:  FaceMatcherDep,
#     ) -> CompareResponse:
# ---------------------------------------------------------------------------

ModelLoaderDep = Annotated[ModelLoader, Depends(get_model_loader)]
FaceDetectorDep = Annotated[FaceDetector, Depends(get_face_detector)]
FaceMatcherDep = Annotated[FaceMatcher, Depends(get_face_matcher)]

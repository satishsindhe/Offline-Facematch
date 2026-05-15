"""
API Routes — v1

Endpoints
---------
GET  /health   — liveness probe
GET  /version  — service metadata
POST /compare  — face comparison

Dependency injection
--------------------
All heavy service objects (FaceDetector, FaceMatcher) are injected via
FastAPI's Depends system using the Annotated type aliases defined in
``app.dependencies``.  Route handlers contain zero construction logic.
"""

from __future__ import annotations

import time
from typing import Annotated

from fastapi import APIRouter, File, HTTPException, UploadFile, status

from app.config import settings
from app.dependencies import FaceDetectorDep, FaceMatcherDep
from app.logger import get_logger, request_id_ctx
from app.schemas import CompareResponse, HealthResponse, VersionResponse
from app.utils.image_utils import decode_upload_image

logger = get_logger(__name__)

router = APIRouter()


# ---------------------------------------------------------------------------
# GET /health
# ---------------------------------------------------------------------------


@router.get(
    "/health",
    response_model=HealthResponse,
    status_code=status.HTTP_200_OK,
    summary="Health check",
    description="Liveness probe. Returns `200 OK` when the service is running.",
    tags=["Health"],
    responses={
        200: {
            "description": "Service is healthy.",
            "content": {
                "application/json": {
                    "example": {"status": "ok", "service": "Face Match API"}
                }
            },
        }
    },
)
async def health() -> HealthResponse:
    return HealthResponse(status="ok", service=settings.APP_NAME)


# ---------------------------------------------------------------------------
# GET /version
# ---------------------------------------------------------------------------


@router.get(
    "/version",
    response_model=VersionResponse,
    status_code=status.HTTP_200_OK,
    summary="Service version and configuration",
    description="Returns the running version, model name, device, and active threshold.",
    tags=["Meta"],
    responses={
        200: {
            "description": "Version metadata.",
            "content": {
                "application/json": {
                    "example": {
                        "version": "1.0.0",
                        "model": "buffalo_sc",
                        "device": "cpu",
                        "threshold": 0.45,
                        "allow_multiple_faces": False,
                    }
                }
            },
        }
    },
)
async def version() -> VersionResponse:
    return VersionResponse(
        version=settings.VERSION,
        model=settings.INSIGHTFACE_MODEL_NAME,
        device=settings.DEVICE,
        threshold=settings.THRESHOLD,
        allow_multiple_faces=settings.ALLOW_MULTIPLE_FACES,
    )


# ---------------------------------------------------------------------------
# POST /compare
# ---------------------------------------------------------------------------


@router.post(
    "/compare",
    response_model=CompareResponse,
    status_code=status.HTTP_200_OK,
    summary="Compare two face images",
    description=(
        "Upload two images as `multipart/form-data`.  "
        "Each image is decoded, a face embedding is extracted, "
        "and the cosine similarity between the embeddings is returned.\n\n"
        "- **match_status** — 'Match' (≥80%), 'Possible Match' (65–79%), 'No Match' (<65%)\n"
        "- **face_similarity_score** — cosine similarity for this pair [0.0, 100.0]\n"

        "- **latency_ms** — wall-clock inference time in milliseconds"
    ),
    tags=["Face Match"],
    responses={
        200: {
            "description": "Comparison result.",
            "content": {
                "application/json": {
                    "example": {
                        "match_status": "Match",
                        "is_match": True,
                        "face_similarity_score": 82.3,
                        "latency_ms": 42.5,
                    }
                }
            },
        },
        413: {"description": "Image exceeds MAX_IMAGE_SIZE_MB."},
        415: {"description": "Unsupported media type (not JPEG/PNG)."},
        422: {"description": "No face detected in one or both images."},
        503: {"description": "Model not loaded yet."},
    },
)
async def compare_faces(
    image1: Annotated[UploadFile, File(description="First face image — JPEG or PNG.")],
    image2: Annotated[UploadFile, File(description="Second face image — JPEG or PNG.")],
    detector: FaceDetectorDep,
    matcher: FaceMatcherDep,
) -> CompareResponse:
    t_start = time.perf_counter()
    rid = request_id_ctx.get()

    # ── Decode uploads ────────────────────────────────────────────────────────
    img1 = await decode_upload_image(image1)
    img2 = await decode_upload_image(image2)

    # ── Extract embeddings ────────────────────────────────────────────────────
    embedding1 = detector.get_embedding(img1)
    embedding2 = detector.get_embedding(img2)

    if embedding1 is None:
        logger.warning(
            "no_face_detected",
            extra={"event": "no_face", "field": "image1", "request_id": rid},
        )
        raise HTTPException(
            status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
            detail="No face detected in image1.",
        )
    if embedding2 is None:
        logger.warning(
            "no_face_detected",
            extra={"event": "no_face", "field": "image2", "request_id": rid},
        )
        raise HTTPException(
            status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
            detail="No face detected in image2.",
        )

    # ── Compare ───────────────────────────────────────────────────────────────
    result = matcher.compare(embedding1, embedding2)
    latency_ms = round((time.perf_counter() - t_start) * 1000, 2)

    logger.info(
        "compare_complete",
        extra={
            "event": "compare",
            "match_status": result.match_status,
            "is_match": result.is_match,
            "face_similarity_score": result.face_similarity_score,
            "latency_ms": latency_ms,
            "request_id": rid,
        },
    )

    return CompareResponse(
        match_status=result.match_status,
        is_match=result.is_match,
        face_similarity_score=result.face_similarity_score,
        latency_ms=latency_ms,
    )


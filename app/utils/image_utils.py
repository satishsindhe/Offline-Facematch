"""
Image utility helpers — in-memory decoding, validation, and pre-processing.

All image data is handled exclusively in RAM; nothing is written to disk.

Accepted formats : JPEG, JPG, PNG
Max upload size  : 10 MB (hard limit; configurable via MAX_IMAGE_SIZE_MB)
"""

from __future__ import annotations

from typing import Optional

import cv2
import numpy as np
from fastapi import HTTPException, UploadFile, status

from app.config import settings
from app.logger import get_logger

logger = get_logger(__name__)

# Only JPEG and PNG are accepted — WebP and other formats are explicitly rejected
# to guarantee consistent decode behaviour across all deployment environments.
_ALLOWED_CONTENT_TYPES = {"image/jpeg", "image/jpg", "image/png"}

# Hard cap of 10 MB; can be tightened via .env / MAX_IMAGE_SIZE_MB
_MAX_BYTES: int = min(settings.MAX_IMAGE_SIZE_MB, 10) * 1024 * 1024


# ---------------------------------------------------------------------------
# Public helpers
# ---------------------------------------------------------------------------


async def decode_upload_image(upload: UploadFile) -> np.ndarray:
    """
    Read and decode an ``UploadFile`` into a BGR ``np.ndarray``.

    Raises ``HTTPException`` on invalid content type, oversized payload,
    or decoding failure.
    """
    _validate_content_type(upload)
    raw_bytes = await upload.read()
    _validate_size(raw_bytes, upload.filename or "image")
    return _decode_bytes(raw_bytes, upload.filename or "image")


def bytes_to_bgr(data: bytes) -> Optional[np.ndarray]:
    """
    Decode raw image bytes into a BGR uint8 ndarray.
    Returns ``None`` if decoding fails (does not raise).
    """
    if not data:
        return None
    buf = np.frombuffer(data, dtype=np.uint8)
    img = cv2.imdecode(buf, cv2.IMREAD_COLOR)
    return img  # may be None


# ---------------------------------------------------------------------------
# Private helpers
# ---------------------------------------------------------------------------


def _validate_content_type(upload: UploadFile) -> None:
    ct = upload.content_type or ""
    if ct not in _ALLOWED_CONTENT_TYPES:
        raise HTTPException(
            status_code=status.HTTP_415_UNSUPPORTED_MEDIA_TYPE,
            detail=(
                f"Unsupported media type '{ct}'. "
                f"Allowed: {sorted(_ALLOWED_CONTENT_TYPES)}"
            ),
        )


def _validate_size(data: bytes, filename: str) -> None:
    if len(data) > _MAX_BYTES:
        raise HTTPException(
            status_code=status.HTTP_413_REQUEST_ENTITY_TOO_LARGE,
            detail=(
                f"'{filename}' exceeds the {settings.MAX_IMAGE_SIZE_MB} MB limit "
                f"({len(data) / 1024 / 1024:.1f} MB received)."
            ),
        )


def _decode_bytes(data: bytes, filename: str) -> np.ndarray:
    img = bytes_to_bgr(data)
    if img is None:
        raise HTTPException(
            status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
            detail=f"Could not decode image '{filename}'. Ensure it is a valid JPEG/PNG.",
        )
    return img

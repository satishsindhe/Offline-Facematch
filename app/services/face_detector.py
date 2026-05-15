"""
FaceDetector — detects faces and extracts L2-normalised embeddings.

Face-count policy is controlled by ``settings.ALLOW_MULTIPLE_FACES``:

- ``False`` (default): images containing more than one face are rejected
  with HTTP 422 so the caller can prompt the user to re-upload a cleaner photo.
- ``True``: when multiple faces are present the one with the highest detection
  confidence score is selected.

A ``None`` return value signals that the image contains no detectable face.
"""

from __future__ import annotations

from typing import Optional

import cv2
import numpy as np
from fastapi import HTTPException, status

from app.config import settings
from app.logger import get_logger
from app.services.model_loader import ModelLoader

logger = get_logger(__name__)

# ---------------------------------------------------------------------------
# Image preprocessing helpers
# ---------------------------------------------------------------------------
_MAX_SIDE = 1920   # downscale huge images — detector works best at ~640-1920px
_MIN_SIDE = 480    # upscale tiny images so the face region is large enough


def _resize_to_range(bgr: np.ndarray) -> np.ndarray:
    """Ensure the image's longest side is within [_MIN_SIDE, _MAX_SIDE]."""
    h, w = bgr.shape[:2]
    longest = max(h, w)
    if longest > _MAX_SIDE:
        scale = _MAX_SIDE / longest
    elif longest < _MIN_SIDE:
        scale = _MIN_SIDE / longest
    else:
        return bgr
    nw, nh = max(1, int(w * scale)), max(1, int(h * scale))
    interp = cv2.INTER_AREA if scale < 1.0 else cv2.INTER_CUBIC
    return cv2.resize(bgr, (nw, nh), interpolation=interp)


def _enhance_contrast(bgr: np.ndarray) -> np.ndarray:
    """Apply CLAHE on the L-channel (LAB) to improve contrast in dim images."""
    lab = cv2.cvtColor(bgr, cv2.COLOR_BGR2LAB)
    l_ch, a_ch, b_ch = cv2.split(lab)
    clahe = cv2.createCLAHE(clipLimit=2.0, tileGridSize=(8, 8))
    lab_eq = cv2.merge([clahe.apply(l_ch), a_ch, b_ch])
    return cv2.cvtColor(lab_eq, cv2.COLOR_LAB2BGR)


class FaceDetector:
    """
    Thin wrapper around ``ModelLoader.face_analysis`` that enforces
    face-count rules and always returns a unit-norm embedding vector.
    """

    def __init__(self, model_loader: ModelLoader) -> None:
        self._model_loader = model_loader

    # ------------------------------------------------------------------
    # Public API
    # ------------------------------------------------------------------

    def get_embedding(self, image: np.ndarray) -> Optional[np.ndarray]:
        """
        Run face detection + recognition on *image* (BGR uint8 HxWxC).

        Pre-processing pipeline:
          1. Resize to [_MIN_SIDE, _MAX_SIDE] range for consistent detection.
          2. Attempt detection on the (resized) original.
          3. If no face is found or the best det_score is below DET_SCORE_FALLBACK,
             retry with CLAHE contrast enhancement and keep the better result.

        Returns
        -------
        np.ndarray
            L2-normalised 512-d embedding vector, or ``None`` when no face
            is detected after all attempts.

        Raises
        ------
        HTTPException 422
            When ``ALLOW_MULTIPLE_FACES=False`` and more than one face is
            found in the image.
        """
        _DET_SCORE_FALLBACK = 0.65   # below this score, also try enhanced image

        # Step 1 — resize to detection-friendly dimensions
        img = _resize_to_range(image)

        # Step 2 — first detection attempt (original colours)
        faces = self._model_loader.face_analysis.get(img)

        # Step 3 — fallback with CLAHE if no face or low confidence
        best_score = max((float(f.det_score) for f in faces), default=0.0)
        if not faces or best_score < _DET_SCORE_FALLBACK:
            enhanced = _enhance_contrast(img)
            faces_enh = self._model_loader.face_analysis.get(enhanced)
            best_score_enh = max((float(f.det_score) for f in faces_enh), default=0.0)
            if best_score_enh > best_score:
                logger.debug(
                    "contrast_enhancement_improved_detection",
                    extra={
                        "event": "clahe_fallback",
                        "original_score": round(best_score, 4),
                        "enhanced_score": round(best_score_enh, 4),
                    },
                )
                faces = faces_enh

        if not faces:
            logger.debug("no_face_detected", extra={"event": "no_face"})
            return None

        if len(faces) > 1:
            if not settings.ALLOW_MULTIPLE_FACES:
                logger.warning(
                    "multiple_faces_rejected",
                    extra={"event": "multiple_faces", "count": len(faces)},
                )
                raise HTTPException(
                    status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
                    detail=(
                        f"Multiple faces detected ({len(faces)}). "
                        "Upload an image containing exactly one face, or "
                        "set ALLOW_MULTIPLE_FACES=true to use the best-scoring face."
                    ),
                )
            logger.debug(
                "multiple_faces_allowed",
                extra={"event": "multiple_faces_allowed", "count": len(faces)},
            )

        # Pick the face with the highest detection confidence
        best = max(faces, key=lambda f: float(f.det_score))

        embedding: np.ndarray = best.normed_embedding
        norm = np.linalg.norm(embedding)
        if norm == 0.0:
            logger.warning("zero_norm_embedding", extra={"event": "zero_norm_embedding"})
            return None

        return (embedding / norm).astype(np.float32)

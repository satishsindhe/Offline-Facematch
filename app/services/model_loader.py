"""
ModelLoader — initialises and caches the InsightFace FaceAnalysis pipeline.

The InsightFace import is intentionally deferred into ``load()`` so that
unit tests can monkeypatch it without importing the heavy C-extension.
Production safety
-----------------
By default (``ALLOW_MODEL_DOWNLOAD=False``), the loader validates that model
files exist locally before attempting to load.  If models are missing, startup
fails with a clear error message and instructions.

This prevents accidental downloads in production environments where:
- Internet access may be restricted or unavailable
- Deterministic deployments are required
- Download failures would cause silent runtime errors"""

from __future__ import annotations

from typing import Any, Optional

from app.logger import get_logger

logger = get_logger(__name__)


class ModelLoader:
    """
    Owns the single shared ``FaceAnalysis`` instance for the process.

    Call ``load()`` once during application startup (handled by the
    lifespan context manager in ``main.py``).  All subsequent accesses
    go through the ``face_analysis`` property.
    """

    def __init__(self) -> None:
        self._face_analysis: Optional[Any] = None
        self._loaded: bool = False

    # ------------------------------------------------------------------
    # Public API
    # ------------------------------------------------------------------

    def load(self) -> None:
        """
        Initialise the InsightFace FaceAnalysis pipeline from local models.

        - Validates that model files exist before loading (when ALLOW_MODEL_DOWNLOAD=False)
        - Uses ``CPUExecutionProvider`` exclusively (fully offline, no GPU
          dependency required).
        - Idempotent: safe to call multiple times; subsequent calls are no-ops.
        - Raises ``RuntimeError`` when the model directory does not exist or
          the model files cannot be located and downloads are disabled.
        """
        if self._loaded:
            logger.debug("ModelLoader.load() — already loaded, skipping.")
            return

        from insightface.app import FaceAnalysis  # deferred heavy import

        from app.config import settings

        model_dir = settings.MODEL_DIR
        model_pack_dir = model_dir / "models" / settings.INSIGHTFACE_MODEL_NAME

        # Production safety: validate models exist before attempting to load
        if not settings.ALLOW_MODEL_DOWNLOAD:
            if not model_dir.exists():
                raise RuntimeError(
                    f"Model directory does not exist: {model_dir.absolute()}\n\n"
                    "Production mode requires models to be present before startup.\n"
                    "To download models, run:\n\n"
                    "    python -c \"from insightface.app import FaceAnalysis; "
                    f"fa = FaceAnalysis(name='{settings.INSIGHTFACE_MODEL_NAME}', "
                    f"root='{model_dir}'); fa.prepare(ctx_id=-1)\"\n\n"
                    "Or set ALLOW_MODEL_DOWNLOAD=true in your .env (not recommended for production)."
                )

            if not model_pack_dir.exists() or not any(model_pack_dir.glob("*.onnx")):
                raise RuntimeError(
                    f"Model files not found in: {model_pack_dir.absolute()}\n\n"
                    f"Expected ONNX model files for '{settings.INSIGHTFACE_MODEL_NAME}' are missing.\n"
                    "Production mode requires models to be present before startup.\n\n"
                    "To download models, run:\n\n"
                    "    python -c \"from insightface.app import FaceAnalysis; "
                    f"fa = FaceAnalysis(name='{settings.INSIGHTFACE_MODEL_NAME}', "
                    f"root='{model_dir}'); fa.prepare(ctx_id=-1)\"\n\n"
                    "Or set ALLOW_MODEL_DOWNLOAD=true in your .env (not recommended for production)."
                )

            logger.info(
                "model_validation_passed",
                extra={
                    "event": "model_validation_passed",
                    "model": settings.INSIGHTFACE_MODEL_NAME,
                    "model_dir": str(model_dir),
                    "allow_download": False,
                },
            )
        else:
            # Development mode: create directory and allow downloads
            model_dir.mkdir(parents=True, exist_ok=True)
            logger.warning(
                "model_download_allowed",
                extra={
                    "event": "model_download_allowed",
                    "model": settings.INSIGHTFACE_MODEL_NAME,
                    "message": "ALLOW_MODEL_DOWNLOAD=true — models will be downloaded if missing. "
                               "This is not recommended for production.",
                },
            )

        logger.info(
            "model_load_start",
            extra={
                "event": "model_load_start",
                "model": settings.INSIGHTFACE_MODEL_NAME,
                "model_dir": str(model_dir),
                "provider": "CPUExecutionProvider",
                "allow_download": settings.ALLOW_MODEL_DOWNLOAD,
            },
        )

        self._face_analysis = FaceAnalysis(
            name=settings.INSIGHTFACE_MODEL_NAME,
            root=str(model_dir),
            providers=["CPUExecutionProvider"],
        )
        # ctx_id=-1 forces CPU; det_size=(640,640) gives the best balance of
        # detection quality and speed for the RetinaFace/SCRFD detector.
        self._face_analysis.prepare(
            ctx_id=settings.INSIGHTFACE_CTX_ID,
            det_size=(640, 640),
        )

        self._loaded = True
        logger.info(
            "model_load_complete",
            extra={"event": "model_load_complete", "model": settings.INSIGHTFACE_MODEL_NAME},
        )

    @property
    def face_analysis(self) -> Any:
        """Return the loaded ``FaceAnalysis`` instance."""
        if not self._loaded or self._face_analysis is None:
            raise RuntimeError(
                "ModelLoader.load() has not been called. "
                "Ensure the lifespan context manager ran successfully."
            )
        return self._face_analysis

    @property
    def is_loaded(self) -> bool:
        """True after a successful ``load()`` call."""
        return self._loaded

"""
Application configuration — loaded once at import time via pydantic-settings.
All values can be overridden by environment variables or a .env file.
"""

from functools import lru_cache
from pathlib import Path
from typing import List, Literal

from pydantic import Field, field_validator
from pydantic_settings import BaseSettings, SettingsConfigDict

# Valid device identifiers accepted by INSIGHTFACE_DEVICE
DeviceType = Literal["cpu", "cuda"]


class Settings(BaseSettings):
    # ------------------------------------------------------------------
    # App meta
    # ------------------------------------------------------------------
    APP_NAME: str = Field(default="Face Match API", description="Human-readable application name.")
    VERSION: str = Field(default="1.0.0", description="Semantic version string.")
    ENABLE_DOCS: bool = Field(default=True, description="Enable /docs and /redoc endpoints.")

    # ------------------------------------------------------------------
    # Logging
    # ------------------------------------------------------------------
    LOG_LEVEL: str = Field(
        default="INFO",
        description="Python log level: DEBUG | INFO | WARNING | ERROR | CRITICAL.",
    )
    LOG_FORMAT: Literal["json", "text"] = Field(
        default="json",
        description="Log output format: 'json' (structured) or 'text' (human-readable).",
    )

    # ------------------------------------------------------------------
    # Server
    # ------------------------------------------------------------------
    HOST: str = Field(default="0.0.0.0")
    PORT: int = Field(default=8000, ge=1, le=65535)

    # ------------------------------------------------------------------
    # CORS
    # ------------------------------------------------------------------
    CORS_ORIGINS: List[str] = Field(default=["*"])

    # ------------------------------------------------------------------
    # Model / device
    # ------------------------------------------------------------------
    MODEL_DIR: Path = Field(
        default=Path("models"),
        description="Directory where ONNX model weights are stored.",
    )
    INSIGHTFACE_MODEL_NAME: str = Field(
        default="buffalo_sc",
        description="InsightFace model pack name (buffalo_sc = lightweight CPU model).",
    )
    ALLOW_MODEL_DOWNLOAD: bool = Field(
        default=False,
        description=(
            "Allow InsightFace to download models from the internet if missing. "
            "Set to False (default) in production to enforce local-only loading. "
            "When False, the application will fail to start if models are not present."
        ),
    )
    # Human-friendly alias used throughout the codebase
    DEVICE: DeviceType = Field(
        default="cpu",
        description="Inference device: 'cpu' or 'cuda'.",
    )
    # Derived from DEVICE at validation time — used directly by InsightFace
    INSIGHTFACE_CTX_ID: int = Field(
        default=-1,
        description="InsightFace ctx_id: -1 = CPU, 0 = first CUDA GPU.",
    )

    # ------------------------------------------------------------------
    # Matching
    # ------------------------------------------------------------------
    THRESHOLD: float = Field(
        default=0.45,
        ge=0.0,
        le=1.0,
        description="Cosine similarity threshold above which two faces are a match.",
    )
    ALLOW_MULTIPLE_FACES: bool = Field(
        default=False,
        description=(
            "When True, compare the best-scoring face from each image. "
            "When False, reject images that contain more than one face."
        ),
    )

    # ------------------------------------------------------------------
    # Image upload constraints
    # ------------------------------------------------------------------
    MAX_IMAGE_SIZE_MB: int = Field(default=10, ge=1, le=10)

    # ------------------------------------------------------------------
    # Validators
    # ------------------------------------------------------------------

    @field_validator("LOG_LEVEL", mode="before")
    @classmethod
    def _normalise_log_level(cls, v: str) -> str:
        allowed = {"DEBUG", "INFO", "WARNING", "ERROR", "CRITICAL"}
        upper = str(v).upper()
        if upper not in allowed:
            raise ValueError(f"LOG_LEVEL must be one of {allowed}, got '{v}'.")
        return upper

    @field_validator("INSIGHTFACE_CTX_ID", mode="before")
    @classmethod
    def _ctx_id_from_device(cls, v: int) -> int:
        # Allow explicit override; default is derived via model_post_init.
        return v

    def model_post_init(self, __context: object) -> None:
        """Sync INSIGHTFACE_CTX_ID with DEVICE after all fields are set."""
        object.__setattr__(self, "INSIGHTFACE_CTX_ID", 0 if self.DEVICE == "cuda" else -1)

    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        case_sensitive=True,
    )


@lru_cache(maxsize=1)
def get_settings() -> Settings:
    return Settings()


# Module-level singleton — import as:  from app.config import settings
settings: Settings = get_settings()

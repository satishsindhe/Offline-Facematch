"""
Unit tests for app/config.py  (Settings)

Coverage
--------
- Default values for all key fields
- DEVICE / INSIGHTFACE_CTX_ID cross-validation
- LOG_LEVEL normalisation (case-insensitive, rejects invalid values)
- THRESHOLD field boundaries (ge=0, le=1)
- MAX_IMAGE_SIZE_MB field boundaries (ge=1, le=10)
- PORT field boundaries (ge=1, le=65535)
- CORS_ORIGINS default
"""

from __future__ import annotations

import pytest
from pydantic import ValidationError

from app.config import Settings


# ---------------------------------------------------------------------------
# Default values
# ---------------------------------------------------------------------------

class TestSettingsDefaults:
    def test_app_name_default(self) -> None:
        s = Settings()
        assert s.APP_NAME == "Face Match API"

    def test_version_default(self) -> None:
        s = Settings()
        assert s.VERSION == "1.0.0"

    def test_device_default_is_cpu(self) -> None:
        s = Settings()
        assert s.DEVICE == "cpu"

    def test_ctx_id_default_is_minus_one(self) -> None:
        s = Settings()
        assert s.INSIGHTFACE_CTX_ID == -1

    def test_threshold_default(self) -> None:
        s = Settings()
        assert s.THRESHOLD == pytest.approx(0.45)

    def test_allow_multiple_faces_default_false(self) -> None:
        s = Settings()
        assert s.ALLOW_MULTIPLE_FACES is False

    def test_allow_model_download_default_false(self) -> None:
        s = Settings()
        assert s.ALLOW_MODEL_DOWNLOAD is False

    def test_max_image_size_mb_default(self) -> None:
        s = Settings()
        assert s.MAX_IMAGE_SIZE_MB == 10

    def test_log_level_default_is_info(self) -> None:
        s = Settings()
        assert s.LOG_LEVEL == "INFO"

    def test_enable_docs_default_true(self) -> None:
        s = Settings()
        assert s.ENABLE_DOCS is True

    def test_model_name_default(self) -> None:
        s = Settings()
        assert s.INSIGHTFACE_MODEL_NAME == "buffalo_sc"

    def test_cors_origins_default_allows_all(self) -> None:
        s = Settings()
        assert "*" in s.CORS_ORIGINS


# ---------------------------------------------------------------------------
# LOG_LEVEL validation
# ---------------------------------------------------------------------------

class TestLogLevelValidation:
    @pytest.mark.parametrize("level", ["debug", "DEBUG", "Info", "WARNING", "error", "CRITICAL"])
    def test_valid_log_levels_accepted(self, level: str) -> None:
        s = Settings(LOG_LEVEL=level)
        assert s.LOG_LEVEL == level.upper()

    def test_invalid_log_level_raises_validation_error(self) -> None:
        with pytest.raises(ValidationError):
            Settings(LOG_LEVEL="VERBOSE")

    def test_empty_log_level_raises_validation_error(self) -> None:
        with pytest.raises(ValidationError):
            Settings(LOG_LEVEL="")


# ---------------------------------------------------------------------------
# THRESHOLD boundaries
# ---------------------------------------------------------------------------

class TestThresholdBoundaries:
    def test_threshold_zero_is_valid(self) -> None:
        s = Settings(THRESHOLD=0.0)
        assert s.THRESHOLD == 0.0

    def test_threshold_one_is_valid(self) -> None:
        s = Settings(THRESHOLD=1.0)
        assert s.THRESHOLD == 1.0

    def test_threshold_midpoint_is_valid(self) -> None:
        s = Settings(THRESHOLD=0.5)
        assert s.THRESHOLD == pytest.approx(0.5)

    def test_threshold_above_one_raises_validation_error(self) -> None:
        with pytest.raises(ValidationError):
            Settings(THRESHOLD=1.001)

    def test_threshold_below_zero_raises_validation_error(self) -> None:
        with pytest.raises(ValidationError):
            Settings(THRESHOLD=-0.001)


# ---------------------------------------------------------------------------
# MAX_IMAGE_SIZE_MB boundaries
# ---------------------------------------------------------------------------

class TestMaxImageSizeMb:
    def test_value_one_is_valid(self) -> None:
        s = Settings(MAX_IMAGE_SIZE_MB=1)
        assert s.MAX_IMAGE_SIZE_MB == 1

    def test_value_ten_is_valid(self) -> None:
        s = Settings(MAX_IMAGE_SIZE_MB=10)
        assert s.MAX_IMAGE_SIZE_MB == 10

    def test_value_zero_raises_validation_error(self) -> None:
        with pytest.raises(ValidationError):
            Settings(MAX_IMAGE_SIZE_MB=0)

    def test_value_eleven_raises_validation_error(self) -> None:
        with pytest.raises(ValidationError):
            Settings(MAX_IMAGE_SIZE_MB=11)


# ---------------------------------------------------------------------------
# PORT boundaries
# ---------------------------------------------------------------------------

class TestPortBoundaries:
    def test_port_1_is_valid(self) -> None:
        s = Settings(PORT=1)
        assert s.PORT == 1

    def test_port_65535_is_valid(self) -> None:
        s = Settings(PORT=65535)
        assert s.PORT == 65535

    def test_port_0_raises_validation_error(self) -> None:
        with pytest.raises(ValidationError):
            Settings(PORT=0)

    def test_port_65536_raises_validation_error(self) -> None:
        with pytest.raises(ValidationError):
            Settings(PORT=65536)


# ---------------------------------------------------------------------------
# DEVICE / INSIGHTFACE_CTX_ID cross-validation
# ---------------------------------------------------------------------------

class TestDeviceValidation:
    def test_cpu_device_is_valid(self) -> None:
        s = Settings(DEVICE="cpu")
        assert s.DEVICE == "cpu"

    def test_cuda_device_is_valid(self) -> None:
        s = Settings(DEVICE="cuda")
        assert s.DEVICE == "cuda"

    def test_invalid_device_raises_validation_error(self) -> None:
        with pytest.raises(ValidationError):
            Settings(DEVICE="mps")


# ---------------------------------------------------------------------------
# LOG_FORMAT validation
# ---------------------------------------------------------------------------

class TestLogFormat:
    def test_json_format_is_valid(self) -> None:
        s = Settings(LOG_FORMAT="json")
        assert s.LOG_FORMAT == "json"

    def test_text_format_is_valid(self) -> None:
        s = Settings(LOG_FORMAT="text")
        assert s.LOG_FORMAT == "text"

    def test_invalid_format_raises_validation_error(self) -> None:
        with pytest.raises(ValidationError):
            Settings(LOG_FORMAT="xml")

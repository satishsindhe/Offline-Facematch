"""
Unit tests for app/utils/image_utils.py

Coverage
--------
- bytes_to_bgr      : valid JPEG, valid PNG, corrupt bytes, empty bytes
- decode_upload_image (via _validate_content_type, _validate_size, _decode_bytes):
    content-type validation, size validation, corrupt decode
- _resize_to_range  : oversized, undersized, in-range, square/landscape/portrait
- _enhance_contrast : output shape/dtype preserved, pixel values modified
"""

from __future__ import annotations

import io

import cv2
import numpy as np
import pytest
from fastapi import UploadFile
from fastapi import HTTPException

from app.utils.image_utils import (
    _decode_bytes,
    _validate_content_type,
    _validate_size,
    bytes_to_bgr,
)
from app.services.face_detector import _enhance_contrast, _resize_to_range


# ---------------------------------------------------------------------------
# Helpers
# ---------------------------------------------------------------------------

def _make_bgr(h: int = 100, w: int = 100, value: int = 128) -> np.ndarray:
    return np.full((h, w, 3), value, dtype=np.uint8)


def _encode_jpeg(img: np.ndarray) -> bytes:
    ok, buf = cv2.imencode(".jpg", img)
    assert ok
    return buf.tobytes()


def _encode_png(img: np.ndarray) -> bytes:
    ok, buf = cv2.imencode(".png", img)
    assert ok
    return buf.tobytes()


def _make_upload(data: bytes, content_type: str, filename: str = "test.jpg") -> UploadFile:
    return UploadFile(filename=filename, file=io.BytesIO(data), headers={"content-type": content_type})


# ---------------------------------------------------------------------------
# bytes_to_bgr
# ---------------------------------------------------------------------------

class TestBytesToBgr:
    def test_valid_jpeg_returns_ndarray(self) -> None:
        data = _encode_jpeg(_make_bgr())
        img = bytes_to_bgr(data)
        assert img is not None
        assert isinstance(img, np.ndarray)
        assert img.ndim == 3
        assert img.shape[2] == 3

    def test_valid_png_returns_ndarray(self) -> None:
        data = _encode_png(_make_bgr())
        img = bytes_to_bgr(data)
        assert img is not None
        assert img.shape[2] == 3

    def test_corrupt_bytes_returns_none(self) -> None:
        img = bytes_to_bgr(b"\xff\xd8\xff\xe0" + b"\x00" * 10)
        assert img is None

    def test_empty_bytes_returns_none(self) -> None:
        img = bytes_to_bgr(b"")
        assert img is None

    def test_random_bytes_returns_none(self) -> None:
        img = bytes_to_bgr(b"not an image at all")
        assert img is None

    def test_output_dtype_is_uint8(self) -> None:
        data = _encode_jpeg(_make_bgr())
        img = bytes_to_bgr(data)
        assert img is not None
        assert img.dtype == np.uint8

    def test_decoded_shape_matches_source(self) -> None:
        src = _make_bgr(60, 80)
        data = _encode_png(src)
        img = bytes_to_bgr(data)
        assert img is not None
        assert img.shape == (60, 80, 3)


# ---------------------------------------------------------------------------
# _validate_content_type
# ---------------------------------------------------------------------------

class TestValidateContentType:
    def test_jpeg_is_accepted(self) -> None:
        upload = _make_upload(b"x", "image/jpeg")
        _validate_content_type(upload)  # no exception

    def test_jpg_alias_is_accepted(self) -> None:
        upload = _make_upload(b"x", "image/jpg")
        _validate_content_type(upload)  # no exception

    def test_png_is_accepted(self) -> None:
        upload = _make_upload(b"x", "image/png")
        _validate_content_type(upload)  # no exception

    def test_webp_raises_415(self) -> None:
        upload = _make_upload(b"x", "image/webp")
        with pytest.raises(HTTPException) as exc:
            _validate_content_type(upload)
        assert exc.value.status_code == 415

    def test_text_plain_raises_415(self) -> None:
        upload = _make_upload(b"x", "text/plain")
        with pytest.raises(HTTPException) as exc:
            _validate_content_type(upload)
        assert exc.value.status_code == 415

    def test_empty_content_type_raises_415(self) -> None:
        upload = _make_upload(b"x", "")
        with pytest.raises(HTTPException) as exc:
            _validate_content_type(upload)
        assert exc.value.status_code == 415

    def test_error_detail_mentions_allowed_types(self) -> None:
        upload = _make_upload(b"x", "application/pdf")
        with pytest.raises(HTTPException) as exc:
            _validate_content_type(upload)
        assert "image/jpeg" in exc.value.detail or "image/png" in exc.value.detail


# ---------------------------------------------------------------------------
# _validate_size
# ---------------------------------------------------------------------------

class TestValidateSize:
    def test_small_payload_is_accepted(self) -> None:
        _validate_size(b"x" * 100, "img.jpg")  # no exception

    def test_exactly_at_limit_is_accepted(self) -> None:
        from app.utils.image_utils import _MAX_BYTES
        _validate_size(b"x" * _MAX_BYTES, "img.jpg")  # no exception

    def test_one_byte_over_limit_raises_413(self) -> None:
        from app.utils.image_utils import _MAX_BYTES
        with pytest.raises(HTTPException) as exc:
            _validate_size(b"x" * (_MAX_BYTES + 1), "img.jpg")
        assert exc.value.status_code == 413

    def test_error_detail_mentions_filename(self) -> None:
        from app.utils.image_utils import _MAX_BYTES
        with pytest.raises(HTTPException) as exc:
            _validate_size(b"x" * (_MAX_BYTES + 1), "my_photo.jpg")
        assert "my_photo.jpg" in exc.value.detail


# ---------------------------------------------------------------------------
# _decode_bytes
# ---------------------------------------------------------------------------

class TestDecodeBytes:
    def test_valid_jpeg_returns_ndarray(self) -> None:
        data = _encode_jpeg(_make_bgr())
        img = _decode_bytes(data, "img.jpg")
        assert isinstance(img, np.ndarray)
        assert img.ndim == 3

    def test_corrupt_bytes_raises_422(self) -> None:
        with pytest.raises(HTTPException) as exc:
            _decode_bytes(b"\xff\xd8\xff\xe0" + b"\x00" * 10, "bad.jpg")
        assert exc.value.status_code == 422

    def test_error_detail_mentions_filename(self) -> None:
        with pytest.raises(HTTPException) as exc:
            _decode_bytes(b"garbage", "portrait.jpg")
        assert "portrait.jpg" in exc.value.detail


# ---------------------------------------------------------------------------
# _resize_to_range
# ---------------------------------------------------------------------------

class TestResizeToRange:
    def test_image_within_range_is_unchanged(self) -> None:
        img = _make_bgr(600, 800)
        result = _resize_to_range(img)
        assert result.shape == img.shape

    def test_oversized_image_is_downscaled(self) -> None:
        # longest side 3000 > _MAX_SIDE 1920
        img = _make_bgr(2000, 3000)
        result = _resize_to_range(img)
        assert max(result.shape[:2]) <= 1920

    def test_undersized_image_is_upscaled(self) -> None:
        # longest side 200 < _MIN_SIDE 480
        img = _make_bgr(100, 200)
        result = _resize_to_range(img)
        assert max(result.shape[:2]) >= 480

    def test_aspect_ratio_preserved_on_downscale(self) -> None:
        img = _make_bgr(1000, 2000)   # 2:1 landscape
        result = _resize_to_range(img)
        orig_ratio = img.shape[1] / img.shape[0]
        new_ratio  = result.shape[1] / result.shape[0]
        assert abs(orig_ratio - new_ratio) < 0.05

    def test_aspect_ratio_preserved_on_upscale(self) -> None:
        img = _make_bgr(120, 240)   # 2:1 landscape, too small
        result = _resize_to_range(img)
        orig_ratio = img.shape[1] / img.shape[0]
        new_ratio  = result.shape[1] / result.shape[0]
        assert abs(orig_ratio - new_ratio) < 0.05

    def test_output_dtype_is_uint8(self) -> None:
        img = _make_bgr(4000, 4000)
        result = _resize_to_range(img)
        assert result.dtype == np.uint8

    def test_channels_preserved(self) -> None:
        img = _make_bgr(4000, 3000)
        result = _resize_to_range(img)
        assert result.ndim == 3
        assert result.shape[2] == 3

    def test_square_image_downscaled_correctly(self) -> None:
        img = _make_bgr(2500, 2500)
        result = _resize_to_range(img)
        assert result.shape[0] == result.shape[1]
        assert result.shape[0] <= 1920

    def test_single_pixel_image_upscaled(self) -> None:
        img = _make_bgr(1, 1)
        result = _resize_to_range(img)
        assert max(result.shape[:2]) >= 480


# ---------------------------------------------------------------------------
# _enhance_contrast
# ---------------------------------------------------------------------------

class TestEnhanceContrast:
    def test_output_shape_matches_input(self) -> None:
        img = _make_bgr(100, 100)
        result = _enhance_contrast(img)
        assert result.shape == img.shape

    def test_output_dtype_is_uint8(self) -> None:
        img = _make_bgr(100, 100)
        result = _enhance_contrast(img)
        assert result.dtype == np.uint8

    def test_uniform_dark_image_has_values_changed(self) -> None:
        # All-dark image — CLAHE should redistribute the histogram
        img = _make_bgr(64, 64, value=20)
        result = _enhance_contrast(img)
        assert not np.array_equal(result, img), "CLAHE should change pixel values"

    def test_normal_image_values_stay_in_range(self) -> None:
        np.random.seed(42)
        img = np.random.randint(0, 256, (100, 100, 3), dtype=np.uint8)
        result = _enhance_contrast(img)
        assert result.min() >= 0
        assert result.max() <= 255

    def test_large_image_preserved_shape(self) -> None:
        img = _make_bgr(480, 640)
        result = _enhance_contrast(img)
        assert result.shape == (480, 640, 3)

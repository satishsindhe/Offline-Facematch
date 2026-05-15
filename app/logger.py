"""
Centralised structured logging.

Features:
- JSON-formatted log records (one JSON object per line)
- request_id propagation via contextvars (injected by middleware)
- Falls back to plain-text console format when LOG_FORMAT=text
- Reusable logger via get_logger(__name__)

Usage:
    from app.logger import get_logger
    logger = get_logger(__name__)
    logger.info("face detected", extra={"face_score": 0.98})

    # Set request_id for a request scope:
    from app.logger import request_id_ctx
    token = request_id_ctx.set("req-abc-123")
    ...  # all log calls in this scope include request_id
    request_id_ctx.reset(token)
"""

from __future__ import annotations

import json
import logging
import sys
import traceback
from contextvars import ContextVar
from datetime import datetime, timezone
from functools import lru_cache
from typing import Any, Dict, Optional

# ---------------------------------------------------------------------------
# Context variable — set once per HTTP request by middleware
# ---------------------------------------------------------------------------
request_id_ctx: ContextVar[Optional[str]] = ContextVar("request_id", default=None)


# ---------------------------------------------------------------------------
# JSON formatter
# ---------------------------------------------------------------------------


class _JsonFormatter(logging.Formatter):
    """
    Emits one JSON object per log record with the following guaranteed fields::

        {
          "timestamp": "2026-04-29T12:00:00.123456Z",
          "level":     "INFO",
          "logger":    "app.routes",
          "message":   "compare | match=True score=0.9231 latency=41.2ms",
          "request_id": "req-abc-123"   // present only when set
        }

    Any key/value pairs passed via ``extra={}`` are merged into the record.
    Exception tracebacks are serialised under the ``"exc_info"`` key.
    """

    def format(self, record: logging.LogRecord) -> str:  # noqa: A003
        payload: Dict[str, Any] = {
            "timestamp": datetime.fromtimestamp(record.created, tz=timezone.utc).isoformat(
                timespec="microseconds"
            ),
            "level": record.levelname,
            "logger": record.name,
            "message": record.getMessage(),
        }

        # Attach request_id when available
        rid = request_id_ctx.get()
        if rid:
            payload["request_id"] = rid

        # Merge any extra fields the caller supplied
        _STDLIB_ATTRS = logging.LogRecord.__dict__.keys() | {
            "message", "asctime", "exc_text", "stack_info"
        }
        for key, val in record.__dict__.items():
            if key not in _STDLIB_ATTRS and not key.startswith("_"):
                payload[key] = val

        # Serialise exception info
        if record.exc_info:
            payload["exc_info"] = self.formatException(record.exc_info)

        if record.stack_info:
            payload["stack_info"] = self.formatStack(record.stack_info)

        return json.dumps(payload, default=str, ensure_ascii=False)


# ---------------------------------------------------------------------------
# Plain-text formatter (fallback)
# ---------------------------------------------------------------------------

_TEXT_FORMAT = "%(asctime)s | %(levelname)-8s | %(name)s | %(message)s"
_DATE_FORMAT = "%Y-%m-%dT%H:%M:%S"


class _TextFormatter(logging.Formatter):
    """Human-readable formatter that prepends request_id when present."""

    def format(self, record: logging.LogRecord) -> str:  # noqa: A003
        rid = request_id_ctx.get()
        if rid and not hasattr(record, "_rid_injected"):
            record.msg = f"[{rid}] {record.msg}"
            record._rid_injected = True  # noqa: SLF001
        return super().format(record)


# ---------------------------------------------------------------------------
# Root-logger bootstrap (called once)
# ---------------------------------------------------------------------------


def _configure_root_logger(level: str = "INFO", *, use_json: bool = True) -> None:
    """Attach a single console handler to the root logger."""
    root = logging.getLogger()
    if root.handlers:
        return  # already bootstrapped — avoid duplicate handlers

    handler = logging.StreamHandler(sys.stdout)
    handler.setFormatter(_JsonFormatter() if use_json else _TextFormatter(
        fmt=_TEXT_FORMAT, datefmt=_DATE_FORMAT
    ))
    root.addHandler(handler)
    root.setLevel(getattr(logging, level, logging.INFO))


# ---------------------------------------------------------------------------
# Public API
# ---------------------------------------------------------------------------


@lru_cache(maxsize=None)
def get_logger(name: str) -> logging.Logger:
    """
    Return a named logger.

    The root logger is bootstrapped on the first call using ``LOG_LEVEL``
    and ``LOG_FORMAT`` from settings.  Subsequent calls are O(1) due to
    the ``lru_cache``.
    """
    from app.config import settings  # deferred to avoid circular import

    use_json = getattr(settings, "LOG_FORMAT", "json").lower() != "text"
    _configure_root_logger(settings.LOG_LEVEL, use_json=use_json)
    return logging.getLogger(name)


# Module-level convenience instance for top-level scripts
logger: logging.Logger = get_logger("app")

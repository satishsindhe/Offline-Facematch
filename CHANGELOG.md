# Changelog

All notable changes to the Face Match API are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).
This project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

---

## [Unreleased]

### Added
- Nothing yet.

---

## [1.0.0] — 2026-05-19

### Added
- **`POST /api/v1/compare`** — Compare two face images and return a calibrated similarity score (0–100) with a match verdict (`Match` / `Possible Match` / `No Match`).
- **`GET /api/v1/health`** — Liveness probe endpoint.
- **`GET /api/v1/version`** — Service metadata endpoint (model, device, threshold, version).
- **InsightFace buffalo_sc** ONNX model pack support (`det_500m.onnx` + `w600k_mbf.onnx`).
- Sigmoid-calibrated similarity scoring (`K=15, MID=0.35`) for human-readable 0–100 output.
- Three-tier match status: `Match` (≥80 %), `Possible Match` (65–79 %), `No Match` (<65 %).
- `ALLOW_MULTIPLE_FACES` policy: strict single-face enforcement (default) or highest-confidence face selection.
- Image preprocessing pipeline: resize clamp `[480, 1920]px`, CLAHE contrast enhancement.
- `RequestIDMiddleware` — propagates/generates `X-Request-ID` on every request.
- `CORSMiddleware` with configurable `CORS_ORIGINS`.
- Structured JSON logging via `app/logger.py` with request-ID context variable.
- `pydantic-settings` configuration with `.env` support and full environment variable override.
- Browser UI served at `/` (`app/static/face_match.html`).
- Swagger UI at `/docs` and ReDoc at `/redoc` (toggled by `ENABLE_DOCS`).
- `scripts/download_models.py` — one-command model weight downloader.
- `scripts/check_env.py` — pre-flight environment validator (Python version, packages, model files, ONNX load).
- `scripts/generate_test_images.py` — synthetic test image generator for CI.
- `docs/architecture/overview.md` — system diagram, component breakdown, tech stack.
- `docs/architecture/data_flow.md` — dependency graph, startup sequence, embedding pipeline.
- `docs/api/endpoints.md` — full endpoint reference with cURL and Python examples.
- `docs/api/schemas.md` — Pydantic schema reference.
- `docs/deployment/local.md` — local development setup guide.
- `docs/deployment/docker.md` — Docker and Docker Compose deployment guide.
- `docs/deployment/production.md` — Gunicorn + systemd + Nginx production guide.
- Full test suite (`tests/`) with pytest + httpx covering health, compare, matcher, config, middleware, and image utils.
- `.env.example` with annotated configuration reference.
- `.gitignore` tuned for Python / ONNX / IDE artefacts.
- `LICENSE` (MIT).

### Architecture
- Fully offline at runtime — no internet connection required after model download.
- CPU-first design; CUDA supported via `onnxruntime-gpu` drop-in replacement.
- Singleton `ModelLoader` pattern — models loaded once at startup via FastAPI lifespan.
- Zero business logic in route handlers — all logic injected via `FastAPI.Depends`.

---

## Version History Summary

| Version | Date       | Highlights                                      |
|---------|------------|-------------------------------------------------|
| 1.0.0   | 2026-05-19 | Initial production release                      |

---

[Unreleased]: https://github.com/your-org/face-match-api/compare/v1.0.0...HEAD
[1.0.0]: https://github.com/your-org/face-match-api/releases/tag/v1.0.0

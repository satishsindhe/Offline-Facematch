# Face Match API

A production-grade, **fully offline** REST API that compares two face images
and returns a match verdict, similarity score (0–100), and inference latency.

Powered by **InsightFace** + **ONNX Runtime (CPU)** — no GPU, no cloud, no
internet connection required at runtime.

---

## Table of Contents

1. [Tech Stack](#tech-stack)
2. [Project Structure](#project-structure)
3. [Branch Strategy](#branch-strategy)
4. [Prerequisites](#prerequisites)
5. [Setup — Local Development](#setup--local-development)
6. [Configuration Reference](#configuration-reference)
7. [Running the Server](#running-the-server)
8. [API Reference](#api-reference)
9. [curl Examples](#curl-examples)
10. [Running Tests](#running-tests)
11. [Docker](#docker)
12. [Troubleshooting](#troubleshooting)

---

## Tech Stack

| Layer | Library | Version |
|-------|---------|---------|
| Web framework | FastAPI + Uvicorn | 0.115 / 0.30 |
| Face analysis | InsightFace | 0.7.3 |
| Inference runtime | ONNX Runtime (CPU) | 1.18.1 |
| Image processing | OpenCV headless | 4.10 |
| Numerical compute | NumPy | 1.26 |
| Config management | pydantic-settings + python-dotenv | 2.3 / 1.0 |
| Testing | pytest + httpx | 8.2 / 0.27 |

---

## Project Structure

```
face-match-offline-model/
├── app/
│   ├── main.py               # FastAPI app factory, lifespan, middleware
│   ├── routes.py             # Endpoint handlers (health / version / compare)
│   ├── schemas.py            # Pydantic request & response models
│   ├── config.py             # pydantic-settings — all env vars in one place
│   ├── logger.py             # Structured JSON logger + request_id context
│   ├── services/
│   │   ├── model_loader.py   # InsightFace FaceAnalysis init (CPUExecutionProvider)
│   │   ├── face_detector.py  # Face detection, multi-face policy, embedding extraction
│   │   └── matcher.py        # Cosine similarity → 0-100 score + match flag
│   ├── static/
│   │   └── face_match.html   # Browser UI served at /
│   └── utils/
│       └── image_utils.py    # In-memory decode, content-type & size validation
├── docs/
│   ├── architecture/
│   │   ├── overview.md       # System diagram, component breakdown, tech stack
│   │   └── data_flow.md      # Dependency graph, startup sequence, embedding pipeline
│   ├── api/
│   │   ├── endpoints.md      # Full endpoint reference with cURL & Python examples
│   │   └── schemas.md        # Pydantic schema reference
│   └── deployment/
│       ├── local.md          # Local development setup guide
│       ├── docker.md         # Docker & Docker Compose deployment guide
│       └── production.md     # Gunicorn + systemd + Nginx production guide
├── models/
│   └── buffalo_sc/
│       ├── det_500m.onnx     # RetinaFace face detector (must be pre-downloaded)
│       └── w600k_mbf.onnx    # MobileFaceNet ArcFace embedder (must be pre-downloaded)
├── scripts/
│   ├── download_models.py    # One-command InsightFace model weight downloader
│   ├── check_env.py          # Pre-flight validator (Python, packages, model files)
│   └── generate_test_images.py # Synthetic test image generator for CI
├── tests/
│   ├── conftest.py           # Shared fixtures, image factories, embedding helpers
│   ├── test_health.py        # /health and /version tests
│   ├── test_compare.py       # /compare success, no-face, invalid upload tests
│   └── test_matcher.py       # Pure unit tests for FaceMatcher (no HTTP)
├── .env.example              # Annotated configuration reference
├── .gitignore
├── CHANGELOG.md
├── LICENSE                   # MIT
├── README.md
└── requirements.txt
```

---

## Prerequisites

| Requirement | Minimum |
|-------------|---------|
| Python | 3.11+ |
| pip | 23+ |
| RAM | 2 GB (buffalo_sc model) |
| Internet | Required **once** to download model weights (~50 MB) |

> **Production deployment:** Models must be pre-downloaded before starting the
> service.  By default (`ALLOW_MODEL_DOWNLOAD=false`), the API will refuse to
> start if model files are missing, preventing accidental downloads in
> restricted environments.

---

## Setup — Local Development

### 1 — Clone the repository

```bash
git clone <repo-url> face-match-offline-model
cd face-match-offline-model
```

### 2 — Create and activate a virtual environment

```bash
# Create
python -m venv .venv

# Activate — Windows (PowerShell)
.venv\Scripts\Activate.ps1

# Activate — Windows (CMD)
.venv\Scripts\activate.bat

# Activate — Linux / macOS
source .venv/bin/activate
```

### 3 — Install dependencies

```bash
pip install --upgrade pip
pip install -r requirements.txt
```

> **GPU users:** replace `onnxruntime` with `onnxruntime-gpu` in
> `requirements.txt` and set `DEVICE=cuda` in your `.env`.

### 4 — Configure environment

```bash
# Copy the example and edit as needed
cp .env.example .env
```

The only values you are likely to change for local dev are:

```dotenv
LOG_FORMAT=text          # human-readable output instead of JSON
THRESHOLD=0.45           # lower = more permissive match
ALLOW_MULTIPLE_FACES=false
```

### 5 — Pre-download model weights (REQUIRED for production)

**Production deployment requires models to be present before startup.**

By default (`ALLOW_MODEL_DOWNLOAD=false`), the API will refuse to start if
model files are missing, preventing accidental downloads in production.

```bash
# Download models once (requires internet)
python - <<'EOF'
from insightface.app import FaceAnalysis
fa = FaceAnalysis(name="buffalo_sc", root="models")
fa.prepare(ctx_id=-1)
print("Models downloaded successfully.")
EOF
```

After this step, the `models/` directory contains all ONNX weights and the
API operates **100% offline**.

> **Development note:** Set `ALLOW_MODEL_DOWNLOAD=true` in `.env` to allow
> automatic downloads on first run (not recommended for production).

---

## Configuration Reference

All settings are loaded from `.env` (falls back to defaults if the file is
absent).  Environment variables override `.env` values.

| Variable | Default | Description |
|----------|---------|-------------|
| `APP_NAME` | `Face Match API` | Service display name |
| `VERSION` | `1.0.0` | Semantic version |
| `ENABLE_DOCS` | `true` | Serve `/docs` and `/redoc` |
| `HOST` | `0.0.0.0` | Bind address |
| `PORT` | `8000` | Bind port |
| `LOG_LEVEL` | `INFO` | `DEBUG` \| `INFO` \| `WARNING` \| `ERROR` \| `CRITICAL` |
| `LOG_FORMAT` | `json` | `json` (structured) \| `text` (human-readable) |
| `CORS_ORIGINS` | `["*"]` | Allowed CORS origins |
| `MODEL_DIR` | `models` | Directory for ONNX weights |
| `INSIGHTFACE_MODEL_NAME` | `buffalo_sc` | `buffalo_sc` (fast) or `buffalo_l` (accurate) |
| `ALLOW_MODEL_DOWNLOAD` | `false` | Allow automatic model downloads (**NOT** recommended for production) |
| `DEVICE` | `cpu` | `cpu` \| `cuda` |
| `THRESHOLD` | `0.45` | Cosine similarity cut-off — scores ≥ threshold → match |
| `ALLOW_MULTIPLE_FACES` | `false` | Accept images with multiple faces |
| `MAX_IMAGE_SIZE_MB` | `10` | Hard upload limit per image (max 10 MB) |

---

## Running the Server

```bash
# Development — auto-reload on file changes
uvicorn app.main:app --host 0.0.0.0 --port 8000 --reload

# Production — multiple workers
uvicorn app.main:app --host 0.0.0.0 --port 8000 --workers 2

# Or via Python
python -m uvicorn app.main:app --host 0.0.0.0 --port 8000
```

Interactive Swagger UI → http://localhost:8000/docs  
ReDoc → http://localhost:8000/redoc

---

## API Reference

### `GET /api/v1/health`

Liveness probe.

**Response `200 OK`**
```json
{
  "status": "ok",
  "service": "Face Match API"
}
```

---

### `GET /api/v1/version`

Service metadata and active configuration.

**Response `200 OK`**
```json
{
  "version": "1.0.0",
  "model": "buffalo_sc",
  "device": "cpu",
  "threshold": 0.45,
  "allow_multiple_faces": false
}
```

---

### `POST /api/v1/compare`

Compare two face images.

**Request** — `multipart/form-data`

| Field | Type | Constraints |
|-------|------|-------------|
| `image1` | file | JPEG or PNG, ≤ 10 MB |
| `image2` | file | JPEG or PNG, ≤ 10 MB |

**Response `200 OK` — match**
```json
{
  "match": true,
  "similarity": 87.43,
  "latency_ms": 38.2
}
```

**Response `200 OK` — no match**
```json
{
  "match": false,
  "similarity": 21.07,
  "latency_ms": 35.9
}
```

**Error responses**

| Status | Condition |
|--------|-----------|
| `413` | Image exceeds `MAX_IMAGE_SIZE_MB` |
| `415` | Unsupported media type (not JPEG/PNG) |
| `422` | No face detected, multiple faces with `ALLOW_MULTIPLE_FACES=false`, or missing field |
| `503` | Model not loaded (startup still in progress) |

**Field descriptions**

| Field | Range | Description |
|-------|-------|-------------|
| `match` | bool | `true` when `similarity / 100 ≥ THRESHOLD` |
| `similarity` | 0.0 – 100.0 | Cosine similarity × 100; higher = more alike |
| `latency_ms` | ≥ 0 | End-to-end wall-clock time from request receipt to response |

---

## curl Examples

### Health check

```bash
curl -s http://localhost:8000/api/v1/health | python -m json.tool
```

```json
{
  "status": "ok",
  "service": "Face Match API"
}
```

---

### Version

```bash
curl -s http://localhost:8000/api/v1/version | python -m json.tool
```

```json
{
  "version": "1.0.0",
  "model": "buffalo_sc",
  "device": "cpu",
  "threshold": 0.45,
  "allow_multiple_faces": false
}
```

---

### Compare two faces

```bash
curl -s -X POST http://localhost:8000/api/v1/compare \
  -F "image1=@/path/to/person_a.jpg" \
  -F "image2=@/path/to/person_b.jpg" \
  | python -m json.tool
```

**Match result**
```json
{
  "match": true,
  "similarity": 87.43,
  "latency_ms": 38.2
}
```

**No-match result**
```json
{
  "match": false,
  "similarity": 21.07,
  "latency_ms": 35.9
}
```

---

### Pass a custom request trace ID

```bash
curl -s -X POST http://localhost:8000/api/v1/compare \
  -H "X-Request-ID: my-trace-123" \
  -F "image1=@person_a.jpg" \
  -F "image2=@person_b.jpg"
```

The same `X-Request-ID` value is echoed back in the response headers and
appears in every log line generated during that request.

---

### Error examples

```bash
# 415 — wrong content type
curl -s -X POST http://localhost:8000/api/v1/compare \
  -F "image1=@document.pdf;type=application/pdf" \
  -F "image2=@document.pdf;type=application/pdf"
```
```json
{"detail": "Unsupported media type 'application/pdf'. Allowed: ['image/jpeg', 'image/jpg', 'image/png']"}
```

```bash
# 422 — no face detected
curl -s -X POST http://localhost:8000/api/v1/compare \
  -F "image1=@blank_photo.jpg" \
  -F "image2=@person.jpg"
```
```json
{"detail": "No face detected in image1."}
```

---

## Running Tests

```bash
# All tests
pytest -v

# Specific file
pytest tests/test_compare.py -v

# Unit tests only (no HTTP — extremely fast)
pytest tests/test_matcher.py -v

# With coverage report
pip install pytest-cov
pytest --cov=app --cov-report=term-missing
```

All tests run **fully offline** — no model weights are needed.  Heavy
dependencies (InsightFace, ONNX Runtime) are mocked via `monkeypatch` and
`unittest.mock.patch`.

---

## Docker

> Docker support is ready to add.  Below is a minimal starting point.

**`Dockerfile`**

```dockerfile
FROM python:3.11-slim

WORKDIR /app

# System libraries required by OpenCV and InsightFace
RUN apt-get update && apt-get install -y --no-install-recommends \
    libgl1 libglib2.0-0 \
  && rm -rf /var/lib/apt/lists/*

COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY . .

# Pre-download model weights at build time so the image is fully offline
RUN python -c "
from insightface.app import FaceAnalysis
fa = FaceAnalysis(name='buffalo_sc', root='models')
fa.prepare(ctx_id=-1)
"

EXPOSE 8000

CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000", "--workers", "1"]
```

**Build and run**

```bash
docker build -t face-match-api .

docker run -p 8000:8000 \
  -e THRESHOLD=0.45 \
  -e LOG_FORMAT=json \
  face-match-api
```

**Notes**

- Mount `./models` as a volume to avoid re-downloading weights on every build:
  ```bash
  docker run -p 8000:8000 -v "$(pwd)/models:/app/models" face-match-api
  ```
- For GPU inference replace `onnxruntime` with `onnxruntime-gpu` in
  `requirements.txt`, use `nvidia/cuda` as the base image, and set
  `DEVICE=cuda`.
- The `/api/v1/health` endpoint is suitable as a Docker `HEALTHCHECK`:
  ```dockerfile
  HEALTHCHECK --interval=30s --timeout=5s --start-period=15s --retries=3 \
    CMD curl -f http://localhost:8000/api/v1/health || exit 1
  ```

---

## Troubleshooting

### `ModuleNotFoundError: No module named 'insightface'`

The virtual environment is not active or dependencies were not installed.

```bash
# Activate venv first, then:
pip install -r requirements.txt
```

---

### `RuntimeError: Model files not found` on startup

**Production mode requires models to be present before startup.**

By default (`ALLOW_MODEL_DOWNLOAD=false`), the API validates that model files
exist and refuses to start if they are missing.  This prevents accidental
downloads in restricted environments.

**Solution:**

1. Pre-download models on a machine with internet access:
   ```bash
   python -c "
   from insightface.app import FaceAnalysis
   fa = FaceAnalysis(name='buffalo_sc', root='models')
   fa.prepare(ctx_id=-1)
   print('Models downloaded.')
   "
   ```
2. Copy the entire `models/` directory to your production machine.
3. The API will start successfully and operate fully offline.

**Alternative (not recommended for production):**

Set `ALLOW_MODEL_DOWNLOAD=true` in `.env` to allow automatic downloads.  Only
use this in development or trusted environments with reliable internet access.

---

### `422 Unprocessable Entity — No face detected`

- Ensure the image contains a clearly visible, front-facing face.
- Avoid very small faces (< 30 × 30 px), heavy occlusion, or extreme angles.
- Try switching to the higher-accuracy model:
  ```dotenv
  INSIGHTFACE_MODEL_NAME=buffalo_l
  ```

---

### `422 — Multiple faces detected`

By default the API rejects images with more than one face to prevent ambiguous
comparisons.  To allow multi-face images and automatically select the
highest-confidence face:

```dotenv
ALLOW_MULTIPLE_FACES=true
```

---

### Similarity scores seem too low / high

Adjust `THRESHOLD` in `.env`.  The default is `0.45` (score ≥ 45 out of 100).

| Use case | Suggested THRESHOLD |
|----------|---------------------|
| High security (fewer false positives) | 0.55 – 0.65 |
| General purpose | 0.40 – 0.50 |
| High recall (fewer false negatives) | 0.30 – 0.40 |

---

### Slow first request

The model pipeline is loaded once at startup (lifespan event).  If the first
request still feels slow, this is ONNX Runtime's JIT warm-up.  Send one dummy
request after startup to warm the execution provider before serving live traffic.

---

### Logs show `"request_id": null`

The `X-Request-ID` header was not sent by the client.  The middleware
auto-generates a UUID4 for every request; you will see it under the
`X-Request-ID` response header even when you did not send one.

---

### `libGL.so.1: cannot open shared object file` (Linux / Docker)

OpenCV requires a system GL library.

```bash
# Debian / Ubuntu
apt-get install -y libgl1 libglib2.0-0
```

---

## Branch Strategy

This repository follows a **GitFlow**-inspired branching model.

```
main
  └── develop
        ├── feature/android-optimization
        ├── feature/web-threshold-tuning
        └── bugfix/cosine-score
```

| Branch                          | Purpose                                                                                   | Base      |
|---------------------------------|-------------------------------------------------------------------------------------------|-----------|
| `main`                          | Production-ready, stable code. Only receives merges from `develop` via pull request.      | —         |
| `develop`                       | Integration branch. All features and bug fixes are merged here before promoting to `main`.| `main`    |
| `feature/android-optimization`  | On-device ONNX Runtime performance improvements for the Android app (NNAPI, session opts).| `develop` |
| `feature/web-threshold-tuning`  | Makes similarity thresholds (`MATCH_THRESHOLD`, `POSSIBLE_MATCH_THRESHOLD`) fully configurable via environment variables instead of hard-coded values. | `develop` |
| `bugfix/cosine-score`           | Fixes cosine similarity clipping: raw dot product of unit vectors is in `[-1, 1]`; previous code clamped to `[0, 1]`, discarding negative scores for clear impostors. | `develop` |

### Branch Workflow

```bash
# 1. Start a new feature from develop
git checkout develop
git pull origin develop
git checkout -b feature/my-feature

# 2. Work, commit
git add .
git commit -m "feat: describe change"

# 3. Merge back into develop via PR
git checkout develop
git merge --no-ff feature/my-feature

# 4. When develop is stable, promote to main
git checkout main
git merge --no-ff develop
git tag -a v1.1.0 -m "Release v1.1.0"
```

### Commit Message Convention

| Prefix    | Use for                                      |
|-----------|----------------------------------------------|
| `feat:`   | New feature                                  |
| `fix:`    | Bug fix                                      |
| `perf:`   | Performance improvement                      |
| `docs:`   | Documentation only                           |
| `test:`   | Adding or updating tests                     |
| `chore:`  | Build, tooling, dependency updates           |
| `refactor:` | Code restructure with no behaviour change  |

---

## License

MIT


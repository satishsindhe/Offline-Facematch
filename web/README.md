# Face Match — Web (API + Browser UI)

A production-grade, **fully offline** REST API that compares two face images and returns a match verdict, similarity score (0–100), and inference latency. Includes a single-page browser UI for zero-code testing.

Powered by **InsightFace** + **ONNX Runtime (CPU)** — no GPU, no cloud, no internet connection required at runtime.

---

## Table of Contents

1. [Tech Stack](#tech-stack)
2. [Project Structure](#project-structure)
3. [Prerequisites](#prerequisites)
4. [Setup](#setup)
5. [Configuration Reference](#configuration-reference)
6. [Running the Server](#running-the-server)
7. [Browser UI](#browser-ui)
8. [API Reference](#api-reference)
9. [cURL Examples](#curl-examples)
10. [Running Tests](#running-tests)
11. [Docker](#docker)
12. [Troubleshooting](#troubleshooting)

---

## Tech Stack

| Layer              | Library                          | Version     |
|--------------------|----------------------------------|-------------|
| Web framework      | FastAPI + Uvicorn                | 0.115 / 0.30|
| Face analysis      | InsightFace                      | 0.7.3       |
| Inference runtime  | ONNX Runtime (CPU)               | 1.18.1      |
| Image processing   | OpenCV headless                  | 4.10        |
| Numerical compute  | NumPy                            | 1.26        |
| Config management  | pydantic-settings + python-dotenv| 2.3 / 1.0   |
| Testing            | pytest + httpx                   | 8.2 / 0.27  |

---

## Project Structure

```
(repo root)/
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
├── models/
│   └── buffalo_sc/
│       ├── det_500m.onnx     # RetinaFace face detector
│       └── w600k_mbf.onnx    # MobileFaceNet ArcFace embedder
├── scripts/
│   ├── download_models.py    # One-command model weight downloader
│   ├── check_env.py          # Pre-flight environment validator
│   └── generate_test_images.py
├── tests/
│   ├── conftest.py
│   ├── test_health.py
│   ├── test_compare.py
│   └── test_matcher.py
├── .env.example
└── requirements.txt
```

---

## Prerequisites

| Requirement | Minimum     | Notes                                        |
|-------------|-------------|----------------------------------------------|
| Python      | 3.9+        | 3.11 recommended                             |
| pip         | 23+         |                                              |
| RAM         | 2 GB        | buffalo_sc loads ~150 MB per worker          |
| Internet    | Once only   | To download model weights (~50 MB)           |

---

## Setup

### 1. Create and activate a virtual environment

```bash
python -m venv .venv

# Windows (PowerShell)
.venv\Scripts\Activate.ps1

# Windows (CMD)
.venv\Scripts\activate.bat

# Linux / macOS
source .venv/bin/activate
```

### 2. Install dependencies

```bash
pip install --upgrade pip
pip install -r requirements.txt
```

> **GPU users:** replace `onnxruntime==1.18.1` with `onnxruntime-gpu==1.18.1` and set `DEVICE=cuda` in `.env`.

### 3. Download model weights (required once)

```bash
python scripts/download_models.py
```

This writes `det_500m.onnx` and `w600k_mbf.onnx` into `models/buffalo_sc/`.  
After this step the service runs **100% offline**.

### 4. Validate your environment

```bash
python scripts/check_env.py
```

### 5. Configure (optional)

```bash
cp .env.example .env
# edit .env as needed
```

---

## Configuration Reference

All settings are loaded from `.env` (falls back to built-in defaults).  
Any variable can also be set as a shell environment variable.

| Variable                  | Default           | Description                                                      |
|---------------------------|-------------------|------------------------------------------------------------------|
| `APP_NAME`                | `Face Match API`  | Service display name                                             |
| `VERSION`                 | `1.0.0`           | Semantic version                                                 |
| `ENABLE_DOCS`             | `true`            | Serve `/docs` and `/redoc`                                       |
| `HOST`                    | `0.0.0.0`         | Bind address                                                     |
| `PORT`                    | `8000`            | Bind port                                                        |
| `LOG_LEVEL`               | `INFO`            | `DEBUG` \| `INFO` \| `WARNING` \| `ERROR` \| `CRITICAL`         |
| `LOG_FORMAT`              | `json`            | `json` (structured) \| `text` (human-readable)                  |
| `CORS_ORIGINS`            | `["*"]`           | Allowed CORS origins                                             |
| `MODEL_DIR`               | `models`          | Directory containing ONNX weights                               |
| `INSIGHTFACE_MODEL_NAME`  | `buffalo_sc`      | `buffalo_sc` (fast/CPU) or `buffalo_l` (accurate)               |
| `ALLOW_MODEL_DOWNLOAD`    | `false`           | Auto-download if weights are missing (**not** for production)    |
| `DEVICE`                  | `cpu`             | `cpu` \| `cuda`                                                 |
| `THRESHOLD`               | `0.45`            | Raw cosine similarity cut-off for match verdict                  |
| `ALLOW_MULTIPLE_FACES`    | `false`           | Accept images containing more than one face                      |
| `MAX_IMAGE_SIZE_MB`       | `10`              | Per-image upload size limit                                      |

---

## Running the Server

```bash
# Development — auto-reload on file changes
uvicorn app.main:app --host 0.0.0.0 --port 8000 --reload

# Production — multiple workers
uvicorn app.main:app --host 0.0.0.0 --port 8000 --workers 2
```

| URL                                   | Purpose                    |
|---------------------------------------|----------------------------|
| `http://localhost:8000/`              | Browser UI                 |
| `http://localhost:8000/docs`          | Swagger UI (interactive)   |
| `http://localhost:8000/redoc`         | ReDoc API reference        |
| `http://localhost:8000/api/v1/health` | Liveness probe             |

---

## Browser UI

Open **http://localhost:8000/** in any modern browser.

- Upload two face images using the form.
- Click **Compare** — results are shown inline without writing any code.
- The UI calls `POST /api/v1/compare` and displays the similarity score and match verdict.

---

## API Reference

### `GET /api/v1/health`

```json
{ "status": "ok", "service": "Face Match API" }
```

### `GET /api/v1/version`

```json
{
  "version": "1.0.0",
  "model": "buffalo_sc",
  "device": "cpu",
  "threshold": 0.45,
  "allow_multiple_faces": false
}
```

### `POST /api/v1/compare`

**Request** — `multipart/form-data`

| Field    | Type | Constraints            |
|----------|------|------------------------|
| `image1` | file | JPEG / PNG / WebP, ≤ 10 MB |
| `image2` | file | JPEG / PNG / WebP, ≤ 10 MB |

**Response `200 OK`**

```json
{
  "face_similarity_score": 87.3,
  "match_status": "Match",
  "latency_ms": 142.5
}
```

| Field                   | Range        | Description                                        |
|-------------------------|--------------|----------------------------------------------------|
| `face_similarity_score` | 0.0 – 100.0  | Sigmoid-calibrated cosine similarity               |
| `match_status`          | —            | `"Match"` / `"Possible Match"` / `"No Match"`      |
| `latency_ms`            | ≥ 0          | End-to-end inference wall-clock time               |

**Match tiers**

| Score       | Status           |
|-------------|------------------|
| ≥ 80 %      | Match            |
| 65 – 79 %   | Possible Match   |
| < 65 %      | No Match         |

**Error codes**

| HTTP  | Cause                                                         |
|-------|---------------------------------------------------------------|
| `400` | Image could not be decoded                                    |
| `422` | No face detected / multiple faces (strict mode) / missing field |
| `503` | Model not yet loaded                                          |

---

## cURL Examples

```bash
# Health check
curl http://localhost:8000/api/v1/health

# Compare two faces
curl -X POST http://localhost:8000/api/v1/compare \
  -F "image1=@person_a.jpg" \
  -F "image2=@person_b.jpg"

# With a custom trace ID
curl -X POST http://localhost:8000/api/v1/compare \
  -H "X-Request-ID: trace-001" \
  -F "image1=@person_a.jpg" \
  -F "image2=@person_b.jpg"
```

**Python**

```python
import requests

with open("face1.jpg", "rb") as f1, open("face2.jpg", "rb") as f2:
    r = requests.post(
        "http://localhost:8000/api/v1/compare",
        files={"image1": f1, "image2": f2},
    )
print(r.json())
```

---

## Running Tests

```bash
# All tests
pytest tests/ -v

# With coverage
pytest tests/ --cov=app --cov-report=term-missing
```

All tests run **fully offline** — model weights are mocked via `unittest.mock`.

---

## Docker

```dockerfile
FROM python:3.11-slim

WORKDIR /app

RUN apt-get update && apt-get install -y --no-install-recommends \
    libgl1 libglib2.0-0 \
  && rm -rf /var/lib/apt/lists/*

COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY app/ ./app/
COPY models/ ./models/

EXPOSE 8000
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
```

```bash
docker build -t face-match-api .
docker run -p 8000:8000 face-match-api
```

See [docs/deployment/docker.md](../docs/deployment/docker.md) for the full Docker Compose guide including GPU and production configurations.

---

## Troubleshooting

| Symptom | Fix |
|---------|-----|
| `No module named 'insightface'` | Activate venv and run `pip install -r requirements.txt` |
| `RuntimeError: Model files not found` | Run `python scripts/download_models.py` |
| `422 No face detected` | Ensure the image has a clear, front-facing face ≥ 30 × 30 px |
| `422 Multiple faces detected` | Set `ALLOW_MULTIPLE_FACES=true` in `.env` |
| `libGL.so.1: cannot open shared object` | `apt-get install -y libgl1 libglib2.0-0` |

For the full production deployment guide see [docs/deployment/production.md](../docs/deployment/production.md).

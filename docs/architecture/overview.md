# Architecture Overview

## Summary

The Face Match API is a **fully offline**, REST-based face comparison service built on FastAPI and powered by InsightFace ONNX models. No internet connection is required at runtime.

---

## High-Level Architecture

```
┌─────────────────────────────────────────────────────────────┐
│                         Client                              │
│  Browser UI  /  Android App  /  REST Client                 │
└────────────────────────────┬────────────────────────────────┘
                             │  HTTP (multipart/form-data)
                             ▼
┌─────────────────────────────────────────────────────────────┐
│                      FastAPI Application                    │
│                                                             │
│  ┌────────────────────┐   ┌────────────────────────────┐   │
│  │ RequestIDMiddleware│   │      CORSMiddleware         │   │
│  └────────────────────┘   └────────────────────────────┘   │
│                                                             │
│  ┌──────────────────────────────────────────────────────┐  │
│  │                   API Router  /api/v1                │  │
│  │  GET  /health   GET  /version   POST  /compare       │  │
│  └──────────────────────────────────────────────────────┘  │
│                                                             │
│  ┌──────────────────┐   ┌────────────────────────────────┐ │
│  │  FaceDetector    │   │       FaceMatcher              │ │
│  │  (ONNX det_500m) │   │  (ONNX w600k_mbf / ArcFace)   │ │
│  └──────────────────┘   └────────────────────────────────┘ │
│                                                             │
│  ┌──────────────────────────────────────────────────────┐  │
│  │                  ModelLoader (singleton)             │  │
│  │         buffalo_sc pack  (det_500m + w600k_mbf)      │  │
│  └──────────────────────────────────────────────────────┘  │
└─────────────────────────────────────────────────────────────┘
                             │
                             ▼
              ┌──────────────────────────┐
              │   models/buffalo_sc/     │
              │   ├── det_500m.onnx      │
              │   └── w600k_mbf.onnx     │
              └──────────────────────────┘
```

---

## Component Breakdown

### `app/main.py` — App Factory & Lifespan
- Creates the FastAPI application via `create_app()`.
- Registers middleware (request-ID injection, CORS).
- On **startup**: loads the InsightFace model singleton via `initialise_model()`.
- Mounts `/static` for the browser UI and serves `face_match.html` at `/`.

### `app/config.py` — Settings
- Powered by `pydantic-settings`; all values can be overridden by environment variables or a `.env` file.
- Key settings: `MODEL_DIR`, `INSIGHTFACE_MODEL_NAME`, `DEVICE`, `THRESHOLD`, `ALLOW_MULTIPLE_FACES`.

### `app/routes.py` — API Endpoints
- Thin route handlers with zero business logic.
- Services are injected via FastAPI `Depends` (see `app/dependencies.py`).

### `app/services/face_detector.py` — FaceDetector
- Runs `det_500m.onnx` (RetinaFace-style detector).
- Preprocesses images: resize to `[480, 1920]px`, optional CLAHE contrast enhancement.
- Enforces the single-face / multi-face policy from `settings.ALLOW_MULTIPLE_FACES`.
- Returns an L2-normalised 512-dimensional embedding vector.

### `app/services/matcher.py` — FaceMatcher
- Computes cosine similarity between two normalised embeddings.
- Applies a sigmoid calibration function (`K=15, MID=0.35`) to map raw cosine `[0,1]` → human-readable score `[0, 100]`.
- Thresholds:

  | Score        | Status          |
  |-------------|-----------------|
  | ≥ 80 %      | Match           |
  | 65 – 79 %   | Possible Match  |
  | < 65 %      | No Match        |

### `app/services/model_loader.py` — ModelLoader
- Singleton pattern: the InsightFace `FaceAnalysis` app is loaded once at startup.
- Reads models from `MODEL_DIR / INSIGHTFACE_MODEL_NAME`.
- `ALLOW_MODEL_DOWNLOAD=False` by default — models must be present on disk.

### `app/utils/image_utils.py` — Image Utilities
- Decodes uploaded files (`UploadFile`) to OpenCV BGR arrays.
- Handles JPEG, PNG, WebP, and BMP formats.

### `app/static/face_match.html` — Browser UI
- Single-page web interface for testing the `/compare` endpoint.
- Served at the root URL `/`.

---

## Request Flow — `POST /api/v1/compare`

```
Client  ──►  POST /api/v1/compare  (image1, image2)
               │
               ▼
        RequestIDMiddleware  (assign / echo X-Request-ID)
               │
               ▼
        Route handler  (routes.py)
               │
        ┌──────┴───────┐
        ▼              ▼
  decode image1    decode image2       (image_utils.py)
        │              │
        ▼              ▼
  detect face 1   detect face 2       (face_detector.py → det_500m.onnx)
  get embedding   get embedding       (w600k_mbf.onnx)
        │              │
        └──────┬───────┘
               ▼
        cosine similarity              (matcher.py)
        sigmoid calibration
               │
               ▼
        CompareResponse  ──►  Client
        {
          "face_similarity_score": 87.3,
          "match_status": "Match",
          "latency_ms": 142.5
        }
```

---

## Model Details

| File             | Role                        | Architecture            |
|------------------|-----------------------------|-------------------------|
| `det_500m.onnx`  | Face detection & alignment  | RetinaFace (500 M FLOPs)|
| `w600k_mbf.onnx` | Face embedding (recognition)| MobileFaceNet / ArcFace |

Both models are part of InsightFace's **buffalo_sc** pack — a lightweight configuration optimised for CPU inference.

---

## Technology Stack

| Layer           | Library / Tool                  | Version   |
|-----------------|---------------------------------|-----------|
| API Framework   | FastAPI                         | 0.115.0   |
| ASGI Server     | Uvicorn                         | 0.30.6    |
| Schema / Config | Pydantic + pydantic-settings    | 2.7.4     |
| ML Runtime      | ONNX Runtime (CPU)              | 1.18.1    |
| Face Analysis   | InsightFace                     | 0.7.3     |
| Image Processing| OpenCV (headless)               | 4.10.0.84 |
| Numerics        | NumPy                           | 1.26.4    |

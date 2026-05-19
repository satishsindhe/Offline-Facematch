# Local Development Setup

## Prerequisites

| Requirement      | Version       | Notes                                           |
|-----------------|---------------|-------------------------------------------------|
| Python          | 3.9 – 3.11    | 3.12+ not tested with InsightFace 0.7.3         |
| pip             | ≥ 22          |                                                 |
| Git             | any           |                                                 |
| ONNX models     | buffalo_sc    | Must be pre-downloaded (see below)              |

---

## 1. Clone the Repository

```bash
git clone <repo-url>
cd face_match_offline_model
```

---

## 2. Create a Virtual Environment

```bash
python -m venv .venv

# Windows
.venv\Scripts\activate

# macOS / Linux
source .venv/bin/activate
```

---

## 3. Install Dependencies

```bash
pip install -r requirements.txt
```

> **Note:** `onnxruntime==1.18.1` is the CPU-only build. For GPU inference replace it with `onnxruntime-gpu==1.18.1` and ensure CUDA 11.8+ is installed.

---

## 4. Verify Model Files

The `buffalo_sc` ONNX models must be present at:

```
models/
└── buffalo_sc/
    ├── det_500m.onnx
    └── w600k_mbf.onnx
```

If the models are missing, set `ALLOW_MODEL_DOWNLOAD=true` in your `.env` to allow InsightFace to download them automatically on first startup (requires internet access).

---

## 5. Configure Environment (Optional)

Create a `.env` file in the project root to override defaults:

```ini
# .env
APP_NAME=Face Match API
VERSION=1.0.0
LOG_LEVEL=INFO
LOG_FORMAT=text          # 'text' is easier to read during development
HOST=0.0.0.0
PORT=8000
MODEL_DIR=models
INSIGHTFACE_MODEL_NAME=buffalo_sc
ALLOW_MODEL_DOWNLOAD=false
DEVICE=cpu               # or 'cuda'
THRESHOLD=0.45
ALLOW_MULTIPLE_FACES=false
CORS_ORIGINS=["*"]
ENABLE_DOCS=true
```

---

## 6. Start the Development Server

```bash
uvicorn app.main:app --host 0.0.0.0 --port 8000 --reload
```

| URL                              | Purpose                      |
|----------------------------------|------------------------------|
| `http://localhost:8000/`         | Browser UI                   |
| `http://localhost:8000/docs`     | Swagger UI (interactive API) |
| `http://localhost:8000/redoc`    | ReDoc API documentation      |
| `http://localhost:8000/api/v1/health` | Health check            |

---

## 7. Run Tests

```bash
pytest tests/ -v
```

Run a specific test file:
```bash
pytest tests/test_compare.py -v
```

With coverage:
```bash
pytest tests/ --cov=app --cov-report=term-missing
```

---

## Troubleshooting

### `ModuleNotFoundError: No module named 'insightface'`
Ensure the virtual environment is activated and dependencies are installed:
```bash
pip install -r requirements.txt
```

### Models not found at startup
Verify the directory structure:
```
models/buffalo_sc/det_500m.onnx
models/buffalo_sc/w600k_mbf.onnx
```
Or set `ALLOW_MODEL_DOWNLOAD=true` to auto-download.

### Port 8000 already in use
Change the port:
```bash
uvicorn app.main:app --port 8001
```

### CUDA not available
The default configuration uses `DEVICE=cpu`. For GPU, install `onnxruntime-gpu` and set `DEVICE=cuda`.

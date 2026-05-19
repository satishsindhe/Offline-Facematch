# Docker Deployment

## Prerequisites

- Docker ≥ 24.0
- Docker Compose ≥ 2.20 (optional but recommended)
- ONNX model files present in `models/buffalo_sc/`

---

## Dockerfile

Create a `Dockerfile` in the project root:

```dockerfile
FROM python:3.11-slim

WORKDIR /app

# System dependencies for OpenCV
RUN apt-get update && apt-get install -y --no-install-recommends \
    libglib2.0-0 libsm6 libxext6 libxrender-dev libgl1 \
    && rm -rf /var/lib/apt/lists/*

# Install Python dependencies
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

# Copy application source
COPY app/ ./app/
COPY models/ ./models/

# Non-root user for security
RUN useradd -m appuser && chown -R appuser:appuser /app
USER appuser

EXPOSE 8000

CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
```

---

## Build & Run

**Build the image:**
```bash
docker build -t face-match-api:latest .
```

**Run the container:**
```bash
docker run -d \
  --name face-match-api \
  -p 8000:8000 \
  -e LOG_FORMAT=json \
  -e LOG_LEVEL=INFO \
  face-match-api:latest
```

**Check logs:**
```bash
docker logs -f face-match-api
```

**Stop the container:**
```bash
docker stop face-match-api
```

---

## Docker Compose

Create `docker-compose.yml` in the project root:

```yaml
version: "3.9"

services:
  face-match-api:
    build: .
    image: face-match-api:latest
    container_name: face-match-api
    ports:
      - "8000:8000"
    environment:
      LOG_FORMAT: json
      LOG_LEVEL: INFO
      DEVICE: cpu
      ALLOW_MODEL_DOWNLOAD: "false"
    volumes:
      - ./models:/app/models:ro   # mount models as read-only
    restart: unless-stopped
    healthcheck:
      test: ["CMD", "curl", "-f", "http://localhost:8000/api/v1/health"]
      interval: 30s
      timeout: 10s
      retries: 3
      start_period: 30s
```

**Start:**
```bash
docker compose up -d
```

**View logs:**
```bash
docker compose logs -f
```

**Stop:**
```bash
docker compose down
```

---

## GPU (CUDA) Variant

To enable CUDA inference, modify the Docker image and compose file:

1. Change the base image to an ONNX Runtime GPU image:
   ```dockerfile
   FROM mcr.microsoft.com/onnxruntime/server:latest-cuda
   ```
   Or use `python:3.11-slim` and install `onnxruntime-gpu` instead of `onnxruntime`.

2. In `requirements.txt`, replace:
   ```
   onnxruntime==1.18.1
   ```
   with:
   ```
   onnxruntime-gpu==1.18.1
   ```

3. Update `docker-compose.yml`:
   ```yaml
   environment:
     DEVICE: cuda
   deploy:
     resources:
       reservations:
         devices:
           - driver: nvidia
             count: 1
             capabilities: [gpu]
   ```

---

## Environment Variables Reference

| Variable               | Default        | Description                               |
|------------------------|----------------|-------------------------------------------|
| `APP_NAME`             | Face Match API | Application display name                  |
| `VERSION`              | 1.0.0          | Semantic version                          |
| `LOG_LEVEL`            | INFO           | DEBUG / INFO / WARNING / ERROR            |
| `LOG_FORMAT`           | json           | `json` or `text`                          |
| `HOST`                 | 0.0.0.0        | Bind address                              |
| `PORT`                 | 8000           | Bind port                                 |
| `MODEL_DIR`            | models         | Path to ONNX model directory              |
| `INSIGHTFACE_MODEL_NAME`| buffalo_sc    | InsightFace model pack name               |
| `ALLOW_MODEL_DOWNLOAD` | false          | Auto-download models if missing           |
| `DEVICE`               | cpu            | `cpu` or `cuda`                           |
| `THRESHOLD`            | 0.45           | Raw cosine similarity threshold           |
| `ALLOW_MULTIPLE_FACES` | false          | Accept images with multiple faces         |
| `CORS_ORIGINS`         | ["*"]          | Allowed CORS origins (JSON array string)  |
| `ENABLE_DOCS`          | true           | Expose `/docs` and `/redoc`               |

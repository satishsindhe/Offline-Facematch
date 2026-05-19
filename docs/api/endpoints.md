# API Reference

Base URL: `http://localhost:8000/api/v1`

Interactive documentation is available at:
- Swagger UI: `http://localhost:8000/docs`
- ReDoc: `http://localhost:8000/redoc`

---

## Endpoints

### GET `/api/v1/health`

Liveness probe. Returns `200 OK` when the service is running.

**Response `200 OK`**
```json
{
  "status": "ok",
  "service": "Face Match API"
}
```

---

### GET `/api/v1/version`

Returns service metadata including the active model, device, and threshold configuration.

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

| Field                | Type    | Description                                          |
|----------------------|---------|------------------------------------------------------|
| `version`            | string  | Semantic version of the running service              |
| `model`              | string  | InsightFace model pack name                          |
| `device`             | string  | Inference device (`cpu` or `cuda`)                   |
| `threshold`          | float   | Raw cosine similarity threshold (internal)           |
| `allow_multiple_faces` | bool  | Whether multi-face images are accepted               |

---

### POST `/api/v1/compare`

Compare two face images and return a similarity score with a match verdict.

**Request**

Content-Type: `multipart/form-data`

| Field    | Type | Required | Description                       |
|----------|------|----------|-----------------------------------|
| `image1` | file | Yes      | First face image (JPEG/PNG/WebP/BMP) |
| `image2` | file | Yes      | Second face image                 |

**Response `200 OK`**
```json
{
  "face_similarity_score": 87.3,
  "match_status": "Match",
  "latency_ms": 142.5
}
```

| Field                  | Type   | Description                                      |
|------------------------|--------|--------------------------------------------------|
| `face_similarity_score`| float  | Calibrated similarity score, range `[0.0, 100.0]`|
| `match_status`         | string | `"Match"`, `"Possible Match"`, or `"No Match"`   |
| `latency_ms`           | float  | End-to-end inference wall-clock time (ms)        |

**Match Status Thresholds**

| Score Range   | Status          |
|--------------|-----------------|
| ≥ 80 %       | Match           |
| 65 – 79 %    | Possible Match  |
| < 65 %       | No Match        |

---

## Error Responses

All errors follow FastAPI's standard error envelope:

```json
{
  "detail": "No face detected in image_1."
}
```

| HTTP Code | Cause                                                        |
|-----------|--------------------------------------------------------------|
| `400`     | Image could not be decoded (corrupted / unsupported format)  |
| `422`     | No face detected in one or both images                       |
| `422`     | Multiple faces detected and `ALLOW_MULTIPLE_FACES=false`     |
| `422`     | Missing required form field                                  |
| `503`     | Model not loaded (service still starting up)                 |

---

## Request Headers

| Header          | Description                                                        |
|-----------------|--------------------------------------------------------------------|
| `X-Request-ID`  | Optional. If provided, echoed back in the response. Auto-generated if absent. |

---

## cURL Examples

**Health check**
```bash
curl http://localhost:8000/api/v1/health
```

**Version info**
```bash
curl http://localhost:8000/api/v1/version
```

**Compare two faces**
```bash
curl -X POST http://localhost:8000/api/v1/compare \
  -F "image1=@/path/to/person_a.jpg" \
  -F "image2=@/path/to/person_b.jpg"
```

**With a custom request ID**
```bash
curl -X POST http://localhost:8000/api/v1/compare \
  -H "X-Request-ID: my-trace-id-001" \
  -F "image1=@face1.jpg" \
  -F "image2=@face2.jpg"
```

---

## Python Example

```python
import requests

with open("face1.jpg", "rb") as f1, open("face2.jpg", "rb") as f2:
    response = requests.post(
        "http://localhost:8000/api/v1/compare",
        files={"image1": f1, "image2": f2},
    )

data = response.json()
print(data["match_status"])          # "Match" / "Possible Match" / "No Match"
print(data["face_similarity_score"]) # e.g. 87.3
print(data["latency_ms"])            # e.g. 142.5
```

---

## Browser UI

The web interface is served at the root URL:

```
http://localhost:8000/
```

Upload two images using the form to get an instant comparison result without writing any code.

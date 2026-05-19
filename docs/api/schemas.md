# Schemas Reference

All request and response bodies are validated by Pydantic models defined in `app/schemas.py`.

---

## HealthResponse

```python
class HealthResponse(BaseModel):
    status:  Literal["ok"]
    service: str
```

**Example**
```json
{ "status": "ok", "service": "Face Match API" }
```

---

## VersionResponse

```python
class VersionResponse(BaseModel):
    version:              str
    model:                str
    device:               str
    threshold:            float   # [0.0, 1.0]
    allow_multiple_faces: bool
```

**Example**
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

## CompareResponse

```python
class CompareResponse(BaseModel):
    face_similarity_score: float   # [0.0, 100.0]
    match_status:          Literal["Match", "Possible Match", "No Match"]
    latency_ms:            float
```

**Example**
```json
{
  "face_similarity_score": 87.3,
  "match_status": "Match",
  "latency_ms": 142.5
}
```

### `face_similarity_score`

A sigmoid-calibrated score derived from the raw cosine similarity of the two face embeddings.

```
score = sigmoid(15 * (raw_cosine - 0.35)) * 100
```

| Value  | Meaning                        |
|--------|-------------------------------|
| 0–64   | Faces are different people     |
| 65–79  | Faces may be the same person   |
| 80–100 | Faces are likely the same person|

### `match_status`

Derived from `face_similarity_score`:

| Score         | Status           |
|--------------|------------------|
| ≥ 80          | `"Match"`        |
| 65 – 79       | `"Possible Match"`|
| < 65          | `"No Match"`     |

### `latency_ms`

Wall-clock inference time measured from just before face detection to just after the similarity calculation. Does not include network transfer time or image upload parsing.

---

## Error Schema (FastAPI default)

```json
{
  "detail": "string or list of validation errors"
}
```

For validation errors (HTTP 422), the `detail` field is a list:
```json
{
  "detail": [
    {
      "type": "missing",
      "loc": ["body", "image1"],
      "msg": "Field required",
      "input": null
    }
  ]
}
```

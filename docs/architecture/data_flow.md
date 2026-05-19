# Data Flow & Component Interactions

## Dependency Graph

```
main.py  (create_app)
   ├── config.py          (Settings singleton)
   ├── dependencies.py    (ModelLoader singleton + DI providers)
   │      └── services/model_loader.py
   ├── routes.py          (API router)
   │      ├── services/face_detector.py
   │      │      └── services/model_loader.py
   │      ├── services/matcher.py
   │      │      └── services/model_loader.py
   │      └── utils/image_utils.py
   └── schemas.py         (Pydantic I/O models)
```

---

## Startup Sequence

```
uvicorn starts
    │
    ▼
create_app() called
    │  registers middleware
    │  includes router
    │  mounts /static
    │
    ▼
lifespan() — startup phase
    │
    ▼
initialise_model()            ← dependencies.py
    │
    ▼
ModelLoader.get_instance()    ← services/model_loader.py
    │
    ▼
insightface.FaceAnalysis(
    name="buffalo_sc",
    root="models/",
    providers=["CPUExecutionProvider"]   # or CUDAExecutionProvider
)
    │
    ▼
model.prepare(ctx_id=0)       ← loads det_500m.onnx + w600k_mbf.onnx
    │
    ▼
Application ready — serving requests
```

---

## Embedding Pipeline

```
Raw image bytes  (multipart upload)
        │
        ▼
decode_upload_image()          image_utils.py
  - cv2.imdecode → BGR array
        │
        ▼
FaceDetector.get_embedding()   face_detector.py
  - _resize_to_range()         clamp longest side to [480, 1920]
  - _enhance_contrast()        CLAHE on LAB L-channel
  - model.get(bgr_img)         InsightFace inference
        │   returns list[Face]
        ▼
face selection policy
  ALLOW_MULTIPLE_FACES=False → reject if len > 1
  ALLOW_MULTIPLE_FACES=True  → pick highest det_score
        │
        ▼
face.embedding                 512-dim float32 vector
  L2-normalised by InsightFace
        │
        ▼
FaceMatcher.compare()          matcher.py
  - np.dot(e1, e2)             cosine similarity (vectors already unit-norm)
  - _sigmoid_score(raw)        calibrated score [0, 100]
  - threshold rules            "Match" / "Possible Match" / "No Match"
        │
        ▼
CompareResult(face_similarity_score, match_status)
```

---

## Similarity Calibration

The raw cosine similarity from buffalo_sc embeddings is not linearly distributed around the decision boundary. A sigmoid function re-maps the range to a human-readable 0–100 scale:

```
score = sigmoid(K * (raw_cosine - MID)) * 100
K   = 15    (steepness)
MID = 0.35  (genuine/impostor boundary for buffalo_sc)
```

Calibration reference points:

| Raw Cosine | Calibrated Score | Interpretation   |
|-----------|-----------------|------------------|
| 0.20      | ~5 %            | Clear impostor   |
| 0.35      | 50 %            | Decision boundary|
| 0.39      | ~65 %           | Possible Match   |
| 0.44      | ~80 %           | Match            |
| 0.65      | ~98 %           | Strong genuine   |

---

## Error Handling

| Scenario                          | HTTP Code | Detail                                  |
|-----------------------------------|-----------|-----------------------------------------|
| No face detected in image         | 422       | "No face detected in image_1/2"         |
| Multiple faces, policy=strict     | 422       | "Multiple faces detected..."            |
| Unsupported image format          | 400       | "Could not decode image_1/2"            |
| Image file too small / corrupted  | 400       | Decoding error                          |
| Model not loaded (startup failure)| 503       | Service Unavailable                     |

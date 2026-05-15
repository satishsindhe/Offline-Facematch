# 🧪 Offline Testing Guide - Face Match API

## Prerequisites
- ✅ Server running on `http://127.0.0.1:8000`
- ✅ Models downloaded (buffalo_sc)
- ✅ No internet connection required

---

## Method 1: Browser (Easiest) 🌐

### Swagger UI (Interactive Documentation)
1. Open your browser
2. Navigate to: **http://127.0.0.1:8000/docs**
3. Try each endpoint:

#### Test `/api/v1/health`
- Click on `GET /api/v1/health`
- Click **"Try it out"**
- Click **"Execute"**
- ✅ Should return `{"status": "ok", "service": "Face Match API"}`

#### Test `/api/v1/version`
- Click on `GET /api/v1/version`
- Click **"Try it out"**
- Click **"Execute"**
- ✅ Should show model info (buffalo_sc, cpu, threshold 0.45)

#### Test `/api/v1/compare` (with images)
- Click on `POST /api/v1/compare`
- Click **"Try it out"**
- Click **"Choose File"** for image1 → upload a photo with a face
- Click **"Choose File"** for image2 → upload another photo
- Click **"Execute"**
- ✅ Should return similarity score (0-100) and match result

---

## Method 2: PowerShell Commands 💻

### Health Check
```powershell
Invoke-RestMethod -Uri "http://127.0.0.1:8000/api/v1/health" | ConvertTo-Json
```

### Version Info
```powershell
Invoke-RestMethod -Uri "http://127.0.0.1:8000/api/v1/version" | ConvertTo-Json
```

### Compare Two Images
```powershell
# Using curl (if available)
curl -X POST "http://127.0.0.1:8000/api/v1/compare" `
  -F "image1=@path\to\face1.jpg" `
  -F "image2=@path\to\face2.jpg"

# Alternative using Invoke-WebRequest (native PowerShell)
$face1 = Get-Item "path\to\face1.jpg"
$face2 = Get-Item "path\to\face2.jpg"

$form = @{
    image1 = Get-Item -Path $face1.FullName
    image2 = Get-Item -Path $face2.FullName
}

Invoke-WebRequest -Uri "http://127.0.0.1:8000/api/v1/compare" `
    -Method Post `
    -Form $form `
    -ContentType "multipart/form-data"
```

---

## Method 3: Python Script 🐍

### Simple Test Script
```python
import httpx
from pathlib import Path

# Test health
response = httpx.get("http://127.0.0.1:8000/api/v1/health")
print("Health:", response.json())

# Test version
response = httpx.get("http://127.0.0.1:8000/api/v1/version")
print("Version:", response.json())

# Test compare (with your own images)
face1_path = "path/to/face1.jpg"
face2_path = "path/to/face2.jpg"

with open(face1_path, "rb") as f1, open(face2_path, "rb") as f2:
    files = {
        "image1": ("face1.jpg", f1, "image/jpeg"),
        "image2": ("face2.jpg", f2, "image/jpeg"),
    }
    response = httpx.post(
        "http://127.0.0.1:8000/api/v1/compare",
        files=files,
        timeout=30.0
    )
    print("Compare:", response.json())
```

---

## Method 4: Using Test Images 📸

### Download Sample Face Images (one-time setup)

Create a `test_images/` folder with sample faces:

```bash
# Create test directory
mkdir test_images
cd test_images
```

You can:
1. **Copy your own photos** with faces into `test_images/`
2. **Take webcam photos** (any face photo app)
3. **Use existing photos** from your device

### Test with Real Images
```powershell
# Navigate to project root
cd D:\DL_task\face_match_offline_model

# Test with two different face photos
curl -X POST "http://127.0.0.1:8000/api/v1/compare" `
  -F "image1=@test_images/person1.jpg" `
  -F "image2=@test_images/person2.jpg"
```

---

## Expected Responses 📊

### `/api/v1/health`
```json
{
  "status": "ok",
  "service": "Face Match API"
}
```

### `/api/v1/version`
```json
{
  "version": "1.0.0",
  "model": "buffalo_sc",
  "device": "cpu",
  "threshold": 0.45,
  "allow_multiple_faces": false
}
```

### `/api/v1/compare` (same person)
```json
{
  "match": true,
  "similarity": 87.45,
  "latency_ms": 234.12
}
```

### `/api/v1/compare` (different people)
```json
{
  "match": false,
  "similarity": 28.31,
  "latency_ms": 221.56
}
```

---

## Understanding Results 🎯

### Similarity Score
- **0-100 scale** (not 0-1)
- **0** = completely different faces
- **100** = identical faces
- **45+** = match (default threshold)

### Match Decision
- `true` → similarity ≥ 45%
- `false` → similarity < 45%

### Threshold Tuning
Edit `.env` to adjust:
```bash
THRESHOLD=0.45   # Default
# THRESHOLD=0.55 # Stricter (fewer false positives)
# THRESHOLD=0.35 # Looser (fewer false negatives)
```

---

## Error Responses 🚨

### No Face Detected (422)
```json
{
  "detail": "No face detected in image1"
}
```
**Solution:** Use a clearer photo with a visible face

### Invalid Image Format (415)
```json
{
  "detail": "Invalid content type for image1. Must be image/jpeg or image/png"
}
```
**Solution:** Convert image to JPEG or PNG

### Image Too Large (413)
```json
{
  "detail": "image1 exceeds maximum size of 10 MB"
}
```
**Solution:** Compress or resize the image

### Multiple Faces (422)
```json
{
  "detail": "Multiple faces detected in image1. Set ALLOW_MULTIPLE_FACES=true to auto-select."
}
```
**Solution:** 
- Crop to single face, OR
- Set `ALLOW_MULTIPLE_FACES=true` in `.env` (uses highest-confidence face)

---

## Running Tests 🧪

### Automated Test Suite
```bash
# Run all unit tests (no server needed)
pytest tests/ -v

# Run tests while server is running
pytest tests/ -v --tb=short
```

### Check Server Logs
Logs show every request with structured JSON:
```json
{
  "event": "compare",
  "match": true,
  "similarity": 87.45,
  "latency_ms": 234.12,
  "request_id": "abc-123-def"
}
```

---

## Pro Tips 💡

1. **First request is slower** (~1-2 seconds) due to ONNX JIT compilation. Subsequent requests are faster (~200-300ms).

2. **Same image comparison** should give ~99-100% similarity (perfect match).

3. **Test with varied conditions:**
   - Same person, different photos → should match
   - Different people → should not match
   - Same person with glasses/hat → usually still matches
   - Very different lighting/angle → similarity may drop

4. **Browser is easiest** for initial testing (Swagger UI at /docs).

5. **Python script is best** for automated testing or integration.

6. **Monitor server logs** to see request_id, latency, and match results.

---

## Troubleshooting 🔧

### Server not responding?
```powershell
# Check if server is running
Get-Process | Where-Object { $_.ProcessName -eq "python" }

# Check if port 8000 is in use
netstat -ano | findstr :8000
```

### Restart server:
```bash
# Stop (Ctrl+C in terminal)
# Start
uvicorn app.main:app --host 127.0.0.1 --port 8000
```

### Test server is accessible:
```powershell
Test-NetConnection -ComputerName 127.0.0.1 -Port 8000
```

---

## Quick Start Checklist ✅

- [ ] Server running (`uvicorn app.main:app`)
- [ ] Browser open to http://127.0.0.1:8000/docs
- [ ] Test photos ready (JPEG/PNG with visible faces)
- [ ] Test `/health` → should return "ok"
- [ ] Test `/version` → should show model info
- [ ] Test `/compare` with two face photos → should return similarity score
- [ ] Check logs for request details

**You're ready to test offline!** 🎉

---

## Need More Help?

- **API Documentation:** http://127.0.0.1:8000/docs
- **ReDoc:** http://127.0.0.1:8000/redoc
- **Check logs:** Watch terminal where uvicorn is running
- **Test suite:** Run `pytest tests/` to see all test examples

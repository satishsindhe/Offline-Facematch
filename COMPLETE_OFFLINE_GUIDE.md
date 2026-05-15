# 🔌 Complete Offline Testing Guide

## ✅ Proof: Your API is 100% Offline

**What "offline" means:**
- ❌ No internet connection needed
- ✅ All AI models stored locally in `models/` folder
- ✅ All processing happens on your CPU
- ✅ No external API calls or cloud services
- ✅ Server runs on localhost (127.0.0.1)

**You can verify this by:**
1. Disconnecting your internet/WiFi
2. Running the API server
3. Testing all endpoints
4. Everything still works! 🎉

---

## 🧪 How to Test Completely Offline

### **Step 1: Start the Server**

```bash
# Make sure you're in the project directory
cd D:\DL_task\face_match_offline_model

# Start server (no internet needed)
uvicorn app.main:app --reload
```

You'll see:
```
INFO: Uvicorn running on http://127.0.0.1:8000
model_validation_passed ✓
model_load_complete ✓
Application startup complete ✓
```

This proves models loaded from **local disk**, not internet!

---

### **Step 2: Test with Browser (Easiest)**

1. **Open browser** (works offline!)
2. Go to: **http://127.0.0.1:8000/docs**
3. Try the endpoints:

#### Test Health
- Click `GET /api/v1/health`
- Click "Try it out" → "Execute"
- ✅ Returns: `{"status": "ok", "service": "Face Match API"}`

#### Test Version
- Click `GET /api/v1/version`
- Click "Try it out" → "Execute"
- ✅ Shows: model info, device, threshold

#### Test Face Comparison
- Click `POST /api/v1/compare`
- Click "Try it out"
- Upload image1: Choose a photo with a face (from your computer)
- Upload image2: Choose another photo with a face
- Click "Execute"
- ✅ Returns: similarity score (0-100)

**Important:** Use **real photos** with actual faces. The AI model detects human faces, not drawings.

---

### **Step 3: Test with PowerShell**

```powershell
# Test health endpoint
Invoke-RestMethod http://127.0.0.1:8000/api/v1/health | ConvertTo-Json

# Test version
Invoke-RestMethod http://127.0.0.1:8000/api/v1/version | ConvertTo-Json

# Test compare (replace with your image paths)
curl -X POST http://127.0.0.1:8000/api/v1/compare `
  -F "image1=@C:\path\to\photo1.jpg" `
  -F "image2=@C:\path\to\photo2.jpg"
```

---

### **Step 4: Test with Python Script**

```python
import httpx

# All of this works WITHOUT internet!

# Test health
response = httpx.get("http://127.0.0.1:8000/api/v1/health")
print(response.json())
# Output: {'status': 'ok', 'service': 'Face Match API'}

# Test version
response = httpx.get("http://127.0.0.1:8000/api/v1/version")
print(response.json())
# Output: {'version': '1.0.0', 'model': 'buffalo_sc', ...}

# Test compare with your own photos
with open("photo1.jpg", "rb") as f1, open("photo2.jpg", "rb") as f2:
    files = {
        "image1": ("photo1.jpg", f1, "image/jpeg"),
        "image2": ("photo2.jpg", f2, "image/jpeg"),
    }
    response = httpx.post("http://127.0.0.1:8000/api/v1/compare", files=files)
    result = response.json()
    print(f"Match: {result['match']}")
    print(f"Similarity: {result['similarity']}%")
```

---

## 📸 Getting Test Photos

You need **real photos with faces** to test face comparison:

### Option 1: Use Your Own Photos
- Selfies from your phone
- Photos from your computer
- Any JPEG/PNG with a visible face

### Option 2: Take Test Photos
- Use your webcam to take 2 photos
- Or use your phone camera
- Transfer to `test_images/` folder

### Option 3: Use Sample Photos
```bash
# If you have sample photos, copy them:
mkdir test_images
copy C:\path\to\your\photos\*.jpg test_images\
```

---

## 🔍 What Makes This Offline?

### 1. **Models are Local**
```
D:\DL_task\face_match_offline_model\
└── models\
    └── models\
        └── buffalo_sc\
            ├── det_500m.onnx      ✓ Local file
            └── w600k_mbf.onnx     ✓ Local file
```

### 2. **Production-Safe Configuration**
In `.env` or default settings:
```bash
ALLOW_MODEL_DOWNLOAD=false  # Won't try to download
DEVICE=cpu                  # No GPU/cloud needed
```

### 3. **Server Logs Prove It**
Check your terminal - you'll see:
```json
{
  "event": "model_validation_passed",
  "model_dir": "models",
  "allow_download": false   ← No downloads!
}
```

### 4. **All Processing is Local**
- Face detection: Local ONNX model
- Face recognition: Local ONNX model
- Similarity calculation: Local Python/NumPy
- No API keys or cloud services needed

---

## 🧪 Complete Offline Test Checklist

**To prove it's 100% offline, do this:**

1. ☑️ **Start the server:**
   ```bash
   uvicorn app.main:app --reload
   ```

2. ☑️ **Disconnect internet/WiFi** (optional but proves offline capability)

3. ☑️ **Test health endpoint:**
   ```bash
   curl http://127.0.0.1:8000/api/v1/health
   ```
   ✅ Should return: `{"status": "ok", ...}`

4. ☑️ **Test version endpoint:**
   ```bash
   curl http://127.0.0.1:8000/api/v1/version
   ```
   ✅ Should return model info

5. ☑️ **Test face comparison in browser:**
   - Open: http://127.0.0.1:8000/docs
   - Upload 2 face photos
   - Get similarity score
   ✅ Should work instantly without internet!

6. ☑️ **Reconnect internet** (if you disconnected)

---

## 📊 Expected Results

### Health Check
```json
{
  "status": "ok",
  "service": "Face Match API"
}
```

### Version Check
```json
{
  "version": "1.0.0",
  "model": "buffalo_sc",
  "device": "cpu",
  "threshold": 0.45,
  "allow_multiple_faces": false
}
```

### Face Comparison (same person)
```json
{
  "match": true,
  "similarity": 87.35,
  "latency_ms": 245.12
}
```

### Face Comparison (different people)
```json
{
  "match": false,
  "similarity": 32.18,
  "latency_ms": 238.45
}
```

---

## ⚠️ Common Issues

### "No face detected"
- **Cause:** Image doesn't have a clear, visible face
- **Solution:** Use a real photo with a front-facing face
- **Note:** Drawings/synthetic images won't work - AI needs real faces

### "Multiple faces detected"
- **Cause:** Image has more than one face
- **Solution:** 
  - Crop to single face, OR
  - Set `ALLOW_MULTIPLE_FACES=true` in `.env`

### "Port already in use"
- **Cause:** Another server is using port 8000
- **Solution:**
  ```bash
  # Find process using port 8000
  netstat -ano | findstr :8000
  
  # Kill it (replace PID with actual process ID)
  Stop-Process -Id <PID> -Force
  
  # Restart server
  uvicorn app.main:app --reload
  ```

---

## 🎯 Quick Start for Offline Testing

**The absolute fastest way:**

1. ```bash
   uvicorn app.main:app --reload
   ```

2. Open browser: **http://127.0.0.1:8000/docs**

3. Click `POST /api/v1/compare` → Try it out

4. Upload 2 face photos from your computer

5. Click Execute

6. See similarity score! ✅

**That's it!** No internet needed, no configuration needed, just works! 🚀

---

## 💡 Pro Tips

1. **First request is slow** (~1-2 sec) due to ONNX warm-up. Subsequent requests are fast (~200-300ms).

2. **Use good quality photos:** 
   - Face should be clearly visible
   - At least 100x100 pixels
   - Good lighting
   - Front-facing preferred

3. **Test with same person:**
   - Use 2 different photos of yourself
   - Should get 70-95% similarity (match)

4. **Test with different people:**
   - Use photos of 2 different people
   - Should get 20-40% similarity (no match)

5. **Monitor logs:**
   - Watch the terminal where server is running
   - See each request's similarity score
   - Verify `allow_download: false` appears in logs

6. **Internet is optional:**
   - You can literally unplug ethernet/disable WiFi
   - Server will still work perfectly
   - All models are already downloaded

---

## 🔐 Production Deployment

Your API is **production-safe** by default:

- ✅ Models validated before startup
- ✅ Won't auto-download if models missing
- ✅ Fails fast with clear error messages
- ✅ 100% deterministic (no network variability)
- ✅ Works in restricted/airgapped environments

Just deploy with:
```bash
# Copy models/ folder to production server
# Start server
uvicorn app.main:app --host 0.0.0.0 --port 8000 --workers 2
```

No internet needed on production server! 🎉

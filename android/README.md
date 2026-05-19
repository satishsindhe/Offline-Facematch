# Face Match — Android

A fully **offline** Android application that compares two face images using on-device ML — no server, no internet, no cloud.

- **Face detection** — ML Kit Face Detection (bundled, on-device)
- **Face alignment** — 5-point Umeyama similarity transform (InsightFace standard)
- **Face recognition** — `w600k_mbf.onnx` (MobileFaceNet / ArcFace) via ONNX Runtime for Android
- **Live camera mode** — real-time face capture with CameraX

Embeddings produced on-device are directly comparable to those from the Python backend, so scores are consistent across both platforms.

---

## Table of Contents

1. [Tech Stack](#tech-stack)
2. [Project Structure](#project-structure)
3. [Prerequisites](#prerequisites)
4. [Setup](#setup)
5. [Model File](#model-file)
6. [Building & Running](#building--running)
7. [App Architecture](#app-architecture)
8. [Similarity Scoring](#similarity-scoring)
9. [Permissions](#permissions)
10. [Troubleshooting](#troubleshooting)

---

## Tech Stack

| Component          | Library / API                          | Version  |
|--------------------|----------------------------------------|----------|
| Language           | Kotlin                                 | 1.9+     |
| Min SDK            | Android 10 (API 29)                    |          |
| Target SDK         | Android 14 (API 34)                    |          |
| Camera             | CameraX (camera-core, camera2, view)   | 1.3.1    |
| Face detection     | ML Kit Face Detection (bundled)        | 16.1.6   |
| Face recognition   | ONNX Runtime Android                   | 1.17.3   |
| UI binding         | View Binding                           |          |
| Async              | Kotlin Coroutines                      | 1.7.3    |
| Lifecycle          | AndroidX Lifecycle KTX                 | 2.7.0    |

---

## Project Structure

```
android/
├── app/
│   ├── build.gradle.kts              # App-level build config & dependencies
│   ├── proguard-rules.pro            # ProGuard / R8 keep rules
│   └── src/main/
│       ├── AndroidManifest.xml       # Permissions, activity declaration, ML Kit metadata
│       ├── assets/
│       │   └── w600k_mbf.onnx        # MobileFaceNet ArcFace model (must be copied here)
│       ├── java/com/digilocker/facematch/
│       │   ├── MainActivity.kt           # Entry point — camera, gallery, UI orchestration
│       │   ├── FaceDetectionHelper.kt    # ML Kit face detection → DetectedFace + landmarks
│       │   ├── FaceAlignmentHelper.kt    # Umeyama 5-point similarity transform → 112×112 crop
│       │   ├── FaceEmbeddingHelper.kt    # ONNX Runtime inference → 512-d L2-normalised embedding
│       │   ├── FaceMatcherHelper.kt      # Cosine similarity + sigmoid calibration → score & verdict
│       │   ├── FaceFrameAnalyzer.kt      # CameraX ImageAnalysis use-case (live preview)
│       │   ├── FaceOverlayView.kt        # Canvas overlay — draws bounding box on live preview
│       │   └── TouchImageView.kt         # Pinch-to-zoom image view for captured photos
│       └── res/
│           ├── layout/               # XML layout files
│           ├── drawable/             # Icons and shape drawables
│           └── values/               # Strings, colors, themes
├── build.gradle.kts                  # Project-level Gradle config
├── settings.gradle.kts               # Module includes (rootProject.name = DigilockerFaceMatch)
├── gradle.properties                 # JVM args, AndroidX flag
├── gradlew / gradlew.bat             # Gradle wrapper scripts
└── gradle/wrapper/
    └── gradle-wrapper.properties
```

---

## Prerequisites

| Requirement              | Minimum             | Notes                                         |
|--------------------------|---------------------|-----------------------------------------------|
| Android Studio           | Hedgehog (2023.1.1) | Flamingo or later recommended                 |
| JDK                      | 17                  | Bundled with Android Studio                   |
| Android SDK              | API 34              | Install via SDK Manager                       |
| Gradle                   | 8.x                 | Managed by the wrapper — no manual install    |
| Device / Emulator        | Android 10 (API 29) | Physical device recommended for camera tests  |

---

## Setup

### 1. Clone the repository

```bash
git clone <repo-url>
cd face-match-offline-model/android
```

### 2. Copy the ONNX model into assets

The `w600k_mbf.onnx` model must be present in the assets folder before building:

```
android/app/src/main/assets/w600k_mbf.onnx
```

Copy it from the repo's shared models directory:

```bash
# Windows (PowerShell)
Copy-Item ..\models\buffalo_sc\w600k_mbf.onnx app\src\main\assets\

# Linux / macOS
cp ../models/buffalo_sc/w600k_mbf.onnx app/src/main/assets/
```

> If `models/buffalo_sc/w600k_mbf.onnx` doesn't exist yet, run  
> `python scripts/download_models.py` from the repo root first.

### 3. Open in Android Studio

1. Launch Android Studio.
2. **File → Open** — select the `android/` folder.
3. Let Gradle sync complete.

### 4. Sync and build

Android Studio syncs automatically. To trigger manually:

```
File → Sync Project with Gradle Files
```

---

## Model File

| File             | Location in project                          | Size   | Purpose                          |
|------------------|----------------------------------------------|--------|----------------------------------|
| `w600k_mbf.onnx` | `app/src/main/assets/w600k_mbf.onnx`         | ~17 MB | 512-d face embedding (MobileFaceNet / ArcFace) |

**Input:** `float32[1, 3, 112, 112]` — RGB image, normalised as `(pixel − 127.5) / 128.0`  
**Output:** `float32[1, 512]` — raw embedding (L2-normalised in `FaceEmbeddingHelper`)

The model is bundled inside the APK — no download is needed at runtime.

---

## Building & Running

### Run on a device / emulator

1. Connect a device with USB debugging enabled, or launch an emulator (API ≥ 29).
2. In Android Studio, select your target and click **Run ▶**.

### Build a debug APK from the command line

```bash
# From the android/ directory
./gradlew assembleDebug
# Output: app/build/outputs/apk/debug/app-debug.apk
```

### Build a release APK

```bash
./gradlew assembleRelease
```

> For a signed release build, configure `signingConfigs` in `app/build.gradle.kts`.

---

## App Architecture

### Inference Pipeline

```
Camera frame / Gallery image
        │
        ▼
FaceDetectionHelper          (ML Kit — on-device, bundled)
  → DetectedFace { landmarks[10], boundingBox, hasFullSet }
        │
        ▼
FaceAlignmentHelper          (Umeyama 5-point similarity transform)
  → 112×112 aligned face Bitmap
        │
        ▼
FaceEmbeddingHelper          (ONNX Runtime CPU — w600k_mbf.onnx)
  → FloatArray[512]  (L2-normalised)
        │
        ▼
FaceMatcherHelper            (cosine + sigmoid calibration)
  → MatchResult { score: Float, status: MatchStatus }
```

### Key Classes

| Class                  | Responsibility                                                                 |
|------------------------|--------------------------------------------------------------------------------|
| `MainActivity`         | Orchestrates camera, gallery picker, and result display                        |
| `FaceDetectionHelper`  | Wraps ML Kit as a Kotlin `suspend` function; returns 5 landmark points         |
| `FaceAlignmentHelper`  | Crops face region with margin, then applies Umeyama transform to 112×112       |
| `FaceEmbeddingHelper`  | Loads ONNX model from assets; runs inference; returns L2-normalised embedding  |
| `FaceMatcherHelper`    | Computes cosine similarity; applies sigmoid calibration; returns score + tier  |
| `FaceFrameAnalyzer`    | CameraX `ImageAnalysis.Analyzer` — processes live preview frames               |
| `FaceOverlayView`      | Custom `View` — draws bounding box overlay on the camera preview               |
| `TouchImageView`       | Pinch-to-zoom `ImageView` for reviewing captured or gallery images             |

---

## Similarity Scoring

The scoring formula matches the Python backend exactly, ensuring consistent results:

```
score = sigmoid(K × (rawCosine − MID)) × 100
K   = 15      (steepness)
MID = 0.35    (genuine/impostor boundary for buffalo_sc / MobileFaceNet)
```

| Score      | Status           | Meaning                         |
|------------|------------------|---------------------------------|
| ≥ 80 %     | Match            | Faces are likely the same person|
| 65 – 79 %  | Possible Match   | Faces may be the same person    |
| < 65 %     | No Match         | Faces are different people      |

---

## Permissions

| Permission               | Required | Purpose                              |
|--------------------------|----------|--------------------------------------|
| `android.permission.CAMERA` | Runtime  | Live face capture via CameraX     |

Gallery access uses the `ActivityResultContracts.GetContent` API — no extra storage permission is required on API 29+.

---

## Troubleshooting

| Symptom | Cause / Fix |
|---------|-------------|
| **Build error: asset not found** | `w600k_mbf.onnx` is missing from `assets/`. Copy it from `models/buffalo_sc/`. |
| **`IllegalArgumentException: Model not found in assets`** | Same as above — model file not bundled. |
| **No face detected on a clear photo** | ML Kit needs a front-facing face ≥ ~80 px. Ensure good lighting and a clear angle. |
| **Camera permission denied** | Grant camera permission in device Settings → Apps → DigilockerFaceMatch → Permissions. |
| **Gradle sync fails** | Check JDK 17 is configured: **File → Project Structure → SDK Location → Gradle JDK**. |
| **Emulator camera not working** | Use a physical device for camera tests; emulator webcam passthrough can be unreliable. |
| **Very low scores on the same person** | Ensure `FaceAlignmentHelper` crop is applied before embedding — raw unaligned images produce degraded embeddings. |

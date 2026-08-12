# Offline face-match Android migration

## Architecture

The React Native application remains the only Android application and launcher.
The migrated implementation lives in the reusable Android library module
`android/face-match`; it does not define an Activity or application ID.

- `FaceMatchModule` exposes promise-based offline image APIs.
- `FaceCameraView` embeds CameraX preview, guidance, liveness, and capture.
- `FaceMatchPackage` registers both with React Native.
- `src/faceMatch` is the typed React Native SDK facade.
- ML Kit face detection and ONNX Runtime execute locally. The face-embedding
  model is packaged at `assets/w600k_mbf.onnx`; the passive anti-spoof model is
  packaged at `assets/anti_spoof_minifasnet_v2.onnx`.
- Passive MiniFASNetV2 runs immediately after face detection. Only a REAL
  result can advance the active clockwise-circle-then-blink state machine. The
  exact captured selfie is checked again before embedding or face matching.

The bridge is deliberately a standard `ReactPackage`/Native Module and View
Manager. RN 0.79.6's New Architecture interop keeps it callable with Fabric and
`newArchEnabled=true`, while it also remains reusable in old-architecture hosts.

## Migration map

| Standalone Android file | React Native destination / outcome |
| --- | --- |
| `android/settings.gradle.kts` | Module include merged into RN `android/settings.gradle`; RN plugin management retained |
| `android/build.gradle.kts` | Not copied; RN 0.79.6 AGP/Kotlin/SDK versions retained |
| `android/gradle.properties` | Not copied; RN architecture/Hermes properties retained |
| `android/app/build.gradle.kts` | Dependencies/settings converted to `android/face-match/build.gradle`; host adds `implementation project(':face-match')` |
| `android/app/proguard-rules.pro` | Migrated to `android/face-match/consumer-rules.pro` and host ProGuard rules |
| `android/app/src/main/AndroidManifest.xml` | Camera declarations and ML Kit metadata moved to the library manifest; standalone launcher Activity removed from the design |
| `FaceAlignmentHelper.kt` | `android/face-match/src/main/java/com/facematch/sdk/FaceAlignmentHelper.kt` |
| `FaceDetectionHelper.kt` | `android/face-match/src/main/java/com/facematch/sdk/FaceDetectionHelper.kt` |
| `FaceEmbeddingHelper.kt` | `android/face-match/src/main/java/com/facematch/sdk/FaceEmbeddingHelper.kt` |
| `FaceMatcherHelper.kt` | `android/face-match/src/main/java/com/facematch/sdk/FaceMatcherHelper.kt` |
| `FaceFrameAnalyzer.kt` | Same SDK path, extended with eye probabilities, positioning, and pose output |
| `FaceOverlayView.kt` | Same SDK path, hosted inside the RN camera view |
| `MainActivity.kt` | Decomposed into `FaceMatchModule`, `FaceCameraView`, `FaceCameraViewManager`, and `FaceMatchPackage`; not copied as an Activity |
| `TouchImageView.kt` | Standalone UI not copied; local URI/image operations are exposed through the bridge and RN owns presentation |
| `activity_main.xml` | Replaced by the React Native example screen in `App.tsx` |
| standalone strings/colors/themes/drawables/icons | RN styles/UI replace screen resources; the RN launcher icons/theme remain authoritative |
| `assets/w600k_mbf.onnx` | `android/face-match/src/main/assets/w600k_mbf.onnx` (SHA-256 `9CC6E4A75F0E2BF0B1AED94578F144D15175F357BDC05E815E5C4A02B319EB4F`) |
| official `2.7_80x80_MiniFASNetV2.pth` | `android/face-match/src/main/assets/anti_spoof_minifasnet_v2.onnx` and the iOS app resource `ios/FaceMatchApp/Models/anti_spoof_minifasnet_v2.onnx` (SHA-256 `D77BC027F08784DB3C20CBF52F4B21485E12854F361BAB929763EA3E3AD47588`) |
| standalone Gradle wrapper, `local.properties`, caches, logs, build outputs | Not migrated; host/project-local generated configuration remains authoritative |

## React Native API

```ts
import {FaceMatch} from './src/faceMatch';

const reference = await FaceMatch.pickImage();
const selfie = await FaceMatch.pickImage();
const detection = await FaceMatch.detectFaces(reference!);
const embedding = await FaceMatch.generateEmbedding(reference!);
const result = await FaceMatch.compareFaces(reference!, selfie!);
const stricterResult = await FaceMatch.compareFaces(reference!, selfie!, {
  antiSpoofThreshold: 0.9,
});
const sameEmbeddings = await FaceMatch.compareEmbeddings(
  embedding.embedding,
  embedding.embedding,
);
```

`FaceCamera` exposes `startCamera`, `stopCamera`, `startLiveness`, and `capture`
through its ref. It emits `onFaceState`, `onLiveness`, `onCapture`, `onError`,
and `onCameraState`. The default liveness order is a slow clockwise head circle
followed by a blink;
call `startLiveness(actions)` to provide a different subset/order.

`FaceCamera` accepts `antiSpoofThreshold` in the inclusive range `0..1`; the
default is `0.80`. Out-of-range values are clamped and non-finite values fall
back to the default. `onFaceState` reports `antiSpoofStatus`,
`antiSpoofRealScore`, and `antiSpoofThreshold`. A SPOOF result emits
`E_ANTI_SPOOF`; an initialization/inference failure emits
`E_ANTI_SPOOF_MODEL`. Both cases fail closed and reset active-liveness progress.
If ML Kit detects more than one face, passive inference and active liveness are
both blocked, progress resets, and the native overlay shows a red
`FACES DETECTED — ONLY ONE ALLOWED` warning. `onFaceState` exposes `faceCount`
and `hasMultipleFaces`; final live-selfie extraction also fails closed with
`E_MULTIPLE_FACES`.

Each action begins from a neutral face-forward frame and completes on the first
clear matching pose. The circle is completed through paced top, right, bottom,
left, top, and center checkpoints. Blink uses an open-closed-open transition so
a natural short blink is recognized without repeated attempts. Set
`autoCaptureOnLiveness` to capture automatically as soon as the final blink has
reopened; capture remains blocked until liveness completes when
`requireLiveness` is true. Captures are stored in the app cache and returned as
a local `file://` URI with their already-generated 512-value embedding.

## Reusing the module in another RN Android host

1. Copy `android/face-match` into the host's existing `android/` directory.
2. Add `include ':face-match'` in `android/settings.gradle`.
3. Add `implementation project(':face-match')` in `android/app/build.gradle`.
4. Add `FaceMatchPackage()` to `PackageList(...).packages` in the host
   `MainApplication`.
5. Copy `src/faceMatch` (or publish it with the Android library as an npm
   package) and request `PermissionsAndroid.PERMISSIONS.CAMERA` before starting
   the camera.

Manifest permissions, the model asset, native ONNX libraries, and consumer
ProGuard rules merge from the library automatically.

## MiniFASNetV2 model provenance and conversion

The passive model is converted from MiniVision's official
`resources/anti_spoof_models/2.7_80x80_MiniFASNetV2.pth` checkpoint (SHA-256
`A5EB02E1843F19B5386B953CC4C9F011C3F985D0EE2BB9819EEA9A142099BEC0`) in
`minivision-ai/Silent-Face-Anti-Spoofing`. The conversion preserves the
official 2.7x face crop, 80x80 raw BGR tensor, and three-class output contract;
class index 1 is REAL.

To reproduce the checked-in ONNX file:

```powershell
python scripts/convert_minifasnet_v2_to_onnx.py `
  --upstream-dir path/to/Silent-Face-Anti-Spoofing `
  --output android/face-match/src/main/assets/anti_spoof_minifasnet_v2.onnx
```

The iOS host currently has no native face-match bridge or ONNX Runtime
implementation. Its model is included in the Xcode Resources build phase so a
future native iOS SDK implementation can load the same offline asset; runtime
anti-spoof integration in this repository is Android-only.

## Secure release signing

Production release builds read signing credentials from environment variables;
no signing secret is stored in the repository:

- `FACEMATCH_RELEASE_STORE_FILE`
- `FACEMATCH_RELEASE_STORE_PASSWORD`
- `FACEMATCH_RELEASE_KEY_ALIAS`
- `FACEMATCH_RELEASE_KEY_PASSWORD`

Without all four values, release packaging fails closed. For local device
testing only, pass `-PallowTestReleaseSigning=true` to explicitly opt in to the
public Android debug key. Never distribute that test-signed artifact.

## Build validation

The machine-local Android SDK/JDK paths are intentionally not committed. A
representative PowerShell validation command is:

```powershell
$env:JAVA_HOME='C:\path\to\jdk-17'
$env:ANDROID_HOME='C:\path\to\Android\Sdk'
.\gradlew.bat :app:assembleDebug -PreactNativeArchitectures=arm64-v8a
```

The RN New Architecture application CMake file explicitly links `c++_shared`.
This fixes Windows NDK installations whose toolchain probe omits the C++ runtime
from the generated `appmodules` link command.

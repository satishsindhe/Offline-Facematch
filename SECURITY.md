# Android security and privacy

This application processes face images and embeddings entirely on the device.
The Android release configuration is intentionally network-incapable and applies
the following controls:

- only `CAMERA` and `HIDE_OVERLAY_WINDOWS` are requested;
- cleartext traffic is disabled and release builds have no internet permission;
- application backup and device-transfer extraction are disabled;
- screenshots, screen recording, recent-task thumbnails, and untrusted overlay
  touches are blocked while the biometric activity is visible;
- imported image URIs receive only a transient read grant;
- captured selfies live only in app-private cache, are deleted after a successful
  comparison, and stale captures are removed at the next cold start;
- image URIs, byte counts, dimensions, and decoded pixel counts are bounded before
  native face processing;
- release logs do not expose anti-spoof scores or exception traces;
- R8 code shrinking and resource shrinking are enabled for release builds; and
- production releases fail to package unless an explicit signing identity is
  configured.

## Production signing

Do not distribute an APK built with `-PallowTestReleaseSigning=true`. That switch
exists only for local device testing. Supply the production keystore outside the
repository through these environment variables:

- `FACEMATCH_RELEASE_STORE_FILE`
- `FACEMATCH_RELEASE_STORE_PASSWORD`
- `FACEMATCH_RELEASE_KEY_ALIAS`
- `FACEMATCH_RELEASE_KEY_PASSWORD`

Protect the keystore and passwords in the release CI secret store, enable Play App
Signing when distributing through Google Play, and retain the same signing identity
for every upgrade.

## Security boundary

No mobile application can guarantee safety on a rooted, instrumented, or otherwise
compromised device. APK signing protects the installed package from undetected
modification, but an attacker who re-signs and redistributes a modified APK can also
change its code and bundled models. Device integrity or server-backed attestation is
outside this fully offline SDK's security boundary.

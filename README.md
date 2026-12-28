# DuckHunt

Antisurveillance proximity alert application for Android (Red Team / privacy-conscious operators).

DuckHunt queries OpenStreetMap (`man_made=surveillance`) via the Overpass API and provides a live compass direction indicator, tiered proximity alerts, and a local encounter log for nearby surveillance cameras and ALPRs.

## Features

- **Live compass & distance tracker**: Points toward the nearest mapped surveillance device using hardware-fused device orientation (`TYPE_ROTATION_VECTOR` with accelerometer/magnetometer fallback).
- **Tiered proximity alerts**: Configurable Outer, Warning, and Critical alert thresholds (in feet) with hysteresis to avoid boundary spam.
- **Background scanning**: Runs as an Android location foreground service with an ongoing status notification, quick map link (via [Sunders](https://sunders.uber.space/)), and quick stop control.
- **Local encounter log**: Logs critical-range encounters locally on-device with timestamps, coordinates, and OpenStreetMap tags. Cloud backup (`android:allowBackup`) is disabled so operational encounter history stays strictly on-device.

## Install & Update with Obtainium

1. Open **[Obtainium](https://github.com/ImranR98/Obtainium)** and tap **Add App**.
2. Paste the repository URL:
   ```
   https://github.com/korekim/duckhunt
   ```
3. Tap **Add** — Obtainium will automatically track GitHub Releases and download signed `duckhunt-v*.apk` releases.

> Requires Android 10 (API 29) or higher.

## Building from Source

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
```

To build a signed release APK locally, provide signing credentials via environment variables (`DUCKHUNT_KEYSTORE_PATH`, `DUCKHUNT_KEYSTORE_PASSWORD`, `DUCKHUNT_KEY_ALIAS`, `DUCKHUNT_KEY_PASSWORD`) or a gitignored `keystore.properties` file, then run:

```bash
./gradlew assembleRelease
```

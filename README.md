# DuckHunt

Antisurveillance proximity alert application for Android (Red Team / privacy-conscious operators), plus an optional stdio MCP server.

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

## DuckHunt MCP Server

The repository includes a zero-dependency Python 3 Model Context Protocol (`stdio` JSON-RPC 2.0) server at [`mcp/duckhunt_mcp.py`](mcp/duckhunt_mcp.py).

### Tools
- `query_surveillance_nearby` — Query OpenStreetMap Overpass API for mapped surveillance devices near `(lat, lon)` sorted by distance.
- `calculate_distance_and_bearing` — Compute haversine distance, compass bearing, cardinal direction, and DuckHunt alert tier between two coordinates.
- `build_sunders_map_url` — Build a Sunders surveillance map URL and Overpass QL query for a coordinate and radius.
- `parse_encounter_log` — Parse and summarize exported DuckHunt encounter logs (both JSON and legacy pipe-delimited formats).

### Resource
- `duckhunt://config/defaults` — Default alert thresholds, Overpass endpoint, and app metadata.

### MCP Client Configuration
```json
{
  "mcpServers": {
    "duckhunt": {
      "command": "python3",
      "args": ["/path/to/duckhunt/mcp/duckhunt_mcp.py"]
    }
  }
}
```

## Building from Source

```bash
./gradlew testDebugUnitTest
python3 -m unittest discover -s mcp -v
./gradlew assembleDebug
```

To build a signed release APK locally, provide signing credentials via environment variables (`DUCKHUNT_KEYSTORE_PATH`, `DUCKHUNT_KEYSTORE_PASSWORD`, `DUCKHUNT_KEY_ALIAS`, `DUCKHUNT_KEY_PASSWORD`) or a gitignored `keystore.properties` file, then run:

```bash
./gradlew assembleRelease
```

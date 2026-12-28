#!/usr/bin/env python3
"""DuckHunt MCP Server (Model Context Protocol over stdio, JSON-RPC 2.0).

Zero third-party dependencies — runs with Python 3.9+ standard library.
Provides tools for querying OpenStreetMap surveillance nodes via Overpass API,
computing distance/bearing/alert tiers, building Sunders map links, and parsing
DuckHunt encounter logs.
"""

from __future__ import annotations

import json
import math
import sys
import urllib.error
import urllib.parse
import urllib.request
from typing import Any

SERVER_NAME = "duckhunt-mcp"
SERVER_VERSION = "1.1.1"
PROTOCOL_VERSION = "2024-11-05"

EARTH_RADIUS_METERS = 6_371_000.0
METERS_PER_DEGREE_LAT = 111_320.0
FEET_PER_METER = 3.28084

DEFAULT_ALERT_OUTER_FT = 1000
DEFAULT_ALERT_WARNING_FT = 300
DEFAULT_ALERT_CRITICAL_FT = 150
OVERPASS_ENDPOINT = "https://overpass-api.de/api/interpreter"
USER_AGENT = f"DuckHunt-MCP/{SERVER_VERSION} (https://github.com/korekim/duckhunt)"


def normalize_degrees(deg: float) -> float:
    if not math.isfinite(deg):
        return 0.0
    return ((deg % 360.0) + 360.0) % 360.0


def haversine_meters(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    d_lat = math.radians(lat2 - lat1)
    d_lon = math.radians(lon2 - lon1)
    a = (
        math.sin(d_lat / 2.0) ** 2
        + math.cos(math.radians(lat1))
        * math.cos(math.radians(lat2))
        * math.sin(d_lon / 2.0) ** 2
    )
    a = max(0.0, min(1.0, a))
    return EARTH_RADIUS_METERS * 2.0 * math.atan2(math.sqrt(a), math.sqrt(1.0 - a))


def bearing_degrees(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    d_lon = math.radians(lon2 - lon1)
    r_lat1 = math.radians(lat1)
    r_lat2 = math.radians(lat2)
    x = math.cos(r_lat2) * math.sin(d_lon)
    y = math.cos(r_lat1) * math.sin(r_lat2) - math.sin(r_lat1) * math.cos(r_lat2) * math.cos(d_lon)
    return normalize_degrees(math.degrees(math.atan2(x, y)))


def bearing_to_cardinal(deg: float) -> str:
    dirs = ["N", "NE", "E", "SE", "S", "SW", "W", "NW"]
    normalized = normalize_degrees(deg)
    return dirs[int((normalized + 22.5) / 45.0) % 8]


def bounding_box(lat: float, lon: float, radius_meters: float) -> dict[str, float]:
    safe_radius = max(1.0, min(10_000.0, float(radius_meters)))
    lat_delta = safe_radius / METERS_PER_DEGREE_LAT
    cos_lat = max(0.1, abs(math.cos(math.radians(lat))))
    lon_delta = lat_delta / cos_lat
    return {
        "south": max(-90.0, min(90.0, lat - lat_delta)),
        "west": max(-180.0, min(180.0, lon - lon_delta)),
        "north": max(-90.0, min(90.0, lat + lat_delta)),
        "east": max(-180.0, min(180.0, lon + lon_delta)),
    }


def classify_alert_tier(
    distance_ft: float,
    outer_ft: float = DEFAULT_ALERT_OUTER_FT,
    warning_ft: float = DEFAULT_ALERT_WARNING_FT,
    critical_ft: float = DEFAULT_ALERT_CRITICAL_FT,
) -> str:
    if distance_ft <= critical_ft:
        return "CRITICAL"
    if distance_ft <= warning_ft:
        return "WARNING"
    if distance_ft <= outer_ft:
        return "OUTER"
    return "NONE"


def build_overpass_query(lat: float, lon: float, radius_meters: float) -> tuple[str, dict[str, float]]:
    bbox = bounding_box(lat, lon, radius_meters)
    query = (
        f"[out:json][timeout:25];"
        f'nwr["man_made"="surveillance"]'
        f'({bbox["south"]:.6f},{bbox["west"]:.6f},{bbox["north"]:.6f},{bbox["east"]:.6f});'
        f"out center tags;"
    )
    return query, bbox


def parse_overpass_elements(
    data: dict[str, Any], origin_lat: float, origin_lon: float
) -> list[dict[str, Any]]:
    elements = data.get("elements")
    if not isinstance(elements, list):
        return []

    results: list[dict[str, Any]] = []
    for el in elements:
        if not isinstance(el, dict):
            continue
        el_id = el.get("id")
        if el_id is None:
            continue
        lat = el.get("lat")
        lon = el.get("lon")
        if lat is None or lon is None:
            center = el.get("center")
            if isinstance(center, dict):
                lat = center.get("lat")
                lon = center.get("lon")
        if not isinstance(lat, (int, float)) or not isinstance(lon, (int, float)):
            continue

        osm_type = str(el.get("type") or "node")
        tags = el.get("tags") if isinstance(el.get("tags"), dict) else {}
        surv_type = (
            str(tags.get("surveillance:type") or "").strip()
            or str(tags.get("surveillance") or "").strip()
            or "unknown type"
        )
        manufacturer = str(tags.get("manufacturer") or "").strip() or "unknown manufacturer"

        dist_m = haversine_meters(origin_lat, origin_lon, float(lat), float(lon))
        dist_ft = dist_m * FEET_PER_METER
        brg = bearing_degrees(origin_lat, origin_lon, float(lat), float(lon))

        results.append(
            {
                "uid": f"{osm_type}:{el_id}",
                "id": el_id,
                "label": f"{manufacturer} {surv_type}",
                "lat": float(lat),
                "lon": float(lon),
                "distance_meters": round(dist_m, 2),
                "distance_feet": round(dist_ft, 1),
                "bearing_degrees": round(brg, 1),
                "cardinal": bearing_to_cardinal(brg),
                "alert_tier": classify_alert_tier(dist_ft),
                "tags": {str(k): str(v) for k, v in tags.items() if v is not None},
                "sunders_url": f"https://sunders.uber.space/?zoom=17&lat={float(lat):.6f}&lon={float(lon):.6f}",
            }
        )

    results.sort(key=lambda item: item["distance_meters"])
    return results


def parse_encounter_log(raw: str) -> dict[str, Any]:
    entries: list[dict[str, Any]] = []
    stripped = raw.strip()
    if stripped.startswith("["):
        parsed = json.loads(stripped)
        if isinstance(parsed, list):
            for item in parsed:
                if isinstance(item, dict) and "lat" in item and "lon" in item:
                    entries.append(
                        {
                            "timestamp": str(item.get("timestamp", "")),
                            "label": str(item.get("label", "unknown")),
                            "lat": float(item["lat"]),
                            "lon": float(item["lon"]),
                            "tags": str(item.get("tags", "")),
                        }
                    )
    else:
        for line in raw.splitlines():
            line = line.strip()
            if not line:
                continue
            parts = line.split("|", 4)
            if len(parts) < 4:
                continue
            try:
                lat = float(parts[2])
                lon = float(parts[3])
            except ValueError:
                continue
            tags_raw = parts[4] if len(parts) >= 5 else ""
            tags_norm = "\n".join(t.strip() for t in tags_raw.split("~") if t.strip())
            entries.append(
                {
                    "timestamp": parts[0],
                    "label": parts[1],
                    "lat": lat,
                    "lon": lon,
                    "tags": tags_norm,
                }
            )

    label_counts: dict[str, int] = {}
    for e in entries:
        label_counts[e["label"]] = label_counts.get(e["label"], 0) + 1

    return {
        "total_encounters": len(entries),
        "counts_by_label": label_counts,
        "entries": entries,
    }


TOOLS: list[dict[str, Any]] = [
    {
        "name": "query_surveillance_nearby",
        "description": (
            "Query OpenStreetMap Overpass API for nearby mapped surveillance devices "
            "(cameras, ALPRs, etc.) around a latitude/longitude and return them sorted by distance."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "lat": {"type": "number", "description": "Latitude in decimal degrees (-90 to 90)"},
                "lon": {"type": "number", "description": "Longitude in decimal degrees (-180 to 180)"},
                "radius_meters": {
                    "type": "number",
                    "description": "Search radius in meters (default 1000, max 10000)",
                    "default": 1000,
                },
                "limit": {
                    "type": "integer",
                    "description": "Maximum number of nearest devices to return (default 20)",
                    "default": 20,
                },
            },
            "required": ["lat", "lon"],
        },
    },
    {
        "name": "calculate_distance_and_bearing",
        "description": (
            "Calculate haversine distance (meters & feet), initial compass bearing, cardinal direction, "
            "and DuckHunt proximity alert tier between two GPS coordinates."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "from_lat": {"type": "number"},
                "from_lon": {"type": "number"},
                "to_lat": {"type": "number"},
                "to_lon": {"type": "number"},
                "outer_ft": {"type": "number", "default": DEFAULT_ALERT_OUTER_FT},
                "warning_ft": {"type": "number", "default": DEFAULT_ALERT_WARNING_FT},
                "critical_ft": {"type": "number", "default": DEFAULT_ALERT_CRITICAL_FT},
            },
            "required": ["from_lat", "from_lon", "to_lat", "to_lon"],
        },
    },
    {
        "name": "build_sunders_map_url",
        "description": (
            "Build a Sunders surveillance map URL and matching Overpass QL query for a given location."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "lat": {"type": "number"},
                "lon": {"type": "number"},
                "zoom": {"type": "integer", "default": 17},
                "radius_meters": {"type": "number", "default": 1000},
            },
            "required": ["lat", "lon"],
        },
    },
    {
        "name": "parse_encounter_log",
        "description": (
            "Parse and summarize DuckHunt encounter logs (both v1.1 JSON and legacy v1.0 pipe-delimited formats)."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "raw_log": {"type": "string", "description": "Raw DuckHunt encounter log payload"},
            },
            "required": ["raw_log"],
        },
    },
]

RESOURCES: list[dict[str, Any]] = [
    {
        "uri": "duckhunt://config/defaults",
        "name": "DuckHunt Default Configuration",
        "description": "Default alert thresholds, Overpass query template, and repository metadata",
        "mimeType": "application/json",
    }
]


def _require_number(args: dict[str, Any], key: str) -> float:
    val = args.get(key)
    if not isinstance(val, (int, float)) or isinstance(val, bool) or not math.isfinite(float(val)):
        raise ValueError(f"Parameter '{key}' must be a finite number")
    return float(val)


def handle_tool_call(name: str, args: dict[str, Any]) -> dict[str, Any]:
    if name == "query_surveillance_nearby":
        lat = _require_number(args, "lat")
        lon = _require_number(args, "lon")
        if not (-90.0 <= lat <= 90.0 and -180.0 <= lon <= 180.0):
            raise ValueError("Coordinates out of range: lat in [-90,90], lon in [-180,180]")
        radius = float(args.get("radius_meters", 1000))
        limit = max(1, min(200, int(args.get("limit", 20))))
        query, bbox = build_overpass_query(lat, lon, radius)
        encoded = urllib.parse.quote(query, safe="")
        req = urllib.request.Request(
            OVERPASS_ENDPOINT,
            data=f"data={encoded}".encode("utf-8"),
            headers={
                "Content-Type": "application/x-www-form-urlencoded",
                "User-Agent": USER_AGENT,
            },
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                body = resp.read().decode("utf-8")
        except (urllib.error.URLError, TimeoutError) as exc:
            raise RuntimeError(f"Overpass API request failed: {exc}") from exc

        payload = json.loads(body)
        devices = parse_overpass_elements(payload, lat, lon)
        return {
            "origin": {"lat": lat, "lon": lon},
            "radius_meters": radius,
            "bounding_box": bbox,
            "total_found": len(devices),
            "devices": devices[:limit],
        }

    if name == "calculate_distance_and_bearing":
        from_lat = _require_number(args, "from_lat")
        from_lon = _require_number(args, "from_lon")
        to_lat = _require_number(args, "to_lat")
        to_lon = _require_number(args, "to_lon")
        outer_ft = float(args.get("outer_ft", DEFAULT_ALERT_OUTER_FT))
        warning_ft = float(args.get("warning_ft", DEFAULT_ALERT_WARNING_FT))
        critical_ft = float(args.get("critical_ft", DEFAULT_ALERT_CRITICAL_FT))

        dist_m = haversine_meters(from_lat, from_lon, to_lat, to_lon)
        dist_ft = dist_m * FEET_PER_METER
        brg = bearing_degrees(from_lat, from_lon, to_lat, to_lon)
        return {
            "distance_meters": round(dist_m, 2),
            "distance_feet": round(dist_ft, 1),
            "bearing_degrees": round(brg, 1),
            "cardinal": bearing_to_cardinal(brg),
            "alert_tier": classify_alert_tier(dist_ft, outer_ft, warning_ft, critical_ft),
        }

    if name == "build_sunders_map_url":
        lat = _require_number(args, "lat")
        lon = _require_number(args, "lon")
        zoom = max(1, min(20, int(args.get("zoom", 17))))
        radius = float(args.get("radius_meters", 1000))
        query, bbox = build_overpass_query(lat, lon, radius)
        return {
            "sunders_url": f"https://sunders.uber.space/?zoom={zoom}&lat={lat:.6f}&lon={lon:.6f}",
            "bounding_box": bbox,
            "overpass_query": query,
        }

    if name == "parse_encounter_log":
        raw_log = args.get("raw_log")
        if not isinstance(raw_log, str):
            raise ValueError("Parameter 'raw_log' must be a string")
        return parse_encounter_log(raw_log)

    raise KeyError(f"Unknown tool: {name}")


def handle_request(message: dict[str, Any]) -> dict[str, Any] | None:
    msg_id = message.get("id")
    method = message.get("method")
    params = message.get("params") or {}

    # Notifications have no id and require no response
    if msg_id is None:
        return None

    def ok(result: Any) -> dict[str, Any]:
        return {"jsonrpc": "2.0", "id": msg_id, "result": result}

    def err(code: int, text: str) -> dict[str, Any]:
        return {"jsonrpc": "2.0", "id": msg_id, "error": {"code": code, "message": text}}

    if method == "initialize":
        return ok(
            {
                "protocolVersion": PROTOCOL_VERSION,
                "capabilities": {
                    "tools": {"listChanged": False},
                    "resources": {"subscribe": False, "listChanged": False},
                },
                "serverInfo": {
                    "name": SERVER_NAME,
                    "version": SERVER_VERSION,
                },
            }
        )

    if method == "ping":
        return ok({})

    if method == "tools/list":
        return ok({"tools": TOOLS})

    if method == "tools/call":
        tool_name = params.get("name")
        tool_args = params.get("arguments") or {}
        if not isinstance(tool_name, str) or not isinstance(tool_args, dict):
            return err(-32602, "Invalid params for tools/call")
        try:
            result = handle_tool_call(tool_name, tool_args)
            return ok(
                {
                    "content": [{"type": "text", "text": json.dumps(result, indent=2)}],
                    "isError": False,
                }
            )
        except KeyError as exc:
            return err(-32601, str(exc))
        except Exception as exc:
            return ok(
                {
                    "content": [{"type": "text", "text": f"Error: {exc}"}],
                    "isError": True,
                }
            )

    if method == "resources/list":
        return ok({"resources": RESOURCES})

    if method == "resources/read":
        uri = params.get("uri")
        if uri == "duckhunt://config/defaults":
            defaults = {
                "app_id": "com.korekim.duckhunt",
                "version": SERVER_VERSION,
                "repository": "https://github.com/korekim/duckhunt",
                "alert_thresholds_ft": {
                    "outer": DEFAULT_ALERT_OUTER_FT,
                    "warning": DEFAULT_ALERT_WARNING_FT,
                    "critical": DEFAULT_ALERT_CRITICAL_FT,
                },
                "overpass_endpoint": OVERPASS_ENDPOINT,
            }
            return ok(
                {
                    "contents": [
                        {
                            "uri": uri,
                            "mimeType": "application/json",
                            "text": json.dumps(defaults, indent=2),
                        }
                    ]
                }
            )
        return err(-32002, f"Resource not found: {uri}")

    return err(-32601, f"Method not found: {method}")


def main() -> None:
    for line in sys.stdin:
        line = line.strip()
        if not line:
            continue
        try:
            msg = json.loads(line)
        except json.JSONDecodeError as exc:
            resp = {
                "jsonrpc": "2.0",
                "id": None,
                "error": {"code": -32700, "message": f"Parse error: {exc}"},
            }
            sys.stdout.write(json.dumps(resp) + "\n")
            sys.stdout.flush()
            continue

        if not isinstance(msg, dict):
            continue
        resp = handle_request(msg)
        if resp is not None:
            sys.stdout.write(json.dumps(resp) + "\n")
            sys.stdout.flush()


if __name__ == "__main__":
    main()

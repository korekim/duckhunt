import json
import subprocess
import sys
import unittest
from pathlib import Path

MCP_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(MCP_DIR))

import duckhunt_mcp as mcp  # noqa: E402


class DuckHuntMcpTest(unittest.TestCase):
    def test_initialize_and_list_tools_and_resources(self):
        init = mcp.handle_request({"jsonrpc": "2.0", "id": 1, "method": "initialize", "params": {}})
        self.assertEqual(init["result"]["serverInfo"]["name"], "duckhunt-mcp")

        tools = mcp.handle_request({"jsonrpc": "2.0", "id": 2, "method": "tools/list"})
        tool_names = {t["name"] for t in tools["result"]["tools"]}
        self.assertEqual(
            tool_names,
            {
                "query_surveillance_nearby",
                "calculate_distance_and_bearing",
                "build_sunders_map_url",
                "parse_encounter_log",
            },
        )

        resources = mcp.handle_request({"jsonrpc": "2.0", "id": 3, "method": "resources/list"})
        self.assertEqual(resources["result"]["resources"][0]["uri"], "duckhunt://config/defaults")

        read_res = mcp.handle_request(
            {
                "jsonrpc": "2.0",
                "id": 4,
                "method": "resources/read",
                "params": {"uri": "duckhunt://config/defaults"},
            }
        )
        defaults = json.loads(read_res["result"]["contents"][0]["text"])
        self.assertEqual(defaults["alert_thresholds_ft"]["outer"], 1000)

    def test_calculate_distance_and_bearing_tool(self):
        resp = mcp.handle_request(
            {
                "jsonrpc": "2.0",
                "id": 10,
                "method": "tools/call",
                "params": {
                    "name": "calculate_distance_and_bearing",
                    "arguments": {
                        "from_lat": 40.7128,
                        "from_lon": -74.0060,
                        "to_lat": 40.7130,
                        "to_lon": -74.0060,
                    },
                },
            }
        )
        self.assertFalse(resp["result"]["isError"])
        data = json.loads(resp["result"]["content"][0]["text"])
        self.assertEqual(data["cardinal"], "N")
        self.assertEqual(data["alert_tier"], "CRITICAL")
        self.assertAlmostEqual(data["distance_meters"], 22.24, delta=0.5)

    def test_build_sunders_map_url_tool(self):
        resp = mcp.handle_request(
            {
                "jsonrpc": "2.0",
                "id": 11,
                "method": "tools/call",
                "params": {
                    "name": "build_sunders_map_url",
                    "arguments": {"lat": 40.7128, "lon": -74.0060, "zoom": 18, "radius_meters": 500},
                },
            }
        )
        data = json.loads(resp["result"]["content"][0]["text"])
        self.assertIn("sunders.uber.space/?zoom=18&lat=40.712800&lon=-74.006000", data["sunders_url"])
        self.assertIn('nwr["man_made"="surveillance"]', data["overpass_query"])

    def test_parse_encounter_log_both_formats(self):
        legacy = "2026-05-08 17:32:19|Flock ALPR|40.7128|-74.0060|man_made: surveillance~surveillance:type: ALPR~"
        resp = mcp.handle_request(
            {
                "jsonrpc": "2.0",
                "id": 12,
                "method": "tools/call",
                "params": {"name": "parse_encounter_log", "arguments": {"raw_log": legacy}},
            }
        )
        data = json.loads(resp["result"]["content"][0]["text"])
        self.assertEqual(data["total_encounters"], 1)
        self.assertEqual(data["counts_by_label"]["Flock ALPR"], 1)

        json_log = json.dumps(
            [{"timestamp": "2026-12-27 12:00:00", "label": "Axis CCTV", "lat": 40.7, "lon": -74.0, "tags": "a: 1|2"}]
        )
        resp2 = mcp.handle_request(
            {
                "jsonrpc": "2.0",
                "id": 13,
                "method": "tools/call",
                "params": {"name": "parse_encounter_log", "arguments": {"raw_log": json_log}},
            }
        )
        data2 = json.loads(resp2["result"]["content"][0]["text"])
        self.assertEqual(data2["total_encounters"], 1)
        self.assertEqual(data2["entries"][0]["tags"], "a: 1|2")

    def test_stdio_subprocess_roundtrip(self):
        messages = "\n".join(
            [
                json.dumps({"jsonrpc": "2.0", "id": 1, "method": "initialize", "params": {}}),
                json.dumps({"jsonrpc": "2.0", "method": "notifications/initialized"}),
                json.dumps({"jsonrpc": "2.0", "id": 2, "method": "ping"}),
            ]
        ) + "\n"
        proc = subprocess.run(
            [sys.executable, str(MCP_DIR / "duckhunt_mcp.py")],
            input=messages,
            text=True,
            capture_output=True,
            check=True,
        )
        lines = [json.loads(l) for l in proc.stdout.strip().splitlines()]
        self.assertEqual(len(lines), 2)
        self.assertEqual(lines[0]["id"], 1)
        self.assertEqual(lines[1]["id"], 2)


if __name__ == "__main__":
    unittest.main()

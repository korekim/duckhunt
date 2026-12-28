package com.korekim.duckhunt.data

import com.korekim.duckhunt.ui.log.LogEntry
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

object LogStorage {

    const val MAX_ENTRIES = 500

    fun serialize(entries: List<LogEntry>): String {
        val array = JSONArray()
        for (entry in entries.take(MAX_ENTRIES)) {
            val obj = JSONObject().apply {
                put("timestamp", entry.timestamp)
                put("label", entry.label)
                put("lat", entry.lat)
                put("lon", entry.lon)
                put("tags", entry.tags)
            }
            array.put(obj)
        }
        return array.toString()
    }

    fun deserializeJson(rawJson: String): List<LogEntry> {
        if (rawJson.isBlank()) return emptyList()
        val array = try {
            JSONArray(rawJson)
        } catch (_: JSONException) {
            return emptyList()
        }

        val result = ArrayList<LogEntry>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val lat = obj.optDouble("lat", Double.NaN)
            val lon = obj.optDouble("lon", Double.NaN)
            if (!lat.isFinite() || !lon.isFinite()) continue
            result.add(
                LogEntry(
                    timestamp = obj.optString("timestamp", ""),
                    label = obj.optString("label", "unknown"),
                    lat = lat,
                    lon = lon,
                    tags = obj.optString("tags", "")
                )
            )
        }
        return result
    }

    /**
     * Parses legacy v1.0 pipe-delimited logs (`timestamp|label|lat|lon|tags~separated`).
     */
    fun deserializeLegacy(rawLegacy: String): List<LogEntry> {
        if (rawLegacy.isBlank()) return emptyList()
        return rawLegacy.split("\n").mapNotNull { line ->
            if (line.isBlank()) return@mapNotNull null
            val parts = line.split("|", limit = 5)
            if (parts.size < 4) return@mapNotNull null
            val lat = parts[2].toDoubleOrNull() ?: return@mapNotNull null
            val lon = parts[3].toDoubleOrNull() ?: return@mapNotNull null
            val tagsRaw = if (parts.size >= 5) parts[4] else ""
            val tagsNormalized = tagsRaw.split("~")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
            LogEntry(
                timestamp = parts[0],
                label = parts[1],
                lat = lat,
                lon = lon,
                tags = tagsNormalized
            )
        }
    }
}

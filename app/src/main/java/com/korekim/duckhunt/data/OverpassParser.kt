package com.korekim.duckhunt.data

import com.korekim.duckhunt.util.GeoUtils
import org.json.JSONException
import org.json.JSONObject

object OverpassParser {

    fun parseResponse(json: String): List<SurveillanceNode>? {
        val root = try {
            JSONObject(json)
        } catch (_: JSONException) {
            return null
        }

        val elements = root.optJSONArray("elements") ?: return null
        val nodes = ArrayList<SurveillanceNode>(elements.length())

        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            val id = if (el.has("id") && !el.isNull("id")) {
                try {
                    el.getLong("id")
                } catch (_: JSONException) {
                    continue
                }
            } else {
                continue
            }

            val coords = extractCoordinates(el) ?: continue
            val osmType = optNonBlankString(el, "type") ?: "node"
            val tagsObj = el.optJSONObject("tags")

            val typeLabel = optNonBlankString(tagsObj, "surveillance:type")
                ?: optNonBlankString(tagsObj, "surveillance")
                ?: "unknown type"
            val manufacturerLabel = optNonBlankString(tagsObj, "manufacturer")
                ?: "unknown manufacturer"

            val tagsMap = LinkedHashMap<String, String>()
            if (tagsObj != null) {
                val keys = tagsObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val raw = tagsObj.opt(key)
                    if (raw != null && raw != JSONObject.NULL) {
                        tagsMap[key] = raw.toString()
                    }
                }
            }

            nodes.add(
                SurveillanceNode(
                    uid = "$osmType:$id",
                    id = id,
                    lat = coords.first,
                    lon = coords.second,
                    typeLabel = typeLabel,
                    manufacturerLabel = manufacturerLabel,
                    tagsMap = tagsMap
                )
            )
        }

        return nodes
    }

    fun findNearest(
        lat: Double,
        lon: Double,
        nodes: List<SurveillanceNode>
    ): Pair<SurveillanceNode, Double>? {
        var nearest: SurveillanceNode? = null
        var minDist = Double.MAX_VALUE
        for (node in nodes) {
            val dist = GeoUtils.haversineMeters(lat, lon, node.lat, node.lon)
            if (dist < minDist) {
                minDist = dist
                nearest = node
            }
        }
        return nearest?.let { it to minDist }
    }

    private fun extractCoordinates(el: JSONObject): Pair<Double, Double>? {
        val lat = el.optDouble("lat", Double.NaN)
        val lon = el.optDouble("lon", Double.NaN)
        if (lat.isFinite() && lon.isFinite()) {
            return lat to lon
        }
        val center = el.optJSONObject("center") ?: return null
        val cLat = center.optDouble("lat", Double.NaN)
        val cLon = center.optDouble("lon", Double.NaN)
        if (cLat.isFinite() && cLon.isFinite()) {
            return cLat to cLon
        }
        return null
    }

    private fun optNonBlankString(obj: JSONObject?, key: String): String? {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null
        val value = obj.optString(key, "").trim()
        return value.takeIf { it.isNotEmpty() }
    }
}

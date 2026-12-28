package com.korekim.duckhunt.util

import kotlin.math.absoluteValue
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object GeoUtils {

    private const val EARTH_RADIUS_METERS = 6_371_000.0
    private const val METERS_PER_DEGREE_LAT = 111_320.0
    private const val FEET_PER_METER = 3.28084

    data class BoundingBox(
        val south: Double,
        val west: Double,
        val north: Double,
        val east: Double
    )

    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = (sin(dLat / 2).pow(2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLon / 2).pow(2)).coerceIn(0.0, 1.0)
        return EARTH_RADIUS_METERS * 2.0 * atan2(sqrt(a), sqrt(1.0 - a))
    }

    fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLon = Math.toRadians(lon2 - lon1)
        val rlat1 = Math.toRadians(lat1)
        val rlat2 = Math.toRadians(lat2)
        val x = cos(rlat2) * sin(dLon)
        val y = cos(rlat1) * sin(rlat2) - sin(rlat1) * cos(rlat2) * cos(dLon)
        return normalizeDegrees(Math.toDegrees(atan2(x, y)))
    }

    fun normalizeDegrees(deg: Double): Double {
        if (!deg.isFinite()) return 0.0
        return ((deg % 360.0) + 360.0) % 360.0
    }

    fun shortestAngleDelta(fromDeg: Float, toDeg: Float): Float {
        if (!fromDeg.isFinite() || !toDeg.isFinite()) return 0f
        return (((toDeg - fromDeg) % 360f) + 540f) % 360f - 180f
    }

    fun bearingToCardinal(deg: Double): String {
        val dirs = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        val normalized = normalizeDegrees(deg)
        return dirs[((normalized + 22.5) / 45.0).toInt() % 8]
    }

    fun metersToFeet(meters: Double): Double = meters * FEET_PER_METER

    fun feetToMeters(feet: Double): Double = feet / FEET_PER_METER

    fun boundingBox(lat: Double, lon: Double, radiusMeters: Double): BoundingBox {
        val safeRadius = radiusMeters.coerceAtLeast(1.0)
        val latDelta = safeRadius / METERS_PER_DEGREE_LAT
        val cosLat = cos(Math.toRadians(lat)).absoluteValue.coerceAtLeast(0.1)
        val lonDelta = latDelta / cosLat
        return BoundingBox(
            south = (lat - latDelta).coerceIn(-90.0, 90.0),
            west = (lon - lonDelta).coerceIn(-180.0, 180.0),
            north = (lat + latDelta).coerceIn(-90.0, 90.0),
            east = (lon + lonDelta).coerceIn(-180.0, 180.0)
        )
    }
}

package com.korekim.duckhunt

import com.korekim.duckhunt.util.GeoUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoUtilsTest {

    @Test
    fun haversineMeters_samePointIsZero() {
        assertEquals(0.0, GeoUtils.haversineMeters(40.7128, -74.0060, 40.7128, -74.0060), 1e-6)
    }

    @Test
    fun haversineMeters_knownDistanceOneDegreeLat() {
        val dist = GeoUtils.haversineMeters(0.0, 0.0, 1.0, 0.0)
        assertEquals(111_195.0, dist, 200.0)
    }

    @Test
    fun haversineMeters_antipodalDoesNotReturnNaN() {
        val dist = GeoUtils.haversineMeters(0.0, 0.0, 0.0, 180.0)
        assertFalse(dist.isNaN())
        assertEquals(Math.PI * 6_371_000.0, dist, 1.0)
    }

    @Test
    fun bearingDegrees_cardinalDirections() {
        assertEquals(0.0, GeoUtils.bearingDegrees(40.0, -74.0, 41.0, -74.0), 0.1)
        assertEquals(180.0, GeoUtils.bearingDegrees(41.0, -74.0, 40.0, -74.0), 0.1)
        assertEquals(90.0, GeoUtils.bearingDegrees(0.0, 0.0, 0.0, 1.0), 0.1)
        assertEquals(270.0, GeoUtils.bearingDegrees(0.0, 1.0, 0.0, 0.0), 0.1)
    }

    @Test
    fun bearingToCardinal_handlesNegativeAndWraparoundWithoutCrashing() {
        assertEquals("N", GeoUtils.bearingToCardinal(0.0))
        assertEquals("N", GeoUtils.bearingToCardinal(359.0))
        assertEquals("N", GeoUtils.bearingToCardinal(-1.0))
        assertEquals("W", GeoUtils.bearingToCardinal(-90.0))
        assertEquals("NW", GeoUtils.bearingToCardinal(-45.0))
        assertEquals("E", GeoUtils.bearingToCardinal(450.0))
        assertEquals("N", GeoUtils.bearingToCardinal(Double.NaN))
    }

    @Test
    fun shortestAngleDelta_crossesZeroShortestWay() {
        assertEquals(10f, GeoUtils.shortestAngleDelta(355f, 5f), 0.01f)
        assertEquals(-10f, GeoUtils.shortestAngleDelta(5f, 355f), 0.01f)
        assertEquals(10f, GeoUtils.shortestAngleDelta(720f, 10f), 0.01f)
        assertEquals(-70f, GeoUtils.shortestAngleDelta(-1000f, 10f), 0.01f)
        assertEquals(0f, GeoUtils.shortestAngleDelta(Float.NaN, 10f), 0.01f)
    }

    @Test
    fun boundingBox_scalesLongitudeByLatitudeCosine() {
        val equatorBox = GeoUtils.boundingBox(0.0, 0.0, 1_000.0)
        val highLatBox = GeoUtils.boundingBox(60.0, 0.0, 1_000.0)

        val eqLonSpan = equatorBox.east - equatorBox.west
        val highLonSpan = highLatBox.east - highLatBox.west
        // At 60 degrees latitude, cos(60) = 0.5, so lon span should be ~2x equator lon span
        assertEquals(eqLonSpan * 2.0, highLonSpan, 1e-4)
        assertTrue(highLatBox.south >= -90.0 && highLatBox.north <= 90.0)
        assertTrue(highLatBox.west >= -180.0 && highLatBox.east <= 180.0)
    }
}

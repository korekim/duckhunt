package com.korekim.duckhunt

import com.korekim.duckhunt.data.LogStorage
import com.korekim.duckhunt.data.PrefsManager
import com.korekim.duckhunt.ui.log.LogEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogStorageAndPrefsTest {

    @Test
    fun jsonRoundTripPreservesSpecialCharacters() {
        val original = listOf(
            LogEntry(
                timestamp = "2026-12-27 12:34:56",
                label = "Flock|Safety ~ ALPR",
                lat = 40.71285,
                lon = -74.00601,
                tags = "surveillance:zone: town|traffic\nnote: line1\nline2~extra"
            )
        )
        val json = LogStorage.serialize(original)
        val parsed = LogStorage.deserializeJson(json)
        assertEquals(original, parsed)
    }

    @Test
    fun legacyPipeDelimitedMigrationWorks() {
        val legacy = "2026-05-08 17:32:19|Flock ALPR|40.7128|-74.0060|man_made: surveillance~surveillance:type: ALPR~"
        val parsed = LogStorage.deserializeLegacy(legacy)
        assertEquals(1, parsed.size)
        assertEquals("Flock ALPR", parsed[0].label)
        assertEquals(40.7128, parsed[0].lat, 1e-6)
        assertEquals("man_made: surveillance\nsurveillance:type: ALPR", parsed[0].tags)
    }

    @Test
    fun serializeCapsEntriesAtMaxEntries() {
        val entries = (1..600).map { i ->
            LogEntry("2026-01-01 00:00:00", "Cam $i", 40.0, -74.0, "")
        }
        val parsed = LogStorage.deserializeJson(LogStorage.serialize(entries))
        assertEquals(LogStorage.MAX_ENTRIES, parsed.size)
        assertEquals("Cam 1", parsed.first().label)
    }

    @Test
    fun validateThresholdsRejectsInvalidAndInvertedValues() {
        assertTrue(PrefsManager.validateThresholds(1000, 300, 150) is PrefsManager.ThresholdValidationResult.Valid)

        val invertedWarning = PrefsManager.validateThresholds(500, 500, 150)
        assertTrue(invertedWarning is PrefsManager.ThresholdValidationResult.Invalid)
        assertEquals(
            PrefsManager.Field.WARNING,
            (invertedWarning as PrefsManager.ThresholdValidationResult.Invalid).field
        )

        val invertedCritical = PrefsManager.validateThresholds(1000, 300, 400)
        assertTrue(invertedCritical is PrefsManager.ThresholdValidationResult.Invalid)
        assertEquals(
            PrefsManager.Field.CRITICAL,
            (invertedCritical as PrefsManager.ThresholdValidationResult.Invalid).field
        )

        val zeroOuter = PrefsManager.validateThresholds(0, 300, 150)
        assertTrue(zeroOuter is PrefsManager.ThresholdValidationResult.Invalid)
        assertEquals(
            PrefsManager.Field.OUTER,
            (zeroOuter as PrefsManager.ThresholdValidationResult.Invalid).field
        )
    }
}

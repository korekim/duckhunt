package com.korekim.duckhunt

import com.korekim.duckhunt.data.AlertStateTracker
import com.korekim.duckhunt.data.AlertThresholds
import com.korekim.duckhunt.data.AlertTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertStateTrackerTest {

    private val thresholds = AlertThresholds(outerFt = 1000.0, warningFt = 300.0, criticalFt = 150.0)

    @Test
    fun normalApproachTriggersOuterWarningCriticalOnceEach() {
        val tracker = AlertStateTracker()

        val e1 = tracker.evaluate("node:1", 800.0, thresholds)
        assertEquals(AlertTier.OUTER, e1?.tier)
        assertFalse(e1!!.shouldLogEncounter)

        // Same tier again does not re-trigger
        assertNull(tracker.evaluate("node:1", 700.0, thresholds))

        val e2 = tracker.evaluate("node:1", 250.0, thresholds)
        assertEquals(AlertTier.WARNING, e2?.tier)
        assertFalse(e2!!.shouldLogEncounter)

        val e3 = tracker.evaluate("node:1", 100.0, thresholds)
        assertEquals(AlertTier.CRITICAL, e3?.tier)
        assertTrue(e3!!.shouldLogEncounter)

        // Staying in critical does not spam
        assertNull(tracker.evaluate("node:1", 80.0, thresholds))
    }

    @Test
    fun enteringCriticalDirectlyDoesNotFireWalkAwayAlerts() {
        val tracker = AlertStateTracker()

        val critical = tracker.evaluate("node:1", 120.0, thresholds)
        assertEquals(AlertTier.CRITICAL, critical?.tier)
        assertTrue(critical!!.shouldLogEncounter)

        // Walking away through warning and outer must NOT fire approaching alerts
        assertNull(tracker.evaluate("node:1", 220.0, thresholds))
        assertNull(tracker.evaluate("node:1", 600.0, thresholds))
    }

    @Test
    fun hysteresisPreventsBoundaryOscillationSpam() {
        val tracker = AlertStateTracker()

        assertEquals(AlertTier.OUTER, tracker.evaluate("node:1", 995.0, thresholds)?.tier)
        // Slight GPS jitter just outside 1000ft (within +50ft hysteresis) must NOT reset
        assertNull(tracker.evaluate("node:1", 1020.0, thresholds))
        assertNull(tracker.evaluate("node:1", 990.0, thresholds))

        // Leaving genuinely past 1050ft resets alert state
        assertNull(tracker.evaluate("node:1", 1100.0, thresholds))
        assertEquals(AlertTier.OUTER, tracker.evaluate("node:1", 950.0, thresholds)?.tier)
    }

    @Test
    fun pingPongBetweenTwoNearbyCamerasDoesNotSpam() {
        val tracker = AlertStateTracker()
        val bothClose = mapOf("node:1" to 140.0, "node:2" to 145.0)

        val a1 = tracker.evaluate("node:1", 140.0, thresholds, bothClose)
        assertNotNull(a1)
        assertEquals(AlertTier.CRITICAL, a1!!.tier)

        val b1 = tracker.evaluate("node:2", 138.0, thresholds, mapOf("node:1" to 142.0, "node:2" to 138.0))
        assertNotNull(b1)
        assertEquals(AlertTier.CRITICAL, b1!!.tier)

        // Switching back to node:1 while still nearby must NOT spam again
        assertNull(tracker.evaluate("node:1", 135.0, thresholds, mapOf("node:1" to 135.0, "node:2" to 140.0)))
    }

    @Test
    fun clearLoggedNodesAllowsReLoggingAfterReApproach() {
        val tracker = AlertStateTracker()

        val first = tracker.evaluate("node:1", 100.0, thresholds)
        assertTrue(first!!.shouldLogEncounter)

        // Leave completely and come back — still already logged this session
        tracker.evaluate("node:1", 1200.0, thresholds)
        val second = tracker.evaluate("node:1", 100.0, thresholds)
        assertEquals(AlertTier.CRITICAL, second?.tier)
        assertFalse(second!!.shouldLogEncounter)

        // Clear log, leave, and come back — should log again
        tracker.clearLoggedNodes()
        tracker.evaluate("node:1", 1200.0, thresholds)
        val third = tracker.evaluate("node:1", 100.0, thresholds)
        assertTrue(third!!.shouldLogEncounter)
    }
}

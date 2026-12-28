package com.korekim.duckhunt.data

import kotlin.math.min

enum class AlertTier(val rank: Int) {
    NONE(0),
    OUTER(1),
    WARNING(2),
    CRITICAL(3)
}

data class AlertThresholds(
    val outerFt: Double,
    val warningFt: Double,
    val criticalFt: Double
) {
    companion object {
        fun sanitized(outerFt: Int, warningFt: Int, criticalFt: Int): AlertThresholds {
            val safeCritical = criticalFt.coerceAtLeast(1).toDouble()
            val safeWarning = warningFt.toDouble().coerceAtLeast(safeCritical)
            val safeOuter = outerFt.toDouble().coerceAtLeast(safeWarning)
            return AlertThresholds(
                outerFt = safeOuter,
                warningFt = safeWarning,
                criticalFt = safeCritical
            )
        }
    }
}

data class AlertEvent(
    val tier: AlertTier,
    val shouldLogEncounter: Boolean
)

class AlertStateTracker {

    private val nodeHighestTier = LinkedHashMap<String, AlertTier>()
    private val loggedNodeUids = HashSet<String>()

    fun evaluate(
        nodeUid: String,
        distanceFt: Double,
        thresholds: AlertThresholds,
        allNodeDistancesFt: Map<String, Double> = emptyMap()
    ): AlertEvent? {
        val hysteresisFt = min(50.0, thresholds.outerFt * 0.1).coerceAtLeast(10.0)
        val resetDistanceFt = thresholds.outerFt + hysteresisFt

        if (allNodeDistancesFt.isNotEmpty()) {
            val iterator = nodeHighestTier.entries.iterator()
            while (iterator.hasNext()) {
                val (uid, _) = iterator.next()
                val dist = allNodeDistancesFt[uid]
                if (dist == null || dist > resetDistanceFt) {
                    iterator.remove()
                }
            }
        }

        val currentTier = when {
            distanceFt <= thresholds.criticalFt -> AlertTier.CRITICAL
            distanceFt <= thresholds.warningFt -> AlertTier.WARNING
            distanceFt <= thresholds.outerFt -> AlertTier.OUTER
            else -> AlertTier.NONE
        }

        if (currentTier == AlertTier.NONE) {
            if (distanceFt > resetDistanceFt) {
                nodeHighestTier.remove(nodeUid)
            }
            return null
        }

        val previousTier = nodeHighestTier[nodeUid] ?: AlertTier.NONE
        if (currentTier.rank <= previousTier.rank) {
            return null
        }

        nodeHighestTier[nodeUid] = currentTier
        trimTrackedNodes()

        val shouldLog = currentTier == AlertTier.CRITICAL && loggedNodeUids.add(nodeUid)
        return AlertEvent(tier = currentTier, shouldLogEncounter = shouldLog)
    }

    fun clearLoggedNodes() {
        loggedNodeUids.clear()
    }

    fun reset() {
        nodeHighestTier.clear()
    }

    private fun trimTrackedNodes() {
        while (nodeHighestTier.size > MAX_TRACKED_NODES) {
            val oldestKey = nodeHighestTier.keys.firstOrNull() ?: break
            nodeHighestTier.remove(oldestKey)
        }
    }

    companion object {
        private const val MAX_TRACKED_NODES = 200
    }
}

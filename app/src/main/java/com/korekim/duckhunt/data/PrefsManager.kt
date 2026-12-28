package com.korekim.duckhunt.data

import android.content.Context
import android.content.SharedPreferences
import com.korekim.duckhunt.ui.log.LogEntry
import java.time.LocalDate

class PrefsManager(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var alertOuter: Int
        get() = prefs.getInt(KEY_ALERT_OUTER, DEFAULT_ALERT_OUTER)
        set(value) = prefs.edit().putInt(KEY_ALERT_OUTER, value).apply()

    var alertWarning: Int
        get() = prefs.getInt(KEY_ALERT_WARNING, DEFAULT_ALERT_WARNING)
        set(value) = prefs.edit().putInt(KEY_ALERT_WARNING, value).apply()

    var alertCritical: Int
        get() = prefs.getInt(KEY_ALERT_CRITICAL, DEFAULT_ALERT_CRITICAL)
        set(value) = prefs.edit().putInt(KEY_ALERT_CRITICAL, value).apply()

    fun getAlertThresholds(): AlertThresholds =
        AlertThresholds.sanitized(alertOuter, alertWarning, alertCritical)

    fun incrementQueryCount() {
        val today = LocalDate.now().toString()
        val savedDate = prefs.getString(KEY_QUERY_DATE, null)
        val current = if (savedDate == today) prefs.getInt(KEY_QUERY_COUNT, 0) else 0
        prefs.edit()
            .putInt(KEY_QUERY_COUNT, current + 1)
            .putString(KEY_QUERY_DATE, today)
            .apply()
    }

    fun getQueryCountForToday(): Int {
        val today = LocalDate.now().toString()
        val savedDate = prefs.getString(KEY_QUERY_DATE, null)
        return if (savedDate == today) prefs.getInt(KEY_QUERY_COUNT, 0) else 0
    }

    fun getLogEntries(): List<LogEntry> {
        val json = prefs.getString(KEY_CAMERA_LOG_JSON, null)
        if (json != null) {
            return LogStorage.deserializeJson(json)
        }
        val legacy = prefs.getString(KEY_CAMERA_LOG_LEGACY, "").orEmpty()
        if (legacy.isBlank()) return emptyList()
        val migrated = LogStorage.deserializeLegacy(legacy)
        prefs.edit()
            .putString(KEY_CAMERA_LOG_JSON, LogStorage.serialize(migrated))
            .remove(KEY_CAMERA_LOG_LEGACY)
            .apply()
        return migrated
    }

    fun appendLogEntry(entry: LogEntry) {
        val updated = buildList {
            add(entry)
            addAll(getLogEntries())
        }.take(LogStorage.MAX_ENTRIES)
        prefs.edit()
            .putString(KEY_CAMERA_LOG_JSON, LogStorage.serialize(updated))
            .remove(KEY_CAMERA_LOG_LEGACY)
            .apply()
    }

    fun clearCameraLog() {
        prefs.edit()
            .remove(KEY_CAMERA_LOG_JSON)
            .remove(KEY_CAMERA_LOG_LEGACY)
            .apply()
    }

    sealed class ThresholdValidationResult {
        data class Valid(val outer: Int, val warning: Int, val critical: Int) : ThresholdValidationResult()
        data class Invalid(val field: Field, val message: String) : ThresholdValidationResult()
    }

    enum class Field { OUTER, WARNING, CRITICAL }

    companion object {
        private const val PREFS_NAME = "duckhunt"
        private const val KEY_ALERT_OUTER = "alert_outer"
        private const val KEY_ALERT_WARNING = "alert_warning"
        private const val KEY_ALERT_CRITICAL = "alert_critical"
        private const val KEY_QUERY_COUNT = "query_count"
        private const val KEY_QUERY_DATE = "query_date"
        private const val KEY_CAMERA_LOG_JSON = "camera_log_json"
        private const val KEY_CAMERA_LOG_LEGACY = "camera_log"

        const val DEFAULT_ALERT_OUTER = 1000
        const val DEFAULT_ALERT_WARNING = 300
        const val DEFAULT_ALERT_CRITICAL = 150
        const val MAX_ALERT_DISTANCE_FT = 50_000

        fun validateThresholds(
            outer: Int?,
            warning: Int?,
            critical: Int?
        ): ThresholdValidationResult {
            if (outer == null || outer <= 0 || outer > MAX_ALERT_DISTANCE_FT) {
                return ThresholdValidationResult.Invalid(
                    Field.OUTER,
                    "Enter a distance between 1 and $MAX_ALERT_DISTANCE_FT ft"
                )
            }
            if (warning == null || warning <= 0 || warning > MAX_ALERT_DISTANCE_FT) {
                return ThresholdValidationResult.Invalid(
                    Field.WARNING,
                    "Enter a distance between 1 and $MAX_ALERT_DISTANCE_FT ft"
                )
            }
            if (critical == null || critical <= 0 || critical > MAX_ALERT_DISTANCE_FT) {
                return ThresholdValidationResult.Invalid(
                    Field.CRITICAL,
                    "Enter a distance between 1 and $MAX_ALERT_DISTANCE_FT ft"
                )
            }
            if (warning >= outer) {
                return ThresholdValidationResult.Invalid(
                    Field.WARNING,
                    "Warning distance must be less than outer distance ($outer ft)"
                )
            }
            if (critical >= warning) {
                return ThresholdValidationResult.Invalid(
                    Field.CRITICAL,
                    "Critical distance must be less than warning distance ($warning ft)"
                )
            }
            return ThresholdValidationResult.Valid(outer, warning, critical)
        }
    }
}

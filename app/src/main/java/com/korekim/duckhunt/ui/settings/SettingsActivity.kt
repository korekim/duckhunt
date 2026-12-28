package com.korekim.duckhunt.ui.settings

import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import com.korekim.duckhunt.R
import com.korekim.duckhunt.data.PrefsManager

class SettingsActivity : AppCompatActivity() {

    private lateinit var prefsManager: PrefsManager
    private lateinit var tvQueryCount: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        val toolbar = findViewById<Toolbar>(R.id.toolbarSettings)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        prefsManager = PrefsManager(this)

        val etOuter = findViewById<EditText>(R.id.etOuter)
        val etWarning = findViewById<EditText>(R.id.etWarning)
        val etCritical = findViewById<EditText>(R.id.etCritical)
        val btnSave = findViewById<Button>(R.id.btnSave)
        tvQueryCount = findViewById(R.id.tvQueryCountSettings)

        etOuter.setText(prefsManager.alertOuter.toString())
        etWarning.setText(prefsManager.alertWarning.toString())
        etCritical.setText(prefsManager.alertCritical.toString())

        refreshQueryCount()

        btnSave.setOnClickListener {
            etOuter.error = null
            etWarning.error = null
            etCritical.error = null

            val outer = etOuter.text.toString().trim().toIntOrNull()
            val warning = etWarning.text.toString().trim().toIntOrNull()
            val critical = etCritical.text.toString().trim().toIntOrNull()

            when (val result = PrefsManager.validateThresholds(outer, warning, critical)) {
                is PrefsManager.ThresholdValidationResult.Valid -> {
                    prefsManager.alertOuter = result.outer
                    prefsManager.alertWarning = result.warning
                    prefsManager.alertCritical = result.critical
                    finish()
                }
                is PrefsManager.ThresholdValidationResult.Invalid -> {
                    val target = when (result.field) {
                        PrefsManager.Field.OUTER -> etOuter
                        PrefsManager.Field.WARNING -> etWarning
                        PrefsManager.Field.CRITICAL -> etCritical
                    }
                    target.error = result.message
                    target.requestFocus()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshQueryCount()
    }

    private fun refreshQueryCount() {
        tvQueryCount.text = getString(
            R.string.overpass_queries_today_format,
            prefsManager.getQueryCountForToday()
        )
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }
}

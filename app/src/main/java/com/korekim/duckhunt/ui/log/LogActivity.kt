package com.korekim.duckhunt.ui.log

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.korekim.duckhunt.R
import com.korekim.duckhunt.data.PrefsManager
import com.korekim.duckhunt.service.ProximityService

class LogActivity : AppCompatActivity() {

    private lateinit var prefsManager: PrefsManager
    private lateinit var rvLog: RecyclerView
    private lateinit var tvEmptyLog: TextView
    private lateinit var btnClearLog: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_log)

        val toolbar = findViewById<Toolbar>(R.id.toolbarLog)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        prefsManager = PrefsManager(this)

        rvLog = findViewById(R.id.rvLog)
        tvEmptyLog = findViewById(R.id.tvEmptyLog)
        btnClearLog = findViewById(R.id.btnClearLog)
        rvLog.layoutManager = LinearLayoutManager(this)

        btnClearLog.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Clear Log")
                .setMessage("Are you sure you want to clear all log entries?")
                .setPositiveButton("Clear") { _, _ ->
                    prefsManager.clearCameraLog()
                    ProximityService.clearLoggedNodes()
                    loadLog()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    override fun onResume() {
        super.onResume()
        loadLog()
    }

    private fun loadLog() {
        val entries = prefsManager.getLogEntries()
        rvLog.adapter = LogAdapter(entries)
        val isEmpty = entries.isEmpty()
        tvEmptyLog.visibility = if (isEmpty) View.VISIBLE else View.GONE
        rvLog.visibility = if (isEmpty) View.GONE else View.VISIBLE
        btnClearLog.isEnabled = !isEmpty
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }
}

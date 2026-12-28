package com.korekim.duckhunt

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.korekim.duckhunt.data.PrefsManager
import com.korekim.duckhunt.service.ProximityService
import com.korekim.duckhunt.service.ProximityUiState
import com.korekim.duckhunt.ui.log.LogActivity
import com.korekim.duckhunt.ui.settings.SettingsActivity
import com.korekim.duckhunt.util.GeoUtils
import com.korekim.duckhunt.util.NotificationHelper
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var btnPower: ImageButton
    private lateinit var btnPowerMain: ImageButton
    private lateinit var tvNearest: TextView
    private lateinit var tvDistance: TextView
    private lateinit var tvTags: TextView
    private lateinit var ivArrow: ImageView
    private lateinit var prefsManager: PrefsManager
    private lateinit var notificationHelper: NotificationHelper

    private var currentArrowRotation = 0f
    private var hasArrowRotation = false
    private var pendingStartService = false
    private var hasRequestedNotificationPerm = false
    private var lastDistanceFt: Double? = null

    private val requestLocationPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val fineGranted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true
            val coarseGranted = results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
            if (fineGranted || coarseGranted) {
                if (pendingStartService) {
                    pendingStartService = false
                    startProximityService()
                }
                maybeRequestNotificationPermission()
            } else {
                pendingStartService = false
                showLocationPermissionDialog()
            }
        }

    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)

        btnPower = findViewById(R.id.btnPower)
        btnPowerMain = findViewById(R.id.btnPowerMain)
        tvNearest = findViewById(R.id.tvNearest)
        tvDistance = findViewById(R.id.tvDistance)
        tvTags = findViewById(R.id.tvTags)
        ivArrow = findViewById(R.id.ivArrow)

        prefsManager = PrefsManager(this)
        notificationHelper = NotificationHelper(this, prefsManager)
        notificationHelper.ensureNotificationChannels()

        setArrowTint(Color.parseColor("#4CAF50"))

        btnPower.setOnClickListener { toggleService() }
        btnPowerMain.setOnClickListener { toggleService() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ProximityService.uiState.collect { state ->
                    renderState(state)
                }
            }
        }

        if (!hasLocationPermission()) {
            requestLocationPermissions.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        } else {
            maybeRequestNotificationPermission()
        }
    }

    override fun onResume() {
        super.onResume()
        // Re-apply alert threshold colors in case user edited Settings
        lastDistanceFt?.let { setArrowColor(it) }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_settings -> {
                startActivity(Intent(this, SettingsActivity::class.java))
                true
            }
            R.id.action_map -> {
                openExternalUrl("https://sunders.uber.space/")
                true
            }
            R.id.action_log -> {
                startActivity(Intent(this, LogActivity::class.java))
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun toggleService() {
        if (ProximityService.isRunning) {
            stopService(Intent(this, ProximityService::class.java))
            notificationHelper.cancelAll()
        } else {
            if (!hasLocationPermission()) {
                pendingStartService = true
                requestLocationPermissions.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
                return
            }
            startProximityService()
        }
    }

    private fun startProximityService() {
        val intent = Intent(this, ProximityService::class.java)
        try {
            ContextCompat.startForegroundService(this, intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Unable to start scanning service: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun renderState(state: ProximityUiState) {
        val running = state.isRunning
        val powerColor = if (running) Color.parseColor("#4CAF50") else Color.parseColor("#F44336")

        ImageViewCompat.setImageTintList(btnPower, ColorStateList.valueOf(powerColor))
        ImageViewCompat.setImageTintList(btnPowerMain, ColorStateList.valueOf(Color.parseColor("#F44336")))
        btnPowerMain.visibility = if (running) View.GONE else View.VISIBLE

        if (!running) {
            tvNearest.visibility = View.GONE
            tvDistance.visibility = View.GONE
            tvTags.visibility = View.GONE
            ivArrow.animate().cancel()
            ivArrow.visibility = View.GONE
            hasArrowRotation = false
            lastDistanceFt = null
            return
        }

        tvNearest.visibility = View.VISIBLE

        val label = state.nearestLabel
        val distanceFt = state.distanceFt
        val bearing = state.bearing
        val cardinal = state.cardinal

        if (label == null || distanceFt == null || bearing == null || cardinal == null) {
            tvNearest.text = state.statusMessage
            tvDistance.visibility = View.GONE
            tvTags.visibility = View.GONE
            ivArrow.animate().cancel()
            ivArrow.visibility = View.GONE
            hasArrowRotation = false
            lastDistanceFt = null
            return
        }

        tvNearest.text = getString(R.string.nearest_device_format, label)
        tvDistance.visibility = View.VISIBLE
        tvDistance.text = String.format(
            Locale.US,
            "Distance: %.0fft, %.0f° (%s)",
            distanceFt,
            bearing,
            cardinal
        )

        if (state.nearestTags.isNotBlank()) {
            tvTags.visibility = View.VISIBLE
            tvTags.text = state.nearestTags
        } else {
            tvTags.visibility = View.GONE
        }

        ivArrow.visibility = View.VISIBLE
        lastDistanceFt = distanceFt
        setArrowColor(distanceFt)

        val relativeBearing = GeoUtils.normalizeDegrees(bearing - state.heading).toFloat()
        updateArrow(relativeBearing)
    }

    private fun updateArrow(targetBearing: Float) {
        if (!hasArrowRotation) {
            currentArrowRotation = targetBearing
            ivArrow.rotation = targetBearing
            hasArrowRotation = true
            return
        }
        val delta = GeoUtils.shortestAngleDelta(currentArrowRotation, targetBearing)
        if (kotlin.math.abs(delta) < 0.5f) return
        currentArrowRotation += delta
        ivArrow.animate()
            .rotation(currentArrowRotation)
            .setDuration(120)
            .start()
    }

    private fun setArrowColor(distanceFt: Double) {
        setArrowTint(notificationHelper.arrowColor(distanceFt))
    }

    private fun setArrowTint(color: Int) {
        ImageViewCompat.setImageTintList(ivArrow, ColorStateList.valueOf(color))
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun maybeRequestNotificationPermission() {
        if (hasRequestedNotificationPerm) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                hasRequestedNotificationPerm = true
                requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun showLocationPermissionDialog() {
        if (isFinishing || isDestroyed) return
        AlertDialog.Builder(this)
            .setTitle("Location Permission Required")
            .setMessage("DuckHunt needs location permission to detect nearby surveillance devices. Please grant location access in Settings.")
            .setPositiveButton("Open Settings") { _, _ ->
                try {
                    startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", packageName, null)
                        }
                    )
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(this, "Unable to open App Settings", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Dismiss", null)
            .show()
    }

    private fun openExternalUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "No browser app available to open map", Toast.LENGTH_SHORT).show()
        }
    }
}

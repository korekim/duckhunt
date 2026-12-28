package com.korekim.duckhunt.service

import android.Manifest
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.korekim.duckhunt.BuildConfig
import com.korekim.duckhunt.data.AlertStateTracker
import com.korekim.duckhunt.data.AlertTier
import com.korekim.duckhunt.data.OverpassParser
import com.korekim.duckhunt.data.PrefsManager
import com.korekim.duckhunt.data.SurveillanceNode
import com.korekim.duckhunt.ui.log.LogEntry
import com.korekim.duckhunt.util.GeoUtils
import com.korekim.duckhunt.util.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class ProximityUiState(
    val isRunning: Boolean = false,
    val statusMessage: String = "Stopped",
    val nearestLabel: String? = null,
    val nearestTags: String = "",
    val distanceFt: Double? = null,
    val bearing: Double? = null,
    val cardinal: String? = null,
    val heading: Float = 0f
)

class ProximityService : Service() {

    companion object {
        private const val TAG = "DuckHunt"
        const val ACTION_STOP = "com.korekim.duckhunt.action.STOP"

        private const val MIN_FETCH_RADIUS_METERS = 1_000.0
        private const val MAX_FETCH_RADIUS_METERS = 10_000.0
        private const val MIN_REFETCH_DISTANCE_METERS = 250.0
        private const val CACHE_TTL_MS = 5 * 60_000L
        private const val BASE_RETRY_MS = 10_000L
        private const val MAX_RETRY_MS = 60_000L
        private const val SENSOR_UI_MIN_INTERVAL_MS = 50L
        private const val NOTIFICATION_MIN_INTERVAL_MS = 1_000L
        private const val GPS_FRESHNESS_MS = 15_000L
        private const val LOW_PASS_ALPHA = 0.2f

        private val LOG_TIMESTAMP_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)

        private val httpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()
        }

        private val alertTracker = AlertStateTracker()

        private val _uiState = MutableStateFlow(ProximityUiState())
        val uiState: StateFlow<ProximityUiState> = _uiState.asStateFlow()

        val isRunning: Boolean
            get() = _uiState.value.isRunning

        fun clearLoggedNodes() {
            alertTracker.clearLoggedNodes()
        }
    }

    private lateinit var locationManager: LocationManager
    private lateinit var sensorManager: SensorManager
    private lateinit var prefsManager: PrefsManager
    private lateinit var notificationHelper: NotificationHelper
    private var wakeLock: PowerManager.WakeLock? = null

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private var isLocationRegistered = false
    private var isCompassRegistered = false

    private var lastLocation: Location? = null
    private var lastQueriedLocation: Location? = null
    private var lastFetchRadiusMeters = 0.0
    private var lastFetchAttemptMs = 0L
    private var lastFetchSuccessMs = 0L
    private var consecutiveFailures = 0
    private var isFetching = false

    private var cachedElements: List<SurveillanceNode> = emptyList()
    private var hasCompletedFetch = false

    private var currentHeading = 0f
    private var lastSensorUpdateMs = 0L
    private var hasGravity = false
    private var hasGeomagnetic = false
    private val gravity = FloatArray(3)
    private val geomagnetic = FloatArray(3)
    private val rotationMatrix = FloatArray(9)
    private val inclinationMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)

    private var lastNotifUpdateMs = 0L
    private var lastNotifNodeUid: String? = null
    private var lastNotifColor: Int? = null
    private var lastNotifDistanceFt = Double.NaN
    private var lastNotifRelativeBearing = Double.NaN

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val azimuthDeg: Float = when (event.sensor.type) {
                Sensor.TYPE_ROTATION_VECTOR -> {
                    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                    SensorManager.getOrientation(rotationMatrix, orientationAngles)
                    Math.toDegrees(orientationAngles[0].toDouble()).toFloat()
                }
                Sensor.TYPE_ACCELEROMETER -> {
                    if (event.values.size < 3) return
                    if (!hasGravity) {
                        System.arraycopy(event.values, 0, gravity, 0, 3)
                        hasGravity = true
                    } else {
                        for (i in 0..2) {
                            gravity[i] += LOW_PASS_ALPHA * (event.values[i] - gravity[i])
                        }
                    }
                    if (!hasGeomagnetic) return
                    if (!SensorManager.getRotationMatrix(rotationMatrix, inclinationMatrix, gravity, geomagnetic)) {
                        return
                    }
                    SensorManager.getOrientation(rotationMatrix, orientationAngles)
                    Math.toDegrees(orientationAngles[0].toDouble()).toFloat()
                }
                Sensor.TYPE_MAGNETIC_FIELD -> {
                    if (event.values.size < 3) return
                    if (!hasGeomagnetic) {
                        System.arraycopy(event.values, 0, geomagnetic, 0, 3)
                        hasGeomagnetic = true
                    } else {
                        for (i in 0..2) {
                            geomagnetic[i] += LOW_PASS_ALPHA * (event.values[i] - geomagnetic[i])
                        }
                    }
                    if (!hasGravity) return
                    if (!SensorManager.getRotationMatrix(rotationMatrix, inclinationMatrix, gravity, geomagnetic)) {
                        return
                    }
                    SensorManager.getOrientation(rotationMatrix, orientationAngles)
                    Math.toDegrees(orientationAngles[0].toDouble()).toFloat()
                }
                else -> return
            }

            val newHeading = GeoUtils.normalizeDegrees(azimuthDeg.toDouble()).toFloat()
            val nowMs = SystemClock.elapsedRealtime()
            val headingChanged = abs(GeoUtils.shortestAngleDelta(currentHeading, newHeading)) >= 1.0f
            if (!headingChanged || nowMs - lastSensorUpdateMs < SENSOR_UI_MIN_INTERVAL_MS) {
                return
            }

            currentHeading = newHeading
            lastSensorUpdateMs = nowMs
            lastLocation?.let { updateNearest(it, forceNotification = false) }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (!isBetterLocation(location, lastLocation)) return
            lastLocation = location
            updateNearest(location, forceNotification = false)
            maybeFetchSurveillanceNodes(location)
        }

        override fun onProviderDisabled(provider: String) {
            if (!hasAnyEnabledLocationProvider() && cachedElements.isEmpty()) {
                val msg = "Location disabled — enable GPS"
                _uiState.value = _uiState.value.copy(statusMessage = msg)
                notificationHelper.postStatusNotification(msg)
            }
        }

        override fun onProviderEnabled(provider: String) {
            if (lastLocation == null) {
                val msg = "Waiting for location fix..."
                _uiState.value = _uiState.value.copy(statusMessage = msg)
                notificationHelper.postStatusNotification(msg)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefsManager = PrefsManager(this)
        notificationHelper = NotificationHelper(this, prefsManager)
        notificationHelper.ensureNotificationChannels()
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        val powerManager = getSystemService(PowerManager::class.java)
        wakeLock = powerManager?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "DuckHunt::ProximityWakeLock"
        )?.apply {
            setReferenceCounted(false)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (!hasLocationPermission()) {
            Log.w(TAG, "Cannot start ProximityService without location permission")
            _uiState.value = ProximityUiState(isRunning = false, statusMessage = "Location permission required")
            stopSelf()
            return START_NOT_STICKY
        }

        // System START_STICKY background restart without background location permission is not allowed on Android 14+
        if (intent == null && !hasBackgroundLocationPermission()) {
            Log.w(TAG, "Skipping background restart without background location permission")
            stopSelf()
            return START_NOT_STICKY
        }

        val initialStatus = "Scanning for surveillance devices..."
        val notification = notificationHelper.buildStatusNotification(initialStatus)
        try {
            ServiceCompat.startForeground(
                this,
                NotificationHelper.NOTIFICATION_ID_PERSISTENT,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start foreground service: ${e.message}", e)
            _uiState.value = ProximityUiState(isRunning = false, statusMessage = "Failed to start service")
            stopSelf()
            return START_NOT_STICKY
        }

        if (!_uiState.value.isRunning) {
            _uiState.value = ProximityUiState(
                isRunning = true,
                statusMessage = initialStatus
            )
        }

        acquireWakeLock()
        startLocationUpdates()
        startCompass()

        return if (hasBackgroundLocationPermission()) START_STICKY else START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun acquireWakeLock() {
        val lock = wakeLock ?: return
        if (!lock.isHeld) {
            lock.acquire()
        }
    }

    private fun startLocationUpdates() {
        if (isLocationRegistered || !hasLocationPermission()) return

        val providers = locationManager.allProviders
        var registeredAny = false

        try {
            if (providers.contains(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    500L,
                    0f,
                    locationListener
                )
                registeredAny = true
            }
            if (providers.contains(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER,
                    2_000L,
                    5f,
                    locationListener
                )
                registeredAny = true
            }
        } catch (e: SecurityException) {
            Log.e(TAG, "Location permission revoked while registering updates: ${e.message}")
            stopSelf()
            return
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "Location provider unavailable: ${e.message}")
        }

        isLocationRegistered = registeredAny

        if (!hasAnyEnabledLocationProvider()) {
            val msg = "Location disabled — enable GPS"
            _uiState.value = _uiState.value.copy(statusMessage = msg)
            notificationHelper.postStatusNotification(msg)
        }

        seedLastKnownLocation(providers)
    }

    private fun seedLastKnownLocation(providers: List<String>) {
        if (lastLocation != null || !hasLocationPermission()) return
        var best: Location? = null
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            if (!providers.contains(provider)) continue
            val candidate = try {
                locationManager.getLastKnownLocation(provider)
            } catch (_: SecurityException) {
                null
            } ?: continue
            if (isBetterLocation(candidate, best)) {
                best = candidate
            }
        }
        if (best != null) {
            lastLocation = best
            maybeFetchSurveillanceNodes(best)
        }
    }

    private fun startCompass() {
        if (isCompassRegistered) return

        val rotationVector = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (rotationVector != null) {
            sensorManager.registerListener(sensorListener, rotationVector, SensorManager.SENSOR_DELAY_UI)
            isCompassRegistered = true
            return
        }

        val accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val mag = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
        if (accel != null && mag != null) {
            sensorManager.registerListener(sensorListener, accel, SensorManager.SENSOR_DELAY_UI)
            sensorManager.registerListener(sensorListener, mag, SensorManager.SENSOR_DELAY_UI)
            isCompassRegistered = true
        }
    }

    private fun desiredFetchRadiusMeters(): Double {
        val outerMeters = GeoUtils.feetToMeters(prefsManager.getAlertThresholds().outerFt)
        return max(MIN_FETCH_RADIUS_METERS, outerMeters * 1.5)
            .coerceAtMost(MAX_FETCH_RADIUS_METERS)
    }

    private fun maybeFetchSurveillanceNodes(location: Location) {
        if (isFetching) return

        val nowMs = SystemClock.elapsedRealtime()
        val desiredRadius = desiredFetchRadiusMeters()
        val lastQueried = lastQueriedLocation

        val movedFarEnough = lastQueried == null ||
            lastQueried.distanceTo(location) >= max(MIN_REFETCH_DISTANCE_METERS, lastFetchRadiusMeters * 0.35)
        val radiusExpanded = desiredRadius > lastFetchRadiusMeters * 1.1
        val cacheExpired = lastFetchSuccessMs > 0L && (nowMs - lastFetchSuccessMs >= CACHE_TTL_MS)

        if (!movedFarEnough && !radiusExpanded && !cacheExpired) return

        val backoffMs = if (consecutiveFailures > 0) {
            min(MAX_RETRY_MS, BASE_RETRY_MS * (1L shl min(consecutiveFailures - 1, 3)))
        } else {
            val minNormalInterval = if (location.speed > 11.2f) 3_000L else BASE_RETRY_MS
            minNormalInterval
        }

        if (lastFetchAttemptMs > 0L && nowMs - lastFetchAttemptMs < backoffMs) return

        lastFetchAttemptMs = nowMs
        scope.launch { fetchNearest(location, desiredRadius) }
    }

    private fun updateNearest(myLoc: Location, forceNotification: Boolean) {
        if (cachedElements.isEmpty()) {
            if (hasCompletedFetch) {
                val msg = "No surveillance devices nearby"
                if (_uiState.value.nearestLabel != null || _uiState.value.statusMessage != msg) {
                    _uiState.value = ProximityUiState(
                        isRunning = true,
                        statusMessage = msg,
                        heading = currentHeading
                    )
                    notificationHelper.postStatusNotification(msg)
                }
            }
            return
        }

        var nearest: SurveillanceNode? = null
        var minDistMeters = Double.MAX_VALUE
        val allDistancesFt = HashMap<String, Double>(cachedElements.size)

        for (element in cachedElements) {
            val distMeters = GeoUtils.haversineMeters(
                myLoc.latitude,
                myLoc.longitude,
                element.lat,
                element.lon
            )
            allDistancesFt[element.uid] = GeoUtils.metersToFeet(distMeters)
            if (distMeters < minDistMeters) {
                minDistMeters = distMeters
                nearest = element
            }
        }

        nearest ?: return
        val distanceFt = GeoUtils.metersToFeet(minDistMeters)
        val bearing = GeoUtils.bearingDegrees(myLoc.latitude, myLoc.longitude, nearest.lat, nearest.lon)
        val cardinal = GeoUtils.bearingToCardinal(bearing)
        val displayLabel = nearest.displayLabel

        _uiState.value = ProximityUiState(
            isRunning = true,
            statusMessage = "Tracking nearby devices",
            nearestLabel = displayLabel,
            nearestTags = nearest.formattedTags,
            distanceFt = distanceFt,
            bearing = bearing,
            cardinal = cardinal,
            heading = currentHeading
        )

        val thresholds = prefsManager.getAlertThresholds()
        val alertEvent = alertTracker.evaluate(
            nodeUid = nearest.uid,
            distanceFt = distanceFt,
            thresholds = thresholds,
            allNodeDistancesFt = allDistancesFt
        )

        if (alertEvent != null) {
            if (alertEvent.shouldLogEncounter) {
                logCameraEncounter(displayLabel, nearest.lat, nearest.lon, nearest.formattedTags)
            }
            val title = when (alertEvent.tier) {
                AlertTier.CRITICAL -> "🔴 License plate most likely read"
                AlertTier.WARNING -> "🟡 Approaching — ${thresholds.warningFt.toInt()}ft"
                AlertTier.OUTER -> "⚠️ Surveillance device nearby"
                AlertTier.NONE -> null
            }
            if (title != null) {
                notificationHelper.postProximityAlert(
                    distanceFt = distanceFt,
                    bearing = bearing,
                    cardinal = cardinal,
                    label = displayLabel,
                    title = title
                )
            }
        }

        maybePostPersistentNotification(
            nodeUid = nearest.uid,
            distanceFt = distanceFt,
            bearing = bearing,
            cardinal = cardinal,
            label = displayLabel,
            location = myLoc,
            force = forceNotification
        )
    }

    private fun maybePostPersistentNotification(
        nodeUid: String,
        distanceFt: Double,
        bearing: Double,
        cardinal: String,
        label: String,
        location: Location,
        force: Boolean
    ) {
        val nowMs = SystemClock.elapsedRealtime()
        val color = notificationHelper.arrowColor(distanceFt)
        val relativeBearing = GeoUtils.normalizeDegrees(bearing - currentHeading)

        val nodeChanged = nodeUid != lastNotifNodeUid
        val colorChanged = color != lastNotifColor
        val intervalPassed = nowMs - lastNotifUpdateMs >= NOTIFICATION_MIN_INTERVAL_MS
        val distanceDelta = if (lastNotifDistanceFt.isNaN()) Double.MAX_VALUE else abs(distanceFt - lastNotifDistanceFt)
        val bearingDelta = if (lastNotifRelativeBearing.isNaN()) {
            Double.MAX_VALUE
        } else {
            abs(GeoUtils.shortestAngleDelta(lastNotifRelativeBearing.toFloat(), relativeBearing.toFloat()).toDouble())
        }

        val shouldUpdate = force || nodeChanged || colorChanged ||
            (intervalPassed && (distanceDelta >= 3.0 || bearingDelta >= 3.0))

        if (!shouldUpdate) return

        lastNotifUpdateMs = nowMs
        lastNotifNodeUid = nodeUid
        lastNotifColor = color
        lastNotifDistanceFt = distanceFt
        lastNotifRelativeBearing = relativeBearing

        notificationHelper.postPersistentNotification(
            distanceFt = distanceFt,
            bearing = bearing,
            cardinal = cardinal,
            typeLabel = label,
            currentHeading = currentHeading,
            lastLocation = location
        )
    }

    private suspend fun fetchNearest(myLoc: Location, radiusMeters: Double) {
        isFetching = true
        try {
            val bbox = GeoUtils.boundingBox(myLoc.latitude, myLoc.longitude, radiusMeters)
            val query = String.format(
                Locale.US,
                "[out:json][timeout:25];nwr[\"man_made\"=\"surveillance\"](%.6f,%.6f,%.6f,%.6f);out center tags;",
                bbox.south,
                bbox.west,
                bbox.north,
                bbox.east
            )

            val parsedNodes: List<SurveillanceNode>? = withContext(Dispatchers.IO) {
                try {
                    val encodedQuery = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
                    val body = "data=$encodedQuery"
                        .toRequestBody("application/x-www-form-urlencoded".toMediaType())
                    val request = Request.Builder()
                        .url("https://overpass-api.de/api/interpreter")
                        .header(
                            "User-Agent",
                            "DuckHunt/${BuildConfig.VERSION_NAME} (https://github.com/korekim/duckhunt)"
                        )
                        .post(body)
                        .build()

                    prefsManager.incrementQueryCount()

                    httpClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            Log.w(TAG, "Overpass API HTTP ${response.code}: ${response.message}")
                            return@withContext null
                        }
                        val responseBody = response.body.string()
                        OverpassParser.parseResponse(responseBody)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Overpass fetch error: ${e::class.simpleName}: ${e.message}")
                    null
                }
            }

            if (parsedNodes == null) {
                consecutiveFailures++
                if (cachedElements.isEmpty()) {
                    val msg = "Overpass API error — retrying..."
                    _uiState.value = _uiState.value.copy(statusMessage = msg)
                    notificationHelper.postStatusNotification(msg)
                }
                return
            }

            consecutiveFailures = 0
            hasCompletedFetch = true
            lastQueriedLocation = myLoc
            lastFetchRadiusMeters = radiusMeters
            lastFetchSuccessMs = SystemClock.elapsedRealtime()
            cachedElements = parsedNodes

            updateNearest(lastLocation ?: myLoc, forceNotification = true)
        } finally {
            isFetching = false
        }
    }

    private fun logCameraEncounter(label: String, lat: Double, lon: Double, formattedTags: String) {
        val timestamp = LocalDateTime.now().format(LOG_TIMESTAMP_FORMAT)
        prefsManager.appendLogEntry(
            LogEntry(
                timestamp = timestamp,
                label = label,
                lat = lat,
                lon = lon,
                tags = formattedTags
            )
        )
    }

    private fun isBetterLocation(candidate: Location, currentBest: Location?): Boolean {
        if (currentBest == null) return true

        val timeDeltaMs = candidate.time - currentBest.time
        val isSignificantlyNewer = timeDeltaMs > GPS_FRESHNESS_MS
        val isSignificantlyOlder = timeDeltaMs < -GPS_FRESHNESS_MS
        val isNewer = timeDeltaMs > 0L

        if (isSignificantlyNewer) return true
        if (isSignificantlyOlder) return false

        val isFromSameProvider = candidate.provider == currentBest.provider
        if (isFromSameProvider) return isNewer

        val candidateIsGps = candidate.provider == LocationManager.GPS_PROVIDER
        val currentIsGps = currentBest.provider == LocationManager.GPS_PROVIDER
        if (candidateIsGps && !currentIsGps) return true
        if (!candidateIsGps && currentIsGps) return false

        val accuracyDelta = candidate.accuracy - currentBest.accuracy
        return accuracyDelta < 0f || (isNewer && accuracyDelta <= 50f)
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun hasBackgroundLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun hasAnyEnabledLocationProvider(): Boolean {
        return try {
            locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        } catch (_: Exception) {
            false
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isLocationRegistered) {
            try {
                locationManager.removeUpdates(locationListener)
            } catch (_: Exception) {
            }
            isLocationRegistered = false
        }
        if (isCompassRegistered) {
            sensorManager.unregisterListener(sensorListener)
            isCompassRegistered = false
        }
        wakeLock?.let { lock ->
            if (lock.isHeld) lock.release()
        }
        scope.cancel()
        alertTracker.reset()
        notificationHelper.cancelAll()
        _uiState.value = ProximityUiState(isRunning = false, statusMessage = "Stopped")
    }
}

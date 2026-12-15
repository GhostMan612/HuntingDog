// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.*
import android.location.*
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.huntingdog.data.vault.VaultDatabase
import com.huntingdog.data.vault.VaultKeyStore
import java.time.LocalDate
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class FieldTelemetry(
    val gnssState: String = "STOPPED",
    val latitude: Double? = null, val longitude: Double? = null,
    val accuracyMeters: Float? = null, val fixAgeMs: Long? = null, val satellitesUsed: Int = 0,
    val magneticHeadingDeg: Double? = null, val trueHeadingDeg: Double? = null,
    val declinationDeg: Double? = null, val headingAccuracy: String = "UNAVAILABLE",
    val pressureHpa: Double? = null, val pressureSensorPresent: Boolean = false,
    val pressure: PressureAnalysis = PressureAnalysis(PressureTrend.UNAVAILABLE, null, 0, "Not collecting"),
    val solunar: SolunarResult? = null,
    val keySecurity: KeySecurityInfo = KeySecurityInfo("UNAVAILABLE", null, false)
)

data class SensorRegistrations(val activeSession: Boolean = false, val sensors: Int = 0, val location: Boolean = false, val gnss: Boolean = false)

internal fun deriveGnssState(
    fine: Boolean,
    coarse: Boolean,
    hasGps: Boolean,
    gpsEnabled: Boolean,
    hasLocation: Boolean,
    fresh: Boolean
): String = when {
    // A-P3-9: provider state is evaluated before the permission tier. The old
    // order reported coarse-only + GPS disabled as COARSE_ONLY rather than
    // DISABLED/NO_GPS_PROVIDER — a diagnostic mislabel.
    !hasGps -> "NO_GPS_PROVIDER"
    !gpsEnabled -> "DISABLED"
    !fine && !coarse -> "PERMISSION_REQUIRED"
    !fine -> "COARSE_ONLY"
    !hasLocation -> "SEARCHING"
    !fresh -> "STALE"
    else -> "FIX"
}

// Plan A (A-P2-14): the book's acceptFix gate, as plain values so it is
// JVM-testable without android.location. A fix is accepted only when it is
// in range, accurate to 25 m or better, moved at least 5 m from the previous
// accepted fix, plausible in speed (55 m/s cap), and stamped after it.
// Unknown accuracy fails closed. Spike fixes must never reach an SOS pack.
internal data class FixSample(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float?,
    val elapsedRealtimeNanos: Long
)

internal const val ACCEPT_FIX_MAX_ACCURACY_METERS = 25f
internal const val ACCEPT_FIX_MIN_DISTANCE_METERS = 5.0
internal const val ACCEPT_FIX_MAX_SPEED_METERS_PER_SECOND = 55.0
// P3-j: the accuracy ceiling for a coarse (network-provider) fix. Network
// fixes are far less accurate than GPS; 500 m keeps them usable for the map
// and telemetry while the distance/speed plausibility gates still apply.
internal const val ACCEPT_COARSE_FIX_MAX_ACCURACY_METERS = 500f

internal fun haversineDistanceMeters(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Double {
    val earthRadiusMeters = 6_371_000.0
    val dLat = Math.toRadians(toLat - fromLat)
    val dLon = Math.toRadians(toLon - fromLon)
    val a = sin(dLat / 2) * sin(dLat / 2) +
        cos(Math.toRadians(fromLat)) * cos(Math.toRadians(toLat)) * sin(dLon / 2) * sin(dLon / 2)
    return 2 * earthRadiusMeters * asin(sqrt(a.coerceIn(0.0, 1.0)))
}

// HD-15: one fix answers two separate questions. "Movement" decides whether
// the anchor (and therefore the coordinate an SOS pack carries) may move;
// "observation" decides whether the position is still known to be current.
// A stationary but accurate fix fails the 5 m movement gate yet remains a
// trustworthy observation, so freshness must not age out while updates keep
// arriving. Both answers keep the range, accuracy, monotonic-time and speed
// checks; only movement also requires the 5 m step.
internal data class FixAssessment(
    val trustworthyObservation: Boolean,
    val acceptedMovement: Boolean
)

internal fun assessFix(
    previous: FixSample?,
    candidate: FixSample,
    maxAccuracyMeters: Float = ACCEPT_FIX_MAX_ACCURACY_METERS,
    // An out-of-order callback older than the latest observation must not
    // move the anchor (or the published coordinate) backwards.
    notBeforeNanos: Long? = null
): FixAssessment {
    if (!candidate.latitude.isFinite() || candidate.latitude !in -90.0..90.0 ||
        !candidate.longitude.isFinite() || candidate.longitude !in -180.0..180.0) {
        return FixAssessment(trustworthyObservation = false, acceptedMovement = false)
    }
    val accuracy = candidate.accuracyMeters ?: return FixAssessment(false, false)
    if (!accuracy.isFinite() || accuracy > maxAccuracyMeters) return FixAssessment(false, false)
    if (notBeforeNanos != null && candidate.elapsedRealtimeNanos < notBeforeNanos) {
        return FixAssessment(trustworthyObservation = false, acceptedMovement = false)
    }
    val prev = previous ?: return FixAssessment(trustworthyObservation = true, acceptedMovement = true)
    val dtSeconds = (candidate.elapsedRealtimeNanos - prev.elapsedRealtimeNanos) / 1_000_000_000.0
    if (dtSeconds <= 0.0) return FixAssessment(false, false)
    val distanceMeters = haversineDistanceMeters(prev.latitude, prev.longitude, candidate.latitude, candidate.longitude)
    if (distanceMeters / dtSeconds > ACCEPT_FIX_MAX_SPEED_METERS_PER_SECOND) return FixAssessment(false, false)
    return FixAssessment(
        trustworthyObservation = true,
        acceptedMovement = distanceMeters >= ACCEPT_FIX_MIN_DISTANCE_METERS
    )
}

internal fun acceptFix(previous: FixSample?, candidate: FixSample, maxAccuracyMeters: Float = ACCEPT_FIX_MAX_ACCURACY_METERS): Boolean =
    assessFix(previous, candidate, maxAccuracyMeters).acceptedMovement

// HD-15: the published fix age follows the last trustworthy OBSERVATION, not
// the movement anchor. Only a real location callback advances the observation
// timestamp, so the one-second publisher tick can never revive an old point.
// A null observation fails closed (stale); clock skew clamps to zero.
internal fun observedFixAgeMs(nowElapsedNanos: Long, observedAtElapsedNanos: Long?): Long? =
    observedAtElapsedNanos?.let { ((nowElapsedNanos - it) / 1_000_000L).coerceAtLeast(0L) }

internal fun isFixFresh(ageMs: Long?, maxAgeMs: Long = MAX_USABLE_FIX_AGE_MS): Boolean =
    ageMs != null && ageMs <= maxAgeMs

// An out-of-order callback must never move the observation time backwards.
internal fun advanceObservationNanos(previous: Long?, candidate: Long): Long =
    if (previous == null || candidate > previous) candidate else previous

// A-P3-37: the book's circular EMA. Heading is an angle — naive linear
// averaging of 359° and 1° snaps to 180°. Average on the unit circle (atan2
// of the blended sin/cos) so the wrap is handled; the wind-cone bearing
// inherits the smoothed heading instead of the jitter.
internal const val HEADING_EMA_ALPHA = 0.2

internal fun circularEmaHeading(previous: Double?, degrees: Double, alpha: Double = HEADING_EMA_ALPHA): Double {
    val current = (degrees + 360) % 360
    val prev = previous ?: return current
    val s = (1 - alpha) * sin(Math.toRadians(prev)) + alpha * sin(Math.toRadians(current))
    val c = (1 - alpha) * cos(Math.toRadians(prev)) + alpha * cos(Math.toRadians(current))
    return (Math.toDegrees(atan2(s, c)) + 360) % 360
}

@OptIn(ExperimentalCoroutinesApi::class)
class FieldSensorRepository(context: Context, scope: CoroutineScope) {
    private val application = context.applicationContext
    private val foreground = MutableStateFlow(false)
    private val permissionsGeneration = MutableStateFlow(0)
    private val registrationsMutable = MutableStateFlow(SensorRegistrations())
    val registrations = registrationsMutable.asStateFlow()
    private val pressureHistory = ArrayDeque<PressureReading>()

    val telemetry: StateFlow<FieldTelemetry> = combine(foreground, permissionsGeneration) { active, _ -> active }
        .flatMapLatest { if (it) readings() else flowOf(FieldTelemetry()) }
        .stateIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 0, replayExpirationMillis = 0), FieldTelemetry())

    fun setForeground(active: Boolean) { foreground.value = active }
    fun refreshPermissions() { permissionsGeneration.value++ }

    private fun readings(): Flow<FieldTelemetry> = callbackFlow {
        val sensors = application.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val locations = application.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val handler = Handler(Looper.getMainLooper())
        val sessionStartedNanos = SystemClock.elapsedRealtimeNanos()
        val strongBoxAdvertised = Build.VERSION.SDK_INT >= 28 &&
            application.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        val pressureSensor = sensors.getDefaultSensor(Sensor.TYPE_PRESSURE)
        val rotation = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val accelerometer = if (rotation == null) sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) else null
        val magnetometer = if (rotation == null) sensors.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) else null
        var registeredSensors = 0
        var locationRegistered = false
        var gnssRegistered = false
        var fix: Location? = null
        var lastAcceptedFix: FixSample? = null
        // HD-15: the newest trustworthy observation, independent of the 5 m
        // movement anchor above. Freshness follows this, not lastAcceptedFix.
        var lastObservationElapsedNanos: Long? = null
        var satellites = 0
        var heading: Double? = null
        var headingAccuracy = SensorManager.SENSOR_STATUS_UNRELIABLE
        var pressure: Double? = null
        var acceleration: FloatArray? = null
        var magnetic: FloatArray? = null
        var lastPublishedNanos = 0L
        var solarKey: Triple<Int, Int, Long>? = null
        var solunar: SolunarResult? = null
        var security = withContext(Dispatchers.IO) {
            runCatching { VaultKeyStore(application, VaultDatabase.NAME).securityInfo() }
                .getOrDefault(KeySecurityInfo("UNAVAILABLE", null, strongBoxAdvertised))
        }
        val fine = ContextCompat.checkSelfPermission(application, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(application, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasGps = locations.allProviders.contains(LocationManager.GPS_PROVIDER)

        fun publish(force: Boolean = false) {
            val elapsed = SystemClock.elapsedRealtimeNanos()
            if (!force && elapsed - lastPublishedNanos < 250_000_000) return
            lastPublishedNanos = elapsed
            val now = System.currentTimeMillis()
            val location = fix
            // HD-15: age is measured from the last trustworthy observation, so
            // a stationary user stays current while fixes keep arriving.
            val age = if (location != null) observedFixAgeMs(elapsed, lastObservationElapsedNanos) else null
            val fresh = isFixFresh(age)
            val gnssState = deriveGnssState(
                fine = fine,
                coarse = coarse,
                hasGps = hasGps,
                gpsEnabled = runCatching { locations.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false),
                hasLocation = location != null,
                fresh = fresh
            )
            val declination = if (location != null && fresh) GeomagneticField(location.latitude.toFloat(), location.longitude.toFloat(),
                (if (location.hasAltitude() && location.altitude.isFinite()) location.altitude else 0.0).toFloat(), now).declination.toDouble() else null
            if (location != null && fresh) {
                val day = LocalDate.now().toEpochDay()
                val key = Triple((location.latitude * 100).roundToInt(), (location.longitude * 100).roundToInt(), day)
                if (key != solarKey) {
                    solunar = SolunarCalculator.calculate(location.latitude, location.longitude, day)
                    solarKey = key
                }
            }
            trySend(FieldTelemetry(gnssState, location?.latitude, location?.longitude,
                location?.takeIf { it.hasAccuracy() }?.accuracy, age, satellites,
                heading, if (heading != null && declination != null && headingAccuracy >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM)
                    (heading!! + declination + 360) % 360 else null, declination,
                when (headingAccuracy) {
                    SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> "HIGH"
                    SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> "MEDIUM"
                    SensorManager.SENSOR_STATUS_ACCURACY_LOW -> "LOW"
                    else -> if (heading == null) "UNAVAILABLE" else "UNRELIABLE"
                },
                pressure, pressureSensor != null,
                BarometerTrendAnalyzer.analyze(pressureHistory.toList(), now, pressureSensor != null),
                if (fresh) solunar else null, security))
        }
        fun orientation(matrix: FloatArray) {
            val remapped = FloatArray(9)
            @Suppress("DEPRECATION")
            val displayRotation = (application.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation
            val axes = when (displayRotation) {
                Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
            }
            if (SensorManager.remapCoordinateSystem(matrix, axes.first, axes.second, remapped)) {
                val radians = SensorManager.getOrientation(remapped, FloatArray(3))[0]
                val degrees = Math.toDegrees(radians.toDouble())
                // A-P3-37: circular EMA, not the raw per-event heading.
                if (degrees.isFinite()) heading = circularEmaHeading(heading, degrees)
            }
        }
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
                if (sensor?.type == Sensor.TYPE_ROTATION_VECTOR || sensor?.type == Sensor.TYPE_MAGNETIC_FIELD) headingAccuracy = accuracy
            }
            override fun onSensorChanged(event: SensorEvent) {
                when (event.sensor.type) {
                    Sensor.TYPE_PRESSURE -> {
                        val value = event.values[0].toDouble()
                        if (value.isFinite() && value in 300.0..1100.0) {
                            pressure = value
                            val now = System.currentTimeMillis()
                            if (pressureHistory.lastOrNull()?.timestampMs?.let { it > now } == true) pressureHistory.clear()
                            while (pressureHistory.firstOrNull()?.timestampMs?.let { now - it > BarometerTrendAnalyzer.WINDOW_MS } == true) pressureHistory.removeFirst()
                            if (pressureHistory.lastOrNull()?.timestampMs?.let { now - it >= 60_000 } != false) {
                                pressureHistory.addLast(PressureReading(now, value))
                            }
                        }
                    }
                    Sensor.TYPE_ROTATION_VECTOR -> {
                        headingAccuracy = event.accuracy
                        val matrix = FloatArray(9)
                        SensorManager.getRotationMatrixFromVector(matrix, event.values)
                        orientation(matrix)
                    }
                    Sensor.TYPE_ACCELEROMETER -> acceleration = event.values.copyOf(3)
                    Sensor.TYPE_MAGNETIC_FIELD -> { magnetic = event.values.copyOf(3); headingAccuracy = event.accuracy }
                }
                if (rotation == null && acceleration != null && magnetic != null) {
                    val matrix = FloatArray(9)
                    if (SensorManager.getRotationMatrix(matrix, null, acceleration, magnetic)) orientation(matrix)
                }
                publish()
            }
        }
        val locationListener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                @Suppress("DEPRECATION")
                val mock = if (Build.VERSION.SDK_INT >= 31) location.isMock else location.isFromMockProvider
                // P3-j: a coarse-only grant never yielded a fix — only GPS was
                // requested and the listener filtered to GPS_PROVIDER. Accept
                // the network provider too when there is no fine grant.
                val coarseFix = !fine && coarse && location.provider == LocationManager.NETWORK_PROVIDER
                if (!mock && location.elapsedRealtimeNanos >= sessionStartedNanos &&
                    (location.provider == LocationManager.GPS_PROVIDER || coarseFix) && location.latitude.isFinite() &&
                    location.latitude in -90.0..90.0 && location.longitude.isFinite() && location.longitude in -180.0..180.0) {
                    val sample = FixSample(
                        location.latitude, location.longitude,
                        location.takeIf { it.hasAccuracy() }?.accuracy,
                        location.elapsedRealtimeNanos
                    )
                    // A-P2-14: reject spike / jitter / implausible fixes here, before
                    // they can become the coordinates an SOS pack carries.
                    // P3-j: network fixes use the coarse accuracy ceiling; the
                    // distance/speed plausibility gates still apply. A coarse
                    // fix can never enter an SOS pack: createMeshSos requires
                    // gnssState FIX, which a coarse-only grant cannot reach.
                    // HD-15: a fix that passes every gate except the 5 m step is
                    // still an observation: it refreshes freshness without
                    // moving the anchor or the published coordinate.
                    val assessment = if (coarseFix) assessFix(
                        lastAcceptedFix, sample, ACCEPT_COARSE_FIX_MAX_ACCURACY_METERS,
                        notBeforeNanos = lastObservationElapsedNanos
                    ) else assessFix(lastAcceptedFix, sample, notBeforeNanos = lastObservationElapsedNanos)
                    if (assessment.trustworthyObservation) {
                        lastObservationElapsedNanos = advanceObservationNanos(lastObservationElapsedNanos, sample.elapsedRealtimeNanos)
                        if (assessment.acceptedMovement) {
                            lastAcceptedFix = sample
                            fix = Location(location)
                            publish(true)
                        } else {
                            publish()
                        }
                    }
                }
            }
            override fun onProviderEnabled(provider: String) { publish(true) }
            override fun onProviderDisabled(provider: String) {
                if (provider == LocationManager.GPS_PROVIDER) {
                    fix = null; lastAcceptedFix = null; lastObservationElapsedNanos = null; satellites = 0
                }
                // P3-j: same for a coarse (network) fix when its provider dies.
                if (provider == LocationManager.NETWORK_PROVIDER && fix?.provider == LocationManager.NETWORK_PROVIDER) {
                    fix = null; lastAcceptedFix = null; lastObservationElapsedNanos = null
                }
                publish(true)
            }
            @Deprecated("Legacy location callback")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        val gnss = object : GnssStatus.Callback() {
            override fun onStopped() { satellites = 0; publish(true) }
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                satellites = (0 until status.satelliteCount).count(status::usedInFix)
                publish()
            }
        }
        try {
            listOfNotNull(rotation, accelerometer, magnetometer, pressureSensor).forEach {
                if (sensors.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI, handler)) registeredSensors++
            }
            if (fine && hasGps) {
                try {
                    locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, locationListener, Looper.getMainLooper())
                    locationRegistered = true
                    gnssRegistered = locations.registerGnssStatusCallback(gnss, handler)
                } catch (_: SecurityException) { }
            } else if (coarse) {
                // P3-j: a coarse-only grant never yielded a fix — only GPS was
                // requested. Request the network provider so a coarse grant
                // produces a (coarse) fix for the map and telemetry.
                try {
                    locations.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 1000L, 0f, locationListener, Looper.getMainLooper())
                    locationRegistered = true
                } catch (_: SecurityException) { }
            }
            registrationsMutable.value = SensorRegistrations(true, registeredSensors, locationRegistered, gnssRegistered)
            publish(true)
            val ticker = launch {
                while (isActive) {
                    delay(1000)
                    if (security.level == "UNAVAILABLE") security = withContext(Dispatchers.IO) {
                        runCatching { VaultKeyStore(application, VaultDatabase.NAME).securityInfo() }.getOrDefault(security)
                    }
                    publish(true)
                }
            }
            awaitClose {
                ticker.cancel()
                sensors.unregisterListener(listener)
                if (locationRegistered) {
                    // P3-i: the old code swallowed removeUpdates failures in
                    // runCatching, so a listener that was never removed was
                    // invisible. Log the failure instead.
                    runCatching { locations.removeUpdates(locationListener) }
                        .onFailure { Log.w("FieldSensors", "removeUpdates failed during sensor stop", it) }
                }
                if (gnssRegistered) runCatching { locations.unregisterGnssStatusCallback(gnss) }
                registrationsMutable.value = SensorRegistrations()
            }
        } finally {
            sensors.unregisterListener(listener)
            if (locationRegistered) {
                // P3-i: see awaitClose above — a failed removeUpdates must not
                // be silent.
                runCatching { locations.removeUpdates(locationListener) }
                    .onFailure { Log.w("FieldSensors", "removeUpdates failed during sensor stop", it) }
            }
            if (gnssRegistered) runCatching { locations.unregisterGnssStatusCallback(gnss) }
            registrationsMutable.value = SensorRegistrations()
        }
    }.flowOn(Dispatchers.Main.immediate).conflate()
}

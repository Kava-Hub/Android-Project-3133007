package com.example.fitness_tracker.sensors

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.*
import android.location.*
import android.os.SystemClock
import com.example.fitness_tracker.data.WorkoutType
import kotlin.math.sqrt

// Listen to the phone's motion and location callbacks and pass usable readings to the workout filter.
internal class WorkoutSensors(
    context: Context, private val type: WorkoutType, val filter: MotionFilter,
    private val resolveCity: Boolean = false, private val onCity: (String) -> Unit = {},
) : SensorEventListener, LocationListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val locations = context.getSystemService(LocationManager::class.java)
    private val app = context.applicationContext
    private var listeningForLocation = false
    private var cityLookupAt = -60_000L
    private var cityResolved = false
    private var locationGeneration = 0
    private var previous: Location? = null
    private var lastPressureMs = -10000L
    private var altitudeSource: String? = null
    private val accuracyByType = mutableMapOf<Int, Int>()
    private val startedAt = SystemClock.elapsedRealtime()

    fun start(): String {
        filter.tick(startedAt)
        val names = mutableListOf<String>()
        // Use installed sensors only
        for ((kind, label) in listOf(Sensor.TYPE_ACCELEROMETER to "accelerometer",
            Sensor.TYPE_GYROSCOPE to "gyroscope", Sensor.TYPE_PRESSURE to "barometer")) {
            if (kind == Sensor.TYPE_PRESSURE && type !in listOf(WorkoutType.Walk, WorkoutType.Run)) continue
            val sensor = sensors?.getDefaultSensor(kind) ?: continue
            // Request motion readings every 50 ms and slower pressure readings every 500 ms.
            val periodUs = if (kind == Sensor.TYPE_PRESSURE) 500_000 else 50_000
            if (sensors.registerListener(this, sensor, periodUs, 200_000)) {
                names += label
            }
        }
        return names.joinToString().ifEmpty { "No motion sensors available" }
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
        // Save accuracy for this sensor only.
        accuracyByType[sensor.type] = accuracy
    }

    override fun onSensorChanged(event: SensorEvent) {
        // Ignore stale samples before reading the appropriate axes.
        val sensor = event.sensor
        if (accuracyByType[sensor.type] == SensorManager.SENSOR_STATUS_UNRELIABLE ||
            event.accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE) return
        val ms = event.timestamp / 1_000_000
        if (ms < startedAt) return
        val values = event.values
        val resolution = sensor.resolution.toDouble()
        when (sensor.type) {
            Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GYROSCOPE -> {
                if (values.size < 3) return
                // The vector magnitude gives the same reading in any phone orientation.
                val (x, y, z) = values
                val magnitude = sqrt(x.toDouble() * x + y.toDouble() * y + z.toDouble() * z)
                if (!magnitude.isFinite()) return
                if (sensor.type == Sensor.TYPE_ACCELEROMETER) filter.acceleration(ms, magnitude, resolution)
                else filter.gyro(ms, magnitude, resolution)
            }
            Sensor.TYPE_PRESSURE -> {
                // Convert the scalar pressure and its resolution to relative height in metres.
                val pressure = values.firstOrNull() ?: return
                if (!pressure.isFinite() || pressure <= 0) return
                val height = SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, pressure)
                val heightResolution = resolution * 8430 / pressure
                if (heightResolution > 2.0) return
                lastPressureMs = ms
                recordElevation("pressure", ms, height.toDouble(), heightResolution)
            }
        }
    }

    fun enableLocation(): String {
        // Approximate location uses the network, precise location uses GPS.
        val precise = app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = app.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!type.outdoors || (!precise && !coarse)) return "Location permission unavailable"
        val providers = if (precise) listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            else listOf(LocationManager.NETWORK_PROVIDER)
        val provider = providers.firstOrNull { locations?.isProviderEnabled(it) == true }
            ?: return "Location provider unavailable"
        return try {
            locations?.requestLocationUpdates(provider, 5000L, 3f, this)
            listeningForLocation = true
            if (provider == LocationManager.GPS_PROVIDER) "GPS On"
            else "Network Location On"
        } catch (_: SecurityException) {
            "Location Permission Unavailable"
        }
    }

    override fun onLocationChanged(fix: Location) {
        if (!listeningForLocation) return
        val ms = fix.elapsedRealtimeNanos / 1_000_000
        if (ms < startedAt || SystemClock.elapsedRealtime() - ms !in 0..15000) return
        // Look up the city for the session. Ignore a late reply if location was switched off in the meantime.
        if (resolveCity && !cityResolved && ms - cityLookupAt >= 60_000 && Geocoder.isPresent()) {
            cityLookupAt = ms
            val generation = locationGeneration
            Geocoder(app).getFromLocation(fix.latitude, fix.longitude, 1) { addresses ->
                val name = addresses.firstOrNull()?.locality
                app.mainExecutor.execute {
                    if (listeningForLocation && generation == locationGeneration && !name.isNullOrBlank()) {
                        cityResolved = true
                        onCity(name)
                    }
                }
            }
        }
        if (!fix.hasAccuracy() || fix.accuracy !in 0f..35f) return
        val last = previous
        if (last != null && ms <= last.elapsedRealtimeNanos / 1_000_000) return
        // Use accurate GPS height only when a recent barometer reading is unavailable.
        if (ms - lastPressureMs > 3000 && fix.hasAltitude() && fix.hasVerticalAccuracy() && fix.verticalAccuracyMeters in 0f..2f) {
            recordElevation("GPS", ms, fix.altitude, fix.verticalAccuracyMeters.toDouble())
        }
        val seconds = last?.let { (fix.elapsedRealtimeNanos - it.elapsedRealtimeNanos) / 1e9 }
        // Use the first fix after a gap as a new starting point so the gap adds no distance.
        if (last == null || seconds == null || seconds > 60) {
            filter.gpsAnchor()
            previous = fix
        } else if (filter.gpsSegment(last.distanceTo(fix).toDouble(), seconds, maxOf(last.accuracy, fix.accuracy).toDouble(), ms)) {
            previous = fix
        }
    }

    // Start a new height reference when switching sources because GPS and pressure heights can differ.
    private fun recordElevation(source: String, ms: Long, height: Double, resolution: Double) {
        if (altitudeSource != source) filter.resetElevation()
        altitudeSource = source
        filter.elevation(ms, height, resolution)
    }

    fun disableLocation() {
        // Drop the last coordinate immediately when location permission is off.
        locationGeneration++
        cityResolved = false
        cityLookupAt = -60_000L
        listeningForLocation = false
        locations?.removeUpdates(this)
        previous = null
        if (altitudeSource == "GPS") altitudeSource = null
    }

    fun stop() {
        sensors?.unregisterListener(this)
        disableLocation()
        filter.tick(SystemClock.elapsedRealtime())
    }
}

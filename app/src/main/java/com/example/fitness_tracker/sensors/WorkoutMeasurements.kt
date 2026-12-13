package com.example.fitness_tracker.sensors

import com.example.fitness_tracker.data.WorkoutType
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.max

// Keep the totals for this session, including sampled time and the time with evidence of movement.
internal data class WorkoutMeasurements(
    val steps: Int = 0,
    val metres: Double = 0.0,
    val flights: Int = 0,
    val observedMs: Long = 0,
    val movingMs: Long = 0,
    val hours: Map<LocalDateTime, HourEffort> = emptyMap(),
    val tracksEffort: Boolean = false,
) {
    val speedKmh get() = if (observedMs > 0) metres * 3600 / observedMs else 0.0
}

internal const val STAND_THRESHOLD_MS = 90_000L
// Keep movement time and estimated active energy for one local clock hour.
internal data class HourEffort(val movingMs: Long = 0, val activeKcal: Double = 0.0) {
    operator fun plus(other: HourEffort) =
        HourEffort(movingMs + other.movingMs, activeKcal + other.activeKcal)
}

// Split a movement interval at each hour boundary so activity either side of midnight gets the correct date.
internal fun addMovement(hours: Map<LocalDateTime, HourEffort>, start: Instant, durationMs: Long,
                         zone: ZoneId, kcalPerHour: Double): Map<LocalDateTime, HourEffort> {
    val updated = hours.toMutableMap()
    var cursor = start.atZone(zone)
    var remaining = durationMs
    while (remaining > 0) {
        val bucket = cursor.truncatedTo(ChronoUnit.HOURS)
        val untilNext = bucket.plusHours(1).toInstant().toEpochMilli() - cursor.toInstant().toEpochMilli()
        val span = minOf(remaining, untilNext)
        val key = bucket.toLocalDateTime()
        updated[key] = (updated[key] ?: HourEffort()) + HourEffort(span, kcalPerHour * span / 3_600_000.0)
        remaining -= span
        cursor = cursor.plus(span, ChronoUnit.MILLIS)
    }
    return updated
}

// Combine partial hours across saved sessions for both the rings and their hourly summaries.
internal fun Iterable<com.example.fitness_tracker.data.WorkoutLog>.effortByHour(dates: Set<java.time.LocalDate>): Map<LocalDateTime, HourEffort> {
    val hours = mutableMapOf<LocalDateTime, HourEffort>()
    for (session in this) {
        for ((hour, effort) in session.measurements?.hours.orEmpty()) {
            if (hour.toLocalDate() in dates) hours[hour] = (hours[hour] ?: HourEffort()) + effort
        }
    }
    return hours
}

internal val WorkoutType.outdoors get() = this in setOf(WorkoutType.Walk, WorkoutType.Run, WorkoutType.Cycle)

// One filter per uninterrupted sampling period. Pause drops baselines but saves totals.
internal class MotionFilter(
    private val type: WorkoutType,
    initial: WorkoutMeasurements = WorkoutMeasurements(),
    private val weightKg: Double = 70.0,
    private val stride: Double = if (type == WorkoutType.Run) 1.05 else 0.72,
) {
    var totals = initial.copy(tracksEffort = true)
        private set
    private var gravity = Double.NaN
    private var noise = 0.0
    private var rotation = 0.0
    private var rotationAt = -10000L
    private var armed = true
    private var lastStep = -10000L
    private var lastTick: Long? = null
    private var altitude = Double.NaN
    private var valley = Double.NaN
    private var climb = 0.0
    private var gpsStartMetres = initial.metres

    private var motionSince = 0L
    private var effort = 0.0
    private var evidenceUntil = Long.MIN_VALUE

    private fun motion(ms: Long, intensity: Double, persistenceMs: Long = 900) {
        // Merge motion evidence from three sources before counting time.
        if (ms > evidenceUntil) motionSince = ms
        evidenceUntil = maxOf(evidenceUntil, ms + persistenceMs)
        effort = 0.8 * effort + 0.2 * intensity.coerceIn(0.0, 1.0)
    }

    fun tick(ms: Long, wallMs: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()) {
        // Count elapsed time from the previous tick in this sampling period.
        val previous = lastTick ?: ms
        val elapsed = (ms - previous).coerceAtLeast(0)
        val from = maxOf(previous, motionSince)
        val until = minOf(ms, evidenceUntil)
        // Count only the overlap between this tick and the interval supported by sensor readings.
        val moving = if (until > from) until - from else 0L
        var hours = totals.hours
        if (moving > 0) {
            // Estimate net MET above rest
            val netMet = when (type) {
                WorkoutType.Walk -> 1.5 + 3 * effort
                WorkoutType.Run -> 5.0 + 6 * effort
                WorkoutType.Cycle -> 3.0 + 6 * effort
                WorkoutType.Strength -> 2.5 + 2.5 * effort
                WorkoutType.Core -> 1.8 + 2.2 * effort
                WorkoutType.Interval -> 4.0 + 5 * effort
            }
            val start = Instant.ofEpochMilli(wallMs - (ms - from))
            hours = addMovement(hours, start, moving, zone, netMet * weightKg)
        }
        totals = totals.copy(observedMs = totals.observedMs + elapsed, movingMs = totals.movingMs + moving, hours = hours)
        lastTick = ms
    }

    fun gyro(ms: Long, magnitude: Double, resolution: Double) {
        // Calculate angular velocity independently because it has different units from acceleration.
        rotation = 0.6 * rotation + 0.4 * magnitude
        rotationAt = ms
        if (rotation > max(0.35, 3 * resolution)) motion(ms, rotation / 3)
    }

    fun acceleration(ms: Long, magnitude: Double, resolution: Double) {
        // Estimate local gravity and background variation in the device's own measurement range.
        if (!gravity.isFinite()) gravity = magnitude
        val impulse = magnitude - gravity
        gravity += 0.05 * impulse
        val threshold = max(max(0.85, 3 * resolution), noise * 2)
        if (abs(impulse) < threshold) noise += 0.04 * (abs(impulse) - noise)

        // A recent rotation provides supporting evidence for a smaller acceleration peak.
        val supported = ms - rotationAt in 0..300 && rotation > 0.25
        val peak = impulse > threshold * (if (supported) 0.8 else 1.15)
        if (peak) motion(ms, impulse / 7)
        // Wait for the signal to drop before counting another peak. Allow at least 260 ms between steps.
        if (impulse < threshold * 0.2) armed = true
        if (!peak || !armed || ms - lastStep < 260) return
        armed = false
        if (type != WorkoutType.Walk && type != WorkoutType.Run) return

        // Count one rising edge per footfall and provisionally estimate horizontal distance.
        lastStep = ms
        totals = totals.copy(steps = totals.steps + 1, metres = totals.metres + stride)
    }

    fun resetElevation() {
        // Keep earned ascent and start a fresh baseline for the next height source.
        altitude = Double.NaN
        valley = Double.NaN
    }

    fun elevation(ms: Long, metres: Double, uncertainty: Double) {
        // Reset the reference when stationary so weather changes and elevators do not add flights.
        if (!metres.isFinite()) return
        if (!altitude.isFinite() || ms - lastStep !in 0..2200) {
            altitude = metres
            valley = metres
            return
        }
        // Smooth relative height and require the rise to exceed the source's precision.
        altitude += 0.45 * (metres - altitude)
        valley = minOf(valley, altitude)
        val rise = altitude - valley
        if (rise < max(1.0, uncertainty)) return
        climb += rise
        valley = altitude
        // Count one flight for every three metres of accepted climb and keep the remainder for the next rise.
        val flights = (climb / 3.0).toInt()
        climb -= flights * 3.0
        totals = totals.copy(flights = totals.flights + flights)
    }

    fun gpsAnchor() {
        // Remember the distance already accounted for when a fresh fix starts a segment.
        gpsStartMetres = totals.metres
    }

    fun gpsSegment(metres: Double, seconds: Double, error: Double, fixMs: Long? = null): Boolean {
        // Reject jitter and physically implausible jumps before updating the distance anchor.
        val maxSpeed = when (type) {
            WorkoutType.Cycle -> 25.0
            WorkoutType.Run -> 12.0
            else -> 4.0
        }
        if (seconds <= 0 || metres <= max(2.0, error) || metres / seconds > maxSpeed) return false
        // A mounted phone can remain steady during a ride. A good fix supports motion until the next scheduled update.
        if (fixMs != null && metres / seconds >= 0.6) motion(fixMs, metres / seconds / maxSpeed, 5000)
        // Replace the stride estimate for this interval with a precision-weighted estimate.
        val strideMetres = totals.metres - gpsStartMetres
        val weight = if (strideMetres == 0.0) 1.0 else (metres / (metres + error)).coerceIn(0.5, 0.95)
        totals = totals.copy(metres = gpsStartMetres + metres * weight + strideMetres * (1 - weight))
        gpsAnchor()
        return true
    }
}

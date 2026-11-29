package com.example.fitness_tracker.sensors

import com.example.fitness_tracker.data.WorkoutType
import org.junit.Assert.*
import org.junit.Test

class MotionFilterTest {
    @Test fun regularFootfallsCountOnceAndJitterDoesNotCount() {
        val filter = MotionFilter(WorkoutType.Walk)
        // Calibrate flat, then alternate each footfall with a low sample to rearm the detector.
        filter.acceleration(0, 9.8, 0.01)
        repeat(10) { i ->
            val ms = 500L * (i + 1)
            filter.gyro(ms, 1.0, 0.01)
            filter.acceleration(ms, 12.0, 0.01)
            filter.acceleration(ms + 50, 12.0, 0.01)
            filter.acceleration(ms + 200, 9.6, 0.01)
        }
        repeat(100) { filter.acceleration(6000L + it * 50, 9.8 + (it % 2) * 0.02, 0.01) }
        assertEquals(10, filter.totals.steps)
        assertEquals(7.2, filter.totals.metres, 0.001)
    }

    @Test fun coarseAccelerometerSuppressesSingleQuantumAndWorksWithoutGyro() {
        val filter = MotionFilter(WorkoutType.Walk)
        // A one-unit quantisation change is weaker evidence than a multi-unit footfall.
        filter.acceleration(0, 10.0, 0.5)
        filter.acceleration(500, 10.5, 0.5)
        assertEquals(0, filter.totals.steps)
        filter.acceleration(1000, 13.0, 0.5)
        assertEquals(1, filter.totals.steps)
    }

    @Test fun switchingAltimetersDoesNotCountTheDifferenceBetweenReferenceHeights() {
        val filter = MotionFilter(WorkoutType.Run)
        filter.elevation(0, 200.0, 0.2)
        filter.acceleration(0, 9.8, 0.01)
        filter.acceleration(500, 13.0, 0.01)
        // The new source can have a very different absolute height at the same position.
        filter.resetElevation()
        filter.elevation(600, 450.0, 1.0)
        assertEquals(0, filter.totals.flights)
    }

    @Test fun splitsMotionAcrossMidnightAndPreservesFractionalEnergy() {
        val start = java.time.Instant.parse("2026-02-01T23:59:30Z")
        val hours = addMovement(emptyMap(), start, 120_000, java.time.ZoneOffset.UTC, 360.0)
        assertEquals(listOf(30_000L, 90_000L), hours.values.map { it.movingMs })
        assertEquals(listOf(3.0, 9.0), hours.values.map { it.activeKcal })
        assertEquals(2, hours.keys.map { it.toLocalDate() }.distinct().size)
    }

    @Test fun movementIntensityAffectsCaloriesAndRestDoesNotEarnCredit() {
        fun simulate(rotation: Double): Double {
            val filter = MotionFilter(WorkoutType.Strength)
            for (ms in 0L..6_000L step 100L) {
                filter.gyro(ms, rotation, 0.01)
                filter.tick(ms)
            }
            return filter.totals.hours.values.sumOf { it.activeKcal }
        }
        assertEquals(0.0, simulate(0.0), 0.0)
        assertTrue(simulate(1.0) > 0.0)
        assertTrue(simulate(3.0) > simulate(1.0))
    }

    @Test fun gpsFusesOverlappingStrideDistanceAndRejectsJumps() {
        val filter = MotionFilter(WorkoutType.Walk)
        filter.gpsAnchor()
        filter.acceleration(0, 9.8, 0.01)
        filter.acceleration(500, 12.0, 0.01)
        // Reject small displacements inside the accuracy radius and teleporting fixes.
        assertFalse(filter.gpsSegment(3.0, 5.0, 5.0))
        assertFalse(filter.gpsSegment(2000.0, 5.0, 5.0))
        assertTrue(filter.gpsSegment(10.0, 8.0, 2.0))
        assertTrue(filter.totals.metres in 8.0..10.0)
    }

    @Test fun stairsRequireFootfallsAndIgnoreDescendingOrStationaryChanges() {
        val filter = MotionFilter(WorkoutType.Walk)
        // A changing pressure reading in a stationary elevator must not earn flights.
        repeat(15) { filter.elevation(it * 500L, 100.0 + it, 0.2) }
        assertEquals(0, filter.totals.flights)
        filter.acceleration(8000, 9.8, 0.01)
        // Ascend six metres while walking, then descend the same staircase.
        repeat(40) { i ->
            val ms = 8500L + i * 500
            filter.acceleration(ms, 13.0, 0.01)
            filter.acceleration(ms + 100, 9.0, 0.01)
            filter.elevation(ms + 100, 114.0 + minOf(i, 40 - i) * 0.3, 0.2)
        }
        assertEquals(1, filter.totals.flights)
    }

    @Test fun cycleAndIndoorMotionDoNotInventStepsAndPauseDoesNotDiluteSpeed() {
        for (type in listOf(WorkoutType.Cycle, WorkoutType.Strength, WorkoutType.Core, WorkoutType.Interval)) {
            // Phone motion during these activities is not a footfall.
            val filter = MotionFilter(type)
            filter.tick(0)
            filter.acceleration(0, 9.8, 0.01)
            filter.gyro(500, 3.0, 0.1)
            filter.acceleration(500, 13.0, 0.01)
            filter.tick(1000)
            assertEquals(0, filter.totals.steps)
            assertTrue(filter.totals.movingMs > 0)
        }
        // A new registration retains totals without including the gap between registrations.
        val resumed = MotionFilter(WorkoutType.Walk, WorkoutMeasurements(metres = 10.0, observedMs = 5000))
        resumed.tick(90_000)
        resumed.tick(95_000)
        assertEquals(3.6, resumed.totals.speedKmh, 0.001)
    }
}

package com.example.fitness_tracker.domain

import org.junit.Assert.*
import org.junit.Test

class WorkoutTimerTest {
    @Test fun elapsedTimeIncludesTimeWithoutScreenUpdates() {
        assertEquals(65_000L, WorkoutTimer(runningSinceMs = 1000).elapsedMs(66_000))
    }
    @Test fun pauseAndResumeExcludePausedTime() {
        val paused = WorkoutTimer(runningSinceMs = 1000).pause(6000)
        assertEquals(5000L, paused.elapsedMs(20_000))
        assertEquals(7000L, paused.resume(20_000).elapsedMs(22_000))
    }
    @Test fun repeatedResumeDoesNotResetTheTimer() {
        val running = WorkoutTimer(runningSinceMs = 1000)
        assertEquals(running, running.resume(5000))
    }
}

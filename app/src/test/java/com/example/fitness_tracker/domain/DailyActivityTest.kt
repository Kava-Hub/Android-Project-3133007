package com.example.fitness_tracker.domain
import org.junit.Assert.*
import org.junit.Test
class DailyActivityTest {
    @Test fun sampleHourlyBinsAlwaysPreserveTotals() {
        for (total in listOf(0, 1, 30, 486, 2000, Int.MAX_VALUE)) {
            val bins = hourlyDistribution(total, 15)
            assertEquals(24, bins.size)
            assertEquals(total, bins.sum())
            assertTrue(bins.all { it >= 0 })
        }
    }
}

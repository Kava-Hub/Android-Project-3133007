package com.example.fitness_tracker.domain
import org.junit.Assert.*
import org.junit.Test
class ProfileRulesTest {
    @Test fun shortMonthsClampWithoutCrashing() {
        assertEquals("2026-02-28", validBirthDate(2026,2,31).toString())
        assertEquals("2024-02-29", validBirthDate(2024,2,31).toString())
        assertEquals("2026-04-30", validBirthDate(2026,4,31).toString())
    }
    @Test fun unitConversionsAreReversible() {
        assertEquals(72.0, cmToInches(inchesToCm(72)), 0.00001)
        assertEquals(150.0, kgToPounds(poundsToKg(150)), 0.00001)
    }
}

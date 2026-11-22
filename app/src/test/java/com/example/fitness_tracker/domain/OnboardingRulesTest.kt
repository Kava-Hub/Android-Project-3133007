package com.example.fitness_tracker.domain

import com.example.fitness_tracker.data.BiologicalSex
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class OnboardingRulesTest {
    private val today = LocalDate.of(2026, 11, 13)
    private val valid = ProfileDraft("2000-06-13", "Female", "165", "62.5")

    @Test fun validDetailsBecomeMetricProfile() {
        assertTrue(valid.errors(today).isEmpty())
        assertEquals(62.5, valid.toProfile().weightKg, 0.0)
        assertEquals(BiologicalSex.Female, valid.toProfile().sex)
    }
    @Test fun missingDetailsCannotAdvance() {
        assertEquals(setOf("birthDate", "sex", "height", "weight"), ProfileDraft().errors(today).keys)
    }
    @Test fun impossibleDatesAndFutureDatesAreRejected() {
        for (date in listOf("2000-02-30", "2026-11-14", "1900-01-01")) {
            assertTrue(valid.copy(birthDate = date).errors(today).containsKey("birthDate"))
        }
    }
    @Test fun measurementsMustBeFiniteAndWithinBounds() {
        for (height in listOf("NaN", "Infinity", "0", "276", "abc")) {
            assertTrue(valid.copy(height = height).errors(today).containsKey("height"))
        }
        for (weight in listOf("NaN", "Infinity", "0", "455", "-10")) {
            assertTrue(valid.copy(weight = weight).errors(today).containsKey("weight"))
        }
    }
    @Test fun decimalCommaIsAccepted() {
        assertEquals(62.5, valid.copy(weight = "62,5").toProfile().weightKg, 0.0)
    }
    @Test fun goalPresetsAndTenCalorieAdjustments() {
        assertEquals(listOf(150, 240, 360), MoveGoalRules.presets.values.toList())
        assertEquals(250, MoveGoalRules.adjust(240, 1))
        assertEquals(230, MoveGoalRules.adjust(240, -1))
    }
    @Test fun goalCannotBecomeZeroOrOverflowItsLimit() {
        assertEquals(10, MoveGoalRules.adjust(10, -1))
        assertEquals(5000, MoveGoalRules.adjust(5000, 1))
    }
}

package com.example.fitness_tracker.domain
import com.example.fitness_tracker.data.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
class AwardsTest {
    private val monday = LocalDate.of(2026,11,2)
    private fun entry(offset: Int, move: Int = 400, goals: Goals = Goals(100,30,12)) = ActivityEntry(ActivityDay(monday.plusDays(offset.toLong()),move,30,12,4000,3.0),goals)
    @Test fun allRequestedBadgesExistAndSamplesEarnNothing() {
        assertEquals(23, Awards.evaluate(emptyList()).size)
        assertTrue(Awards.evaluate(emptyList()).none { it.unlocked })
    }
    @Test fun multipliersCountDatesNotEdits() {
        val awards = Awards.evaluate(listOf(entry(0),entry(0),entry(1)))
        assertEquals(2, awards.first { it.id == "move4" }.count)
    }
    @Test fun calendarWeekRequiresAllSevenDates() {
        assertFalse(Awards.evaluate((0..5).map { entry(it) }).first { it.id == "weekAll Activity" }.unlocked)
        assertTrue(Awards.evaluate((0..6).map { entry(it) }).first { it.id == "weekAll Activity" }.unlocked)
        assertFalse(Awards.evaluate((1..7).map { entry(it) }).first { it.id == "weekAll Activity" }.unlocked)
    }
    @Test fun missingDatesBreakStreaks() {
        assertEquals(2,Awards.evaluate(listOf(entry(0),entry(1),entry(3))).first { it.id == "streak" }.progress)
    }
    @Test fun milestonesUseHistoricalGoalSnapshots() {
        val days = (0..99).map { entry(it, 100) }
        assertTrue(Awards.evaluate(days).first { it.id == "days100" }.unlocked)
        assertFalse(Awards.evaluate(days.dropLast(1)).first { it.id == "days100" }.unlocked)
    }
    @Test fun recordsNeedBaselineAndNewGoalMustBeExplicit() {
        assertFalse(Awards.evaluate(listOf(entry(0))).first { it.id == "moveRecord" }.unlocked)
        assertTrue(Awards.evaluate(listOf(entry(0),entry(1,500))).first { it.id == "moveRecord" }.unlocked)
        assertTrue(Awards.evaluate(listOf(entry(0).copy(newMoveGoal=true))).first { it.id == "newGoal" }.unlocked)
    }
}

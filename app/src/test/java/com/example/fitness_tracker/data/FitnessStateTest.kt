package com.example.fitness_tracker.data

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class FitnessStateTest {
    @Test fun freshInstallationHasNoInventedActivityOrFriends() {
        val state = FitnessState()
        assertTrue(state.sessions.isEmpty())
        assertTrue(state.friends.isEmpty())
        assertEquals(7, state.week.size)
        assertEquals(LocalDate.now(), state.week.last().date)
        assertTrue(state.week.all { it.move == 0 && it.steps == 0 })
    }
    @Test fun sharingNotificationsRequireOptIn() { assertFalse(AccountSettings().activitySharing) }
}

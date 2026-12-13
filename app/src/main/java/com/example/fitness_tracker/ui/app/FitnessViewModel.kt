package com.example.fitness_tracker.ui.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.fitness_tracker.AthlimaApplication
import com.example.fitness_tracker.data.*

// Pass screen edits to the repository and handle notifications after a save.
internal class FitnessViewModel(private val repository: FitnessRepository, private val notifications: com.example.fitness_tracker.notifications.FitnessNotifications) : ViewModel() {
    val state = repository.state
    fun saveGoals(goals: Goals) = repository.saveGoals(goals)
    fun saveCards(cards: Set<Category>) = repository.saveCards(cards)
    fun saveSession(log: WorkoutLog) { updateActivity { done -> repository.saveSession(log) { before -> notifications.workoutSaved(log); done(before) } } }
    fun saveActivity(day: ActivityDay) { updateActivity { done -> repository.saveActivity(day, done) } }
    fun eraseAll() = repository.eraseAll()
    // Compare the days and awards before and after the write to announce newly reached goals.
    private fun updateActivity(update: ((FitnessState) -> Unit) -> Unit) {
        update { old ->
            val latest = state.value
            latest.awards.filter { award -> award.unlocked && old.awards.none { it.id == award.id && it.unlocked && it.count >= award.count } }
                .forEach { notifications.goalCompleted(it.id.hashCode(), "Award earned", it.title) }
            val today = java.time.LocalDate.now()
            val before = old.activity.firstOrNull { it.day.date == today }
            val after = latest.activity.firstOrNull { it.day.date == today }
            if (after != null) {
                val now = after.day.progress(after.goals)
                val prior = before?.day?.progress(before.goals) ?: listOf(0f,0f,0f)
                listOf("Move", "Exercise", "Stand").forEachIndexed { index, title ->
                    if (now[index] >= 1 && prior[index] < 1) notifications.goalCompleted(100 + index, "$title goal complete", "You closed your $title ring today.")
                }
            }
        }
    }

    fun saveProfile(profile: UserProfile) = repository.saveProfile(profile)
    fun saveAccount(account: AccountSettings) = repository.saveAccount(account)

    companion object {
        val Factory = viewModelFactory {
            initializer { FitnessViewModel((this[APPLICATION_KEY] as AthlimaApplication).repository, (this[APPLICATION_KEY] as AthlimaApplication).notifications) }
        }
    }
}

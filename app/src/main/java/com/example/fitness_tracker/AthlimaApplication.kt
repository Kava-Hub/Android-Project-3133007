package com.example.fitness_tracker

import android.app.Application
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import com.example.fitness_tracker.data.FitnessRepository
import com.example.fitness_tracker.data.FitnessStore
import com.example.fitness_tracker.notifications.FitnessNotifications

// Create one repository for the app so every screen reads the same saved activity.
class AthlimaApplication : Application() {

    internal lateinit var repository: FitnessRepository
    internal val notifications by lazy { FitnessNotifications(this) }

    override fun onCreate() {
        super.onCreate()
        repository = FitnessRepository(FitnessStore(this))
        notifications.createChannel()
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            // Wait for settings to load before scheduling or cancelling the hourly reminder.
            repository.state.filter { !it.loading && it.storageError == null }
                .map { it.account.standReminders }.distinctUntilChanged().collect {
                    com.example.fitness_tracker.notifications.StandReminder.schedule(this@AthlimaApplication)
                }
        }
    }
}

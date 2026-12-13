package com.example.fitness_tracker.ui.workout

import android.os.SystemClock
import android.content.Context
import androidx.compose.runtime.*
import com.example.fitness_tracker.sensors.*
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.fitness_tracker.data.WorkoutLog
import com.example.fitness_tracker.data.WorkoutType
import com.example.fitness_tracker.domain.WorkoutTimer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate

// Supply the workout screen with elapsed seconds, pause state and the end-confirmation state.
internal data class WorkoutState(val seconds: Long = 0, val running: Boolean = false, val ending: Boolean = false)

// Own the session timer, sensor totals and permission choices across screen recreation.
internal class WorkoutViewModel(private val savedState: SavedStateHandle) : ViewModel() {

    private var sessionId: Long = savedState["sessionId"] ?: newSessionId().also { savedState["sessionId"] = it }
    private fun newSessionId() = (java.util.UUID.randomUUID().mostSignificantBits and Long.MAX_VALUE).coerceAtLeast(1)
    private var timer = WorkoutTimer(savedState["accumulated"] ?: 0L, savedState["runningSince"] ?: -1L)
    private var ending = savedState["ending"] ?: false
    private var resumeAfterDismiss = savedState["resumeAfterDismiss"] ?: false
    private val mutableState = MutableStateFlow(WorkoutState())
    val state = mutableState.asStateFlow()

    // Keep unsaved reads and consent in memory through each workout.
    var measuring by mutableStateOf(false)
        private set
    var locationAllowed by mutableStateOf(false)
        private set
    var reviewLocation by mutableStateOf(false)
    var sensorStatus by mutableStateOf("")
        private set
    var locationStatus by mutableStateOf("")
    var measurements by mutableStateOf(WorkoutMeasurements())
        private set
    private var city: String? = null
    private var tracker: WorkoutSensors? = null

    fun enableMeasurements() { measuring = true }

    // Start a new sampling period with the existing totals when a measured workout resumes.
    fun attach(context: Context, type: WorkoutType, weightKg: Double?) {
        if (!measuring || !timer.running || tracker != null) return
        tracker = WorkoutSensors(context, type, MotionFilter(type, measurements, weightKg = weightKg ?: 70.0),
            resolveCity = city == null, onCity = { city = it }).also {
            sensorStatus = it.start()
            if (locationAllowed) locationStatus = it.enableLocation()
        }
    }

    fun setLocation(enabled: Boolean) {
        locationAllowed = enabled
        if (enabled) locationStatus = tracker?.enableLocation() ?: "Location enabled for this workout"
        else {
            city = null
            tracker?.disableLocation()
            locationStatus = "Location off"
        }
    }

    fun detach() {
        // freeze totals before releasing the sensors and the last location fix.
        tracker?.let {
            it.stop()
            measurements = it.filter.totals
        }
        tracker = null
    }

    // Release listeners and clear measurements and consent before using the model for another session.
    private fun resetMeasurements() {
        detach()
        city = null
        measuring = false
        locationAllowed = false
        reviewLocation = false
        measurements = WorkoutMeasurements()
        sensorStatus = ""
        locationStatus = ""
    }

    override fun onCleared() { detach() }

    private var ticker: Job? = null

    init { updateTimer() }

    private fun updateTimer() {
        savedState["accumulated"] = timer.accumulatedMs
        savedState["runningSince"] = timer.runningSinceMs
        savedState["ending"] = ending
        savedState["resumeAfterDismiss"] = resumeAfterDismiss
        publish()
        ticker?.cancel()
        ticker = if (timer.running) viewModelScope.launch {
            while (true) {
                delay(250)
                publish()
            }
        } else null
    }

    private fun publish() {
        tracker?.filter?.let {
            it.tick(SystemClock.elapsedRealtime())
            measurements = it.totals
        }
        mutableState.value = WorkoutState(timer.elapsedMs(SystemClock.elapsedRealtime()) / 1000, timer.running, ending)
    }
    fun start() {
        resetMeasurements()
        sessionId = newSessionId()
        savedState["sessionId"] = sessionId
        timer = WorkoutTimer(runningSinceMs = SystemClock.elapsedRealtime())
        ending = false
        resumeAfterDismiss = false
        updateTimer()
    }
    fun togglePause() {
        if (timer.running) detach()
        val now = SystemClock.elapsedRealtime()
        timer = if (timer.running) timer.pause(now) else timer.resume(now)
        updateTimer()
    }
    fun end() {
        detach()
        resumeAfterDismiss = timer.running
        timer = timer.pause(SystemClock.elapsedRealtime())
        ending = true
        updateTimer()
    }
    // Resume after cancelling the end dialog only if the timer was running when it opened.
    fun dismissEnd() {
        ending = false
        if (resumeAfterDismiss) timer = timer.resume(SystemClock.elapsedRealtime())
        resumeAfterDismiss = false
        updateTimer()
    }
    // Include optional measurements and the city according to the choices made for this session.
    fun log(type: WorkoutType) = WorkoutLog(sessionId, type, state.value.seconds, LocalDate.now(), measurements.takeIf { measuring }, city.takeIf { locationAllowed })
    fun clear() {
        resetMeasurements()
        timer = WorkoutTimer()
        ending = false
        resumeAfterDismiss = false
        updateTimer()
    }
}

package com.example.fitness_tracker.data

import java.time.LocalDate

// Identify the cards a user can show on the Summary tab.
internal enum class Category(val label: String) {
    Steps("Step Count"),
    Distance("Step Distance"),
    Sessions("Sessions"),
    Awards("Awards"),
    Trends("Trends")
}

// Store daily targets in active kcal, exercise minutes and stand hours.
internal data class Goals(val move: Int = 600, val exercise: Int = 30, val stand: Int = 12)

// Group the five activity totals by date. Distance is stored in kilometres.
internal data class ActivityDay(
    val date: LocalDate,
    val move: Int,
    val exercise: Int,
    val stand: Int,
    val steps: Int,
    val distance: Double,
) {
    // Divide each ring total by its own target. A value of 1 means the ring is closed.
    fun progress(goals: Goals) =
        listOf(move.toFloat() / goals.move, exercise.toFloat() / goals.exercise, stand.toFloat() / goals.stand)
}

// Give each workout a display name and a suggested duration in minutes.
internal enum class WorkoutType(val label: String, val detail: String, val minutes: Int) {
    Walk("Outdoor Walk", "Walking", 20),
    Run("Outdoor Run", "Running", 30),
    Cycle("Outdoor Cycle", "Cycling", 30),
    Strength("Functional Strength", "Strength training", 30),
    Core("Core Training", "Core and stability", 15),
    Interval("HIIT", "High intensity intervals", 15)
}

// Keep the duration of a saved workout and any measurements or city collected during it.
internal data class WorkoutLog(
    val id: Long,
    val type: WorkoutType,
    val seconds: Long,
    val date: LocalDate,
    val measurements: com.example.fitness_tracker.sensors.WorkoutMeasurements? = null,
    val city: String? = null,
)

// Supply the Sharing tab with a friend's weekly activity and highlight text.
internal data class Friend(
    val name: String,
    val initials: String,
    val palette: Int,
    val week: List<ActivityDay>,
    val headline: String,
    val highlight: String,
)


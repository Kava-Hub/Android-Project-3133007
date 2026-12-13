package com.example.fitness_tracker

import android.os.Bundle
import android.content.Intent
import androidx.activity.viewModels
import com.example.fitness_tracker.ui.workout.WorkoutViewModel
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.fitness_tracker.ui.app.FitnessApp
import com.example.fitness_tracker.ui.theme.Fitness_TrackerTheme

// Android entry point.
// Navigation, state and persistence live in their own layers.
class MainActivity : ComponentActivity() {
    private val workout: WorkoutViewModel by viewModels()

    // notification opens a consent request for the current workout.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == REVIEW_LOCATION && workout.measuring) workout.reviewLocation = true
    }

    companion object {
        const val REVIEW_LOCATION = "com.example.fitness_tracker.REVIEW_LOCATION"
    }

    // Apply the system bar colours and open the Compose screen with the activity's workout model.
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent { Fitness_TrackerTheme { FitnessApp(workoutModel = workout) } }
    }
}
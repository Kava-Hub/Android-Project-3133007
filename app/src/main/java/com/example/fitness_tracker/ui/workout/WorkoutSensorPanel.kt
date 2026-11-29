package com.example.fitness_tracker.ui.workout

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.fitness_tracker.MainActivity
import com.example.fitness_tracker.data.MeasureUnits
import com.example.fitness_tracker.data.WorkoutType
import com.example.fitness_tracker.sensors.WorkoutMeasurements
import com.example.fitness_tracker.sensors.outdoors
import com.example.fitness_tracker.ui.components.*
import com.example.fitness_tracker.data.WorkoutLog
import com.example.fitness_tracker.sensors.effortByHour
import com.example.fitness_tracker.sensors.STAND_THRESHOLD_MS
import java.time.LocalDateTime
import java.util.Locale

private const val invitationId = 3187

@Composable
internal fun WorkoutSensorPanel(type: WorkoutType, running: Boolean, model: WorkoutViewModel, weightKg: Double?, sessions: List<WorkoutLog>) {
    val context = LocalContext.current
    val manager = context.getSystemService(NotificationManager::class.java)
    var invitationShown by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    val permissions = arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val allowed = grants.values.any { it }
        denied = !allowed
        model.setLocation(allowed)
    }

    LifecycleResumeEffect(running, model.measuring) {
        if (running && model.measuring) model.attach(context.applicationContext, type, weightKg)
        onPauseOrDispose { model.detach() }
    }

    // show permission request choices in a notification and in the workout itself.
    DisposableEffect(running, model.measuring, model.locationAllowed, type) {
        if (running && model.measuring && type.outdoors && !model.locationAllowed && !invitationShown &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            invitationShown = true
            val channel = "workout_location_consent"
            manager?.createNotificationChannel(NotificationChannel(channel, "Workout location requests", NotificationManager.IMPORTANCE_DEFAULT))
            val intent = Intent(context, MainActivity::class.java).setAction(MainActivity.REVIEW_LOCATION)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val review = PendingIntent.getActivity(context, invitationId, intent, PendingIntent.FLAG_IMMUTABLE)
            manager?.notify(invitationId, NotificationCompat.Builder(context, channel)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle("Allow location for this workout?")
                .setContentText("Review how location improves distance estimates.")
                .setContentIntent(review).addAction(0, "Review permission", review)
                .setAutoCancel(true).setOnlyAlertOnce(true).build())
        }
        onDispose { manager?.cancel(invitationId) }
    }

    Panel(Modifier.fillMaxWidth()) {
        if (!model.measuring) {
            Text("Measure workout in real time with sensors and track your effort and stand hours.")
            ActionButton("Use workout sensors", model::enableMeasurements)
        } else {
            MeasurementText(type, model.measurements)
            // Display workout progress metrics
            val hour = LocalDateTime.now().withMinute(0).withSecond(0).withNano(0)
            val savedMs = remember(sessions, hour) {
                sessions.effortByHour(setOf(hour.toLocalDate()))[hour]?.movingMs ?: 0L
            }
            val activeMs = model.measurements.hours[hour]?.movingMs ?: 0L
            if (type.outdoors) {
                Text(model.locationStatus.ifEmpty { "Location off" })
                ActionButton(if (model.locationAllowed) "Turn location off" else "Use location", {
                    if (model.locationAllowed) model.setLocation(false) else model.reviewLocation = true
                })
                if (denied) {
                    Text("Location permission was declined. You can change it in Android settings.")
                    ActionButton("App permissions", {
                        // implicit intent: Android opens this app's settings.
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null)))
                    })
                }
            }
        }
    }

    if (type.outdoors && model.measuring && model.reviewLocation) {
        AlertDialog(onDismissRequest = { model.reviewLocation = false },
            title = { Text("Use location for this workout?") },
            text = { Text("Location helps calculate distance, pace and elevation while this workout is open. You can turn off the location at any time.") },
            confirmButton = { TextButton(onClick = {
                model.reviewLocation = false
                if (permissions.any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) {
                    denied = false
                    model.setLocation(true)
                } else request.launch(permissions)
            }) { Text("Allow location") } },
            dismissButton = { TextButton(onClick = { model.reviewLocation = false }) { Text("Keep off") } })
    }
}

@Composable
internal fun MeasurementText(type: WorkoutType, totals: WorkoutMeasurements) {
    if (totals.tracksEffort) {
        val energy = totals.hours.values.sumOf { it.activeKcal }
        Text(String.format(Locale.getDefault(), "Active calories %.1f kcal", energy))
        val qualified = totals.hours.values.count { it.movingMs >= STAND_THRESHOLD_MS }
        Text("Stand hours reached in this workout · $qualified")
    }
    // Cycling uses outdoor distance. Indoor workouts show detected movement time.
    if (type == WorkoutType.Walk || type == WorkoutType.Run) {
        Text("${totals.steps} steps")
        Text("${totals.flights} flights climbed")
    }
    if (type.outdoors) {
        val imperial = LocalMeasureUnits.current == MeasureUnits.Imperial
        val speed = if (imperial) totals.speedKmh / 1.609344 else totals.speedKmh
        val unit = if (imperial) "mph" else "km/h"
        Text("Distance: ${(totals.metres / 1000).kilometres()}")
    }
}

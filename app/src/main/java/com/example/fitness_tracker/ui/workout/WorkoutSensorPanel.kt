package com.example.fitness_tracker.ui.workout

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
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
import com.example.fitness_tracker.data.WorkoutType
import com.example.fitness_tracker.sensors.outdoors
import com.example.fitness_tracker.ui.components.*

private const val invitationId = 3187

// Let the user enable motion sensors and separately choose location for an outdoor session.
@Composable
internal fun WorkoutSensorPanel(type: WorkoutType, running: Boolean, model: WorkoutViewModel, weightKg: Double?) {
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

    // Attach listeners while this screen is resumed. Leaving the screen freezes the measured totals.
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
                .setSilent(true).setAutoCancel(true).setOnlyAlertOnce(true).build())
        }
        onDispose { manager?.cancel(invitationId) }
    }

    if (!model.measuring || type.outdoors) Panel(Modifier.fillMaxWidth()) {
        if (!model.measuring) {
            Text("Measure workout in real time with sensors and track your effort and stand hours.")
            ActionButton("Use workout sensors", model::enableMeasurements)
        } else {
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
            text = { Text("Location helps calculate distance, pace and elevation. Android can look up a city for your saved session. You can turn off the location at any time.") },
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

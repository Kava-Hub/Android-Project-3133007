package com.example.fitness_tracker

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fitness_tracker.data.FitnessRepository
import com.example.fitness_tracker.data.FitnessStore
import com.example.fitness_tracker.notifications.FitnessNotifications
import org.junit.Assert.*
import org.junit.FixMethodOrder
import org.junit.runners.MethodSorters
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File

@FixMethodOrder(MethodSorters.NAME_ASCENDING)
@RunWith(AndroidJUnit4::class)
class OnboardingFlowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val compose = createAndroidComposeRule<MainActivity>()
    private val cleanInstallation = object : ExternalResource() {
        override fun before() {
            check(context.packageName.endsWith(".verification")) { "Use -PverificationBuild=true; tests never erase the main app." }
            kotlinx.coroutines.runBlocking { (context.applicationContext as AthlimaApplication).repository.awaitIdle() }
            (context.applicationContext as AthlimaApplication).repository.close()
            FitnessStore(context).erase()
            context.getSharedPreferences("fitness", Context.MODE_PRIVATE).edit().clear().commit()
            (context.applicationContext as AthlimaApplication).repository = FitnessRepository(FitnessStore(context))
            shell("pm revoke ${context.packageName} ${Manifest.permission.POST_NOTIFICATIONS}")
            shell("pm clear-permission-flags ${context.packageName} ${Manifest.permission.POST_NOTIFICATIONS} user-set user-fixed")
        }
    }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(cleanInstallation).around(compose)

    @Test fun a_deniedNotificationsStillCompleteOnboarding() = exerciseFlow(allow = false)
    @Test fun b_allowedNotificationsCanDeliverWorkoutUpdates() = exerciseFlow(allow = true)

    private fun exerciseFlow(allow: Boolean) {
        compose.waitUntil(10000) { !(context.applicationContext as AthlimaApplication).repository.state.value.loading }
        compose.onNodeWithText("Welcome to Fitness").assertIsDisplayed()
        capture("01-welcome")
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Choose a date of birth within the last 120 years.").assertExists()
        compose.onNodeWithText("Date of Birth").performClick()
        onView(withText("OK")).perform(click())
        compose.onNodeWithText("Sex", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Female").performClick()
        compose.onNodeWithText("Height").performScrollTo().performTextInput("165")
        compose.onNodeWithText("Weight").performScrollTo().performTextInput("62.5")
        compose.onNodeWithText("Weight").performImeAction()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("165", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("62.5", useUnmergedTree = true).assertExists()
        capture("02-profile")
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("150").assertIsDisplayed()
        compose.onNodeWithText("Moderately").performClick()
        compose.onNodeWithText("240").assertIsDisplayed()
        compose.onNodeWithText("Highly").performClick()
        compose.onNodeWithText("360").assertIsDisplayed()
        compose.onNodeWithContentDescription("Increase Move goal by 10 kilocalories").performClick()
        compose.onNodeWithText("370").assertIsDisplayed()
        compose.onNodeWithContentDescription("Decrease Move goal by 10 kilocalories").performClick()
        compose.onNodeWithText("360").assertIsDisplayed()
        compose.onNodeWithText("Lightly").performClick()
        compose.onNodeWithContentDescription("Increase Move goal by 10 kilocalories").performClick()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("160").assertIsDisplayed()
        capture("03-move-goal")
        compose.onNodeWithText("Set Move Goal").performClick()
        compose.onNodeWithText("Stay Motivated with\nFitness Notifications").assertExists()
        capture("04-notifications")
        compose.onNodeWithText("Continue").performClick()
        clickPermission(allow)
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Summary").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("0/160 kcal").assertExists()
        val store = FitnessStore(context)
        assertTrue(store.onboardingComplete())
        assertEquals(160, store.goals().move)
        assertEquals(165.0, store.profile()!!.heightCm, 0.0)
        assertEquals(62.5, store.profile()!!.weightKg, 0.0)

        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("Welcome to Fitness").assertDoesNotExist()
        compose.onNodeWithContentDescription("Profile").performClick()
        compose.onNodeWithText("Health Details").performClick()
        compose.onNodeWithText("165 cm").assertExists()
        compose.onNodeWithContentDescription("Go back").performClick()
        compose.onNodeWithContentDescription("Go back").performClick()
        capture("05-summary")
        compose.onNodeWithText("Workout").performClick()
        compose.onNodeWithText("Workouts").assertExists()
        compose.onNodeWithText("Sharing").performClick()
        compose.onNodeWithText("No shared activity yet").assertExists()
        compose.onNodeWithText("Summary").performClick()
        val manager = context.getSystemService(NotificationManager::class.java)
        assertNotNull(manager.getNotificationChannel(FitnessNotifications.CHANNEL_ID))
        val permission = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
        assertEquals(if (allow) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED, permission)

        compose.onNodeWithText("Workout").performClick()
        compose.onAllNodesWithText("Outdoor Walk")[0].performClick()
        compose.onNodeWithText("Start Workout").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("00:01").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Pause").performClick()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("WORKOUT PAUSED").assertExists()
        compose.onNodeWithText("Resume").performClick()
        compose.onNodeWithText("End Workout").performClick()
        compose.onNodeWithText("Save Session").performClick()
        compose.waitForIdle()
        kotlinx.coroutines.runBlocking { (context.applicationContext as AthlimaApplication).repository.awaitIdle() }
        val saved = FitnessStore(context).sessions().single()
        assertTrue(saved.seconds > 0)
        if (allow) {
            compose.waitUntil(5_000) { manager.activeNotifications.any { it.id == saved.id.toInt() } }
        } else assertTrue(manager.activeNotifications.isEmpty())
        manager.cancelAll()
    }

    private fun clickPermission(allow: Boolean) {
        val id = if (allow) "com.android.permissioncontroller:id/permission_allow_button"
            else "com.android.permissioncontroller:id/permission_deny_button"
        var button: AccessibilityNodeInfo? = null
        compose.waitUntil(10_000) {
            button = instrumentation.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId(id)?.firstOrNull()
            button != null
        }
        capture(if (allow) "permission-allow" else "permission-deny")
        assertTrue(button!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }
    private fun shell(command: String) {
        instrumentation.uiAutomation.executeShellCommand(command).use { descriptor ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).readBytes()
        }
    }
    private fun capture(name: String) {
        compose.waitForIdle()
        instrumentation.waitForIdleSync()
        android.os.SystemClock.sleep(500)
        val file = File(context.getExternalFilesDir(null), "$name.png")
        instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()

            shell("mkdir -p /sdcard/Download/athlima-review")
            shell("cp ${file.absolutePath} /sdcard/Download/athlima-review/$name.png")
        }
    }
}

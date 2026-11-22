package com.example.fitness_tracker

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fitness_tracker.data.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import java.io.File
import java.time.LocalDate

class FeatureFlowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val compose = createAndroidComposeRule<MainActivity>()
    private val setup = object : ExternalResource() {
        override fun before() {
            check(context.packageName.endsWith(".verification"))
            kotlinx.coroutines.runBlocking { (context.applicationContext as AthlimaApplication).repository.awaitIdle() }
            (context.applicationContext as AthlimaApplication).repository.close()
            FitnessStore(context).erase()
            context.getSharedPreferences("fitness",Context.MODE_PRIVATE).edit().clear().commit()
            val store = FitnessStore(context)
            store.saveProfile(UserProfile(LocalDate.of(2000,1,31),BiologicalSex.Female,165.0,62.5))
            store.saveGoals(Goals(100,30,12)); store.completeOnboarding()
            (context.applicationContext as AthlimaApplication).repository = FitnessRepository(store)
        }
    }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(setup).around(compose)
    @Test fun profileDailyDetailsAndAwards() {
        compose.waitUntil(10000) { !(context.applicationContext as AthlimaApplication).repository.state.value.loading }
        compose.onNodeWithContentDescription("Profile").performClick()
        compose.onNodeWithText("Account").assertExists(); capture("account")
        compose.onNodeWithText("Athlima User").performClick()
        compose.onNodeWithText("Name").performTextReplacement("Ksenia Kelly")
        compose.onNodeWithText("Save Name").performClick()
        awaitWrites()
        assertEquals("Ksenia Kelly",FitnessStore(context).account().name)

        val source = File(context.cacheDir,"avatar-source.png")
        val fixture = Bitmap.createBitmap(800,600,Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.CYAN) }
        source.outputStream().use { fixture.compress(Bitmap.CompressFormat.PNG,100,it) }; fixture.recycle()
        val copied = AvatarStore(context).importPhoto(android.net.Uri.fromFile(source))
        val decoded = AvatarStore(context).decode(copied)!!
        assertEquals(512,decoded.width); assertEquals(384,decoded.height); decoded.recycle()
        val app = context.applicationContext as AthlimaApplication
        compose.runOnIdle { app.repository.saveAccount(app.repository.state.value.account.copy(avatar=copied)) }
        awaitWrites()
        source.delete()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithContentDescription("Profile photo").assertExists()
        compose.onNodeWithText("Upload from library").performClick()
        android.os.SystemClock.sleep(500)
        instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        compose.waitForIdle()
        assertEquals(copied,FitnessStore(context).account().avatar)
        compose.onNodeWithContentDescription("Go back").performClick()
        compose.onNodeWithText("Health Details").performClick()
        compose.onNodeWithText("Date of Birth").performClick()
        compose.onNodeWithText("February").performClick()
        compose.onNodeWithText("Done").performClick()
        compose.onNodeWithText("2000-02-29").assertExists()
        compose.onNodeWithText("Save Health Details").performClick()
        awaitWrites()
        assertEquals(LocalDate.of(2000,2,29),FitnessStore(context).profile()!!.dateOfBirth)
        capture("health")
        compose.onNodeWithContentDescription("Go back").performClick()
        compose.onNodeWithText("Units of Measure").performClick()
        compose.onNodeWithText("Imperial · ft, lb, mi").performClick()
        awaitWrites()
        compose.onNodeWithContentDescription("Go back").performClick()
        compose.onNodeWithText("Health Details").performClick()
        compose.onNodeWithText("5 ft 5 in").assertExists()
        assertEquals(165.0,FitnessStore(context).profile()!!.heightCm,0.0)
        compose.onNodeWithContentDescription("Go back").performClick()
        compose.onNodeWithText("Change Goals").performClick()
        compose.onNodeWithContentDescription("Increase Move goal").performClick()
        compose.onNodeWithContentDescription("Decrease Move goal").performClick()
        capture("goals")
        compose.onNodeWithText("Save Fitness Goals").performScrollTo().performClick()
        compose.onNodeWithText("Notifications").performClick()
        compose.onNodeWithContentDescription("Stand Reminders").performClick()
        awaitWrites()
        assertTrue(FitnessStore(context).account().standReminders)
        compose.onNodeWithContentDescription("Stand Reminders").performClick()
        capture("notifications")
        compose.onNodeWithContentDescription("Go back").performClick()
        compose.onNodeWithContentDescription("Go back").performClick()
        compose.onNodeWithText("Activity Rings").performClick()
        capture("daily-top")
        compose.onNodeWithText("Workouts").performScrollTo()
        compose.onNodeWithText("Outdoor Walk").assertDoesNotExist()
        capture("daily-scrolled")
        compose.onNodeWithContentDescription("Go back").performClick()
        compose.onNodeWithText("Log Activity").performClick()
        compose.onNodeWithText("Move (kcal)").performTextReplacement("400")
        compose.onNodeWithText("Exercise (min)").performTextReplacement("30")
        compose.onNodeWithText("Stand (0–24 hours)").performScrollTo().performTextReplacement("12")
        compose.onNodeWithText("Save Activity").performScrollTo().performClick()
        awaitWrites()
        compose.onNodeWithText("Awards").performScrollTo().performClick()
        compose.onNodeWithText("Close Your Rings").assertExists()
        capture("awards")
        compose.onNodeWithContentDescription("Move Goal 400%, earned").performClick()
        compose.onNodeWithText("Earned 1 time").assertExists(); capture("award-detail")
        compose.onNodeWithText("Done").performClick()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("Close Your Rings").assertExists()
        val repository = FitnessRepository(FitnessStore(context))
        kotlinx.coroutines.runBlocking { repository.awaitIdle() }
        assertEquals(1,repository.state.value.awards.first { it.id == "move4" }.count)
        repository.saveActivity(repository.state.value.activity.single().day)
        kotlinx.coroutines.runBlocking { repository.awaitIdle() }
        assertEquals(1,repository.state.value.awards.first { it.id == "move4" }.count)
        repository.close()
        compose.onNodeWithContentDescription("Go back").performClick()
        compose.onNodeWithContentDescription("Profile").performClick()
        compose.onNodeWithText("Delete my local data").performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertFalse(FitnessStore(context).activity().isEmpty())
        compose.onNodeWithText("Delete my local data").performClick()
        compose.onNodeWithText("Delete all data").performClick()
        awaitWrites()
        compose.waitUntil(10000) { compose.onAllNodesWithText("Welcome to Fitness").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(FitnessStore(context).activity().isEmpty())
        assertFalse(File(copied).exists())
    }
    private fun awaitWrites() = kotlinx.coroutines.runBlocking { (context.applicationContext as AthlimaApplication).repository.awaitIdle() }
    private fun capture(name: String) {
        compose.waitForIdle(); instrumentation.waitForIdleSync(); android.os.SystemClock.sleep(400)
        val file = File(context.getExternalFilesDir(null),"$name.png")
        instrumentation.uiAutomation.takeScreenshot()?.let { bitmap -> file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }; bitmap.recycle() }
        for (command in listOf("mkdir -p /sdcard/Download/athlima-sections", "cp ${file.absolutePath} /sdcard/Download/athlima-sections/$name.png"))
            instrumentation.uiAutomation.executeShellCommand(command).use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
    }
}

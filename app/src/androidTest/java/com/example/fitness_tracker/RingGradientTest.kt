package com.example.fitness_tracker

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.example.fitness_tracker.ui.components.ActivityRings
import com.example.fitness_tracker.ui.theme.*
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.*


class RingGradientTest {
    @get:Rule val compose = createComposeRule()

    @Test fun partialStartCapsDoNotWrapToTheEndShade() = checkRings(listOf(0.85f, 0.35f, 0.72f), "partial")
    @Test fun completedRingSeamsFollowTheTipInsteadOfTwelveOClock() = checkRings(listOf(1.85f, 1.35f, 2.72f), "completed")
    @Test fun exactFullLapsHaveSeamsCoveredByTheirTips() = checkRings(listOf(1f, 2f, 3f), "full")

    private fun checkRings(progress: List<Float>, name: String) {
        compose.setContent {
            Fitness_TrackerTheme {
                Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    ActivityRings(progress, Modifier.size(320.dp).testTag("rings"), animate = false)
                }
            }
        }
        val image = compose.onNodeWithTag("rings").captureToImage()
        val pixels = image.toPixelMap()
        fun sample(index: Int, angle: Float): Color {
            val r = image.width * (0.435f - index * 0.126f)
            val radians = angle * PI / 180
            return pixels[(image.width / 2 + r * cos(radians)).roundToInt(), (image.height / 2 + r * sin(radians)).roundToInt()]
        }
        fun difference(a: Color, b: Color) = maxOf(abs(a.red-b.red), abs(a.green-b.green), abs(a.blue-b.blue))
        val starts = listOf(MovePink70, ExerciseGreen70, StandCyan70)
        val ends = listOf(MovePink90, ExerciseGreen90, StandCyan90)
        for (index in 0..2) {
            assertTrue("Top seam in $name ring $index", difference(sample(index,-92f),sample(index,-88f)) < 0.04f)
            if (progress[index] < 1) assertTrue("Start cap must use shade 70", difference(sample(index,-90f), starts[index]) < 0.02f)
            val expected = androidx.compose.ui.graphics.lerp(starts[index],ends[index],progress[index].coerceAtMost(1f))
            val angle = -90f + (progress[index] % 1) * 360
            assertTrue("Tip must match its gradient endpoint", difference(sample(index,angle), expected) < 0.02f)
        }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val file = File(context.getExternalFilesDir(null),"rings-$name.png")
        file.outputStream().use { image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG,100,it) }
        for (command in listOf("mkdir -p /sdcard/Download/athlima-rings", "cp ${file.absolutePath} /sdcard/Download/athlima-rings/${file.name}")) {
            instrumentation.uiAutomation.executeShellCommand(command).use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
        }
    }
}

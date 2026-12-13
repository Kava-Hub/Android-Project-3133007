package com.example.fitness_tracker.data

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fitness_tracker.AthlimaApplication
import com.example.fitness_tracker.sensors.HourEffort
import com.example.fitness_tracker.sensors.WorkoutMeasurements
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

class EncryptedStorageTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val database get() = EncryptedDatabase.get(context)
    @Before fun reset() = runBlocking {
        check(context.packageName.endsWith(".verification"))
        val app = context.applicationContext as AthlimaApplication
        withTimeout(10000) { app.repository.awaitIdle() }
        database.erase()
        database.writableDatabase.delete("migration", null, null)
        context.getSharedPreferences("fitness", Context.MODE_PRIVATE).edit().clear().commit()
        Unit
    }
    @Test fun avatarIsEncryptedAndDeletionRemovesIt() {
        val bitmap = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888)
        val source = java.io.File(context.cacheDir, "test-photo.png")
        try {
            source.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            val path = AvatarStore(context).importPhoto(android.net.Uri.fromFile(source))
            assertNull(android.graphics.BitmapFactory.decodeFile(path))
            val decoded = AvatarStore(context).decode(path)!!
            assertEquals(4, decoded.width); decoded.recycle()
            FitnessStore(context).deleteAvatars()
            assertFalse(java.io.File(path).exists())
        } finally { source.delete(); bitmap.recycle() }
    }
    @Test fun unchangedRowsKeepTheirCiphertextAndExportOmitsFriends() {
        val store = FitnessStore(context); store.initialize()
        val log = WorkoutLog(1, WorkoutType.Run, 60, LocalDate.now())
        store.saveSessions(listOf(log))
        fun payload() = database.readableDatabase.rawQuery("SELECT payload FROM records WHERE category='sessions' AND position=0", null).use { it.moveToFirst(); it.getBlob(0) }
        val before = payload()
        store.saveSessions(listOf(log, log.copy(id = 2)))
        assertArrayEquals(before, payload())
        val export = org.json.JSONObject(store.exportOwnData())
        assertEquals(2, export.getJSONArray("sessions").length())
        assertFalse(export.has("friends"))
        database.close()
        assertEquals(2, store.sessions().size)
    }
    @Test fun cityRoundTripsAlongsideSessionsWithoutLocation() {
        val store = FitnessStore(context)
        store.initialize()
        val walk = WorkoutLog(1, WorkoutType.Walk, 900, LocalDate.now(), city = "Dublin")
        val run = WorkoutLog(2, WorkoutType.Run, 300, LocalDate.now())
        store.saveSessions(listOf(walk, run))
        assertEquals(listOf(walk, run), store.sessions())
        val export = org.json.JSONObject(store.exportOwnData()).getJSONArray("sessions")
        assertEquals("Dublin", export.getJSONObject(0).getString("city"))
        assertFalse(export.getJSONObject(1).has("city"))
    }

    @Test fun failedMigrationKeepsLegacySourceAndRollsBack() {
        val legacy = context.getSharedPreferences("fitness", Context.MODE_PRIVATE)
        legacy.edit().putString("sessions", "invalid JSON").commit()
        assertThrows(Exception::class.java) { FitnessStore(context).initialize() }
        assertEquals("invalid JSON", legacy.getString("sessions", null))
        database.readableDatabase.rawQuery("SELECT COUNT(*) FROM migration", null).use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }
    }
    @Test fun migrationIsEncryptedAndRunsOnlyOnce() {
        val legacy = context.getSharedPreferences("fitness", Context.MODE_PRIVATE)
        legacy.edit().putString("name", "Private User").putInt("move", 720)
            .putString("sessions", "[{\"id\":42,\"type\":\"Walk\",\"seconds\":120,\"date\":\"2026-01-01\"}]").commit()
        val store = FitnessStore(context); store.initialize()
        assertEquals("Private User", store.account().name)
        assertEquals(720, store.goals().move)
        assertEquals(42L, store.sessions().single().id)
        assertTrue(legacy.all.isEmpty())
        database.readableDatabase.rawQuery("SELECT payload FROM records", null).use { c ->
            while (c.moveToNext()) assertFalse(c.getBlob(0).toString(Charsets.UTF_8).contains("Private User"))
        }
        legacy.edit().putString("name", "Stale source").commit()
        store.initialize()
        assertEquals("Private User", FitnessStore(context).account().name)
    }
    @Test fun failedTransactionRollsBackEveryWrite() {
        val store = FitnessStore(context); store.initialize(); store.saveGoals(Goals(100, 20, 10))
        assertThrows(IllegalStateException::class.java) {
            store.transaction { store.saveGoals(Goals(900, 60, 12)); store.setPendingMoveGoal(true); error("Transaction cancelled") }
        }
        assertEquals(100, store.goals().move)
        assertFalse(store.pendingMoveGoal())
    }
    @Test fun repositorySerializesWritesAndDuplicateSessionDoesNotDoubleCount() = runBlocking {
        val repo = FitnessRepository(FitnessStore(context))
        try {
            withTimeout(10000) { repo.awaitIdle() }
            val log = WorkoutLog(123, WorkoutType.Walk, 120, LocalDate.now())
            repo.saveSession(log); repo.saveSession(log)
            repo.saveSession(log.copy(id = 124, seconds = 180))
            withTimeout(10000) { repo.awaitIdle() }
            assertNull(repo.state.value.storageError)
            assertEquals(2, repo.state.value.sessions.size)
            assertEquals(5, repo.state.value.activity.single().day.exercise)
            assertEquals(2, FitnessStore(context).sessions().size)
            repo.eraseAll()
            withTimeout(10000) { repo.awaitIdle() }
            assertTrue(repo.state.value.sessions.isEmpty())
            assertNull(repo.state.value.profile)
        } finally { repo.close() }
    }
    @Test fun appendPreservesLongHistoryAndUpdatesExistingDay() = runBlocking {
        val store = FitnessStore(context)
        store.initialize()
        val today = LocalDate.now()
        val history = (1L..500L).map { WorkoutLog(it, WorkoutType.Walk, 60, today) }
        store.saveSessions(history)
        val repo = FitnessRepository(store)
        try {
            withTimeout(60_000) { repo.awaitIdle() }
            repo.saveActivity(ActivityDay(today, 10, 7, 1, 200, 0.1))
            withTimeout(60_000) { repo.awaitIdle() }
            val elapsed = List(3) { index ->
                val start = android.os.SystemClock.elapsedRealtime()
                repo.saveSession(WorkoutLog(501L + index, WorkoutType.Run, 60, today))
                withTimeout(60_000) { repo.awaitIdle() }
                android.os.SystemClock.elapsedRealtime() - start
            }
            android.util.Log.i("WorkoutSaveTiming", "500 existing sessions, save times (ms) = $elapsed")
            assertNull(repo.state.value.storageError)
            assertEquals(history, store.sessions().take(history.size))
            assertEquals(repo.state.value.savedSessions, store.sessions())
            assertEquals(503, store.sessions().size)
            assertEquals(10, store.activity().single().day.exercise)
            assertEquals(store.activity(), repo.state.value.activity)
        } finally { repo.close() }
    }

    @Test fun crossMidnightSaveBackfillsHistoryAndFailedSaveRollsBack() = runBlocking {
        val store = FitnessStore(context)
        val repo = FitnessRepository(store)
        try {
            val today = LocalDate.now()
            val yesterday = today.minusDays(1)
            repo.saveActivity(ActivityDay(today, 5, 0, 0, 0, 0.0))
            val effort = HourEffort(90_000, 2.0)
            val measurements = WorkoutMeasurements(
                hours = mapOf(yesterday.atTime(23, 0) to effort, today.atStartOfDay() to effort),
                tracksEffort = true,
            )
            val log = WorkoutLog(1, WorkoutType.Walk, 180, today, measurements)
            repo.saveSession(log)
            withTimeout(10_000) { repo.awaitIdle() }
            val days = store.activity().map { it.day }
            assertEquals(listOf(yesterday, today), days.map { it.date })
            assertEquals(listOf(2, 7), days.map { it.move })
            assertEquals(listOf(1, 1), days.map { it.stand })
            assertEquals(listOf(0, 3), days.map { it.exercise })
            val before = repo.state.value
            val invalidHours = measurements.hours + (today.plusDays(1).atStartOfDay() to effort)
            repo.saveSession(log.copy(id = 2, measurements = measurements.copy(hours = invalidHours)))
            withTimeout(10_000) { repo.awaitIdle() }
            assertNotNull(repo.state.value.storageError)
            assertEquals(before.savedSessions, repo.state.value.savedSessions)
            assertEquals(before.activity, repo.state.value.activity)
            assertEquals(before.savedSessions, store.sessions())
            assertEquals(before.activity, store.activity())
        } finally { repo.close() }
    }

    @Test fun friendsRoundTripUpdateAndDelete() {
        val store = FitnessStore(context); store.initialize()
        val friend = Friend("Friend", "F", 0, listOf(ActivityDay(LocalDate.now(), 50, 5, 1, 500, 0.3)), "Walk", "Shared deliberately")
        store.saveFriends(listOf(friend))
        assertEquals(listOf(friend), FitnessStore(context).friends())
        store.saveFriends(listOf(friend.copy(highlight = "Updated")))
        assertEquals("Updated", store.friends().single().highlight)
        store.saveFriends(emptyList()); assertTrue(store.friends().isEmpty())
    }
    @Test fun tamperingIsNotSilentlyConvertedToEmptyHistory() {
        val store = FitnessStore(context); store.initialize(); store.saveSessions(listOf(WorkoutLog(1, WorkoutType.Run, 60, LocalDate.now())))
        database.writableDatabase.execSQL("UPDATE records SET payload=zeroblob(40) WHERE category='sessions'")
        assertThrows(Exception::class.java) { store.sessions() }
    }
}

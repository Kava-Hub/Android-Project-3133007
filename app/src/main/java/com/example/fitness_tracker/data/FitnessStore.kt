package com.example.fitness_tracker.data

import com.example.fitness_tracker.domain.ActivityEntry
import com.example.fitness_tracker.sensors.HourEffort
import java.time.LocalDateTime
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

// Convert Kotlin models to stored values and rebuild them when the app opens.
internal class FitnessStore(private val context: Context) {
    private val prefs = EncryptedDatabase.get(context)

    // Migrate older records and profile photos before the repository reads them.
    fun initialize() {
        prefs.migrate()
        val old = account().avatar
        if (old != null && old.endsWith(".png")) {
            val file = java.io.File(old)
            if (file.parentFile == context.filesDir && file.exists()) {
                val encrypted = AvatarStore(context).encryptLegacy(file)
                saveAccount(account().copy(avatar = encrypted))
                file.delete()
            }
        }
    }
    fun deleteAvatar(path: String?) {
        path?.let { java.io.File(it) }?.takeIf { it.parentFile == context.filesDir && it.name.startsWith("avatar-") }?.delete()
    }
    fun deleteAvatars() { context.filesDir.listFiles()?.filter { it.name.startsWith("avatar-") }?.forEach { it.delete() } }
    // Rebuild the friend cards and their daily totals for the Sharing tab.
    fun friends(): List<Friend> {
        val array = JSONArray(prefs.getString("friends", "[]"))
        return List(array.length()) { i ->
            val f = array.getJSONObject(i); val week = f.getJSONArray("week")
            Friend(f.getString("name"), f.getString("initials"), f.getInt("palette"), List(week.length()) { j ->
                val d = week.getJSONObject(j)
                ActivityDay(
                    LocalDate.parse(d.getString("date")),
                    d.getInt("move"),
                    d.getInt("exercise"),
                    d.getInt("stand"),
                    d.getInt("steps"),
                    d.getDouble("distance")
                )
            }, f.getString("headline"), f.getString("highlight"))
        }
    }

    fun saveFriends(friends: List<Friend>) {
        require(friends.all { it.week.isNotEmpty() })
        val array = JSONArray()
        friends.forEach { f ->
            val week = JSONArray()
            f.week.forEach {
                d -> week.put(
                JSONObject()
                    .put("date", d.date.toString())
                    .put("move", d.move)
                    .put("exercise", d.exercise)
                    .put("stand", d.stand)
                    .put("steps", d.steps)
                    .put("distance", d.distance)
                )
            }
            array.put(
                JSONObject()
                    .put("name", f.name)
                    .put("initials", f.initials)
                    .put("palette", f.palette)
                    .put("week", week)
                    .put("headline", f.headline)
                    .put("highlight", f.highlight)
            )
        }
        prefs.edit().putString("friends", array.toString()).apply()
    }
    fun <T> transaction(block: () -> T): T = prefs.transaction(block)
    fun erase() = prefs.erase()

    // Read the user's profile, sessions, activity and settings together for the JSON export.
    fun exportOwnData(): String = transaction {
        JSONObject().put("formatVersion", 1)
            .put("profile", prefs.getString("profile", null)?.let(::JSONObject) ?: JSONObject.NULL)
            .put("sessions", JSONArray(prefs.getString("sessions", "[]")))
            .put("activity", JSONArray(prefs.getString("activity", "[]")))
            .put("goals", JSONObject().put("move", goals().move).put("exercise", goals().exercise).put("stand", goals().stand))
            .put("name", account().name).put("units", account().units.name).toString(2)
    }

    fun visibleCards() = prefs.getStringSet("cards", null)?.let { names ->
        Category.entries.filter { it.name in names }.toSet()
    } ?: Category.entries.toSet()

    fun saveCards(cards: Set<Category>) {
        prefs.edit().putStringSet("cards", cards.map { it.name }.toSet()).apply()
    }

    fun goals() = Goals(prefs.getInt("move", 600), prefs.getInt("exercise", 30), prefs.getInt("stand", 12))
    fun goalsConfirmed() = prefs.getBoolean("goals_confirmed", false)

    fun saveGoals(goals: Goals) {
        prefs.edit().putInt("move", goals.move).putInt("exercise", goals.exercise)
            .putInt("stand", goals.stand).putBoolean("goals_confirmed", true).apply()
    }

    // Read each workout and restore its measurements when the record includes them.
    fun sessions(): List<WorkoutLog> = run {
        val array = JSONArray(prefs.getString("sessions", "[]") ?: "[]")
        List(array.length()) { index ->
            val item = array.getJSONObject(index)
            WorkoutLog(
                item.getLong("id"), WorkoutType.valueOf(item.getString("type")),
                item.getLong("seconds"), LocalDate.parse(item.getString("date")),
                // Older sessions contain duration only.
                item.optJSONObject("measurements")?.let { m ->
                    com.example.fitness_tracker.sensors.WorkoutMeasurements(m.getInt("steps"), m.getDouble("metres"),
                        m.getInt("flights"), m.getLong("observedMs"), m.getLong("movingMs"),
                        hours = m.optJSONArray("hours")?.let { array ->
                            (0 until array.length()).associate { i ->
                                val hour = array.getJSONObject(i)
                                LocalDateTime.parse(hour.getString("hour")) to HourEffort(hour.getLong("ms"), hour.getDouble("kcal"))
                            }
                        }.orEmpty(), tracksEffort = m.has("hours"))
                },
                city = item.optString("city").takeIf { it.isNotBlank() },
            )
        }
    }

    private fun sessionJson(session: WorkoutLog): JSONObject =
        JSONObject().put("id", session.id).put("type", session.type.name)
            .put("seconds", session.seconds).put("date", session.date.toString()).apply {
                session.city?.let { put("city", it) }
                session.measurements?.let { m -> put("measurements", JSONObject()
                    .put("steps", m.steps).put("metres", m.metres).put("flights", m.flights)
                    .put("observedMs", m.observedMs).put("movingMs", m.movingMs).apply {
                        if (m.tracksEffort) put("hours", JSONArray().apply {
                            // Store hourly aggregates only. Older sessions keep their original fields.
                            for ((hour, effort) in m.hours) put(JSONObject().put("hour", hour.toString())
                                .put("ms", effort.movingMs).put("kcal", effort.activeKcal))
                        })
                    }) }
            }

    fun appendSession(position: Int, session: WorkoutLog) =
        prefs.writeRecord("sessions", position, sessionJson(session).toString(), replace = false)

    fun saveSessions(sessions: List<WorkoutLog>) {
        val array = JSONArray()
        sessions.forEach { array.put(sessionJson(it)) }
        prefs.edit().putString("sessions", array.toString()).apply()
    }

    fun profile(): UserProfile? = run {
        val json = JSONObject(prefs.getString("profile", null) ?: return null)
        UserProfile(LocalDate.parse(json.getString("birthDate")),
            BiologicalSex.valueOf(json.getString("sex")), json.getDouble("heightCm"), json.getDouble("weightKg"))
    }

    fun saveProfile(profile: UserProfile) {
        val json = JSONObject().put("birthDate", profile.dateOfBirth.toString())
            .put("sex", profile.sex.name).put("heightCm", profile.heightCm).put("weightKg", profile.weightKg)
        prefs.edit().putString("profile", json.toString()).apply()
    }

    fun onboardingComplete() = prefs.getBoolean("onboarding_complete", false)

    fun completeOnboarding() {
        prefs.edit().putBoolean("onboarding_complete", true).apply()
    }

    fun account() = AccountSettings(
        prefs.getString("name", "Athlima User") ?: "Athlima User", prefs.getString("avatar", null),
        MeasureUnits.valueOf(prefs.getString("units", "Metric") ?: "Metric"),
        prefs.getBoolean("stand_reminders", false), prefs.getBoolean("goal_completions", true),
        prefs.getBoolean("activity_sharing", false),
    )
    fun saveAccount(account: AccountSettings) {
        prefs.edit().putString("name", account.name).putString("avatar", account.avatar)
            .putString("units", account.units.name).putBoolean("stand_reminders", account.standReminders)
            .putBoolean("goal_completions", account.goalCompletions).putBoolean("activity_sharing", account.activitySharing).apply()
    }

    // Load daily totals together with the goals used to score that day.
    fun activity(): List<ActivityEntry> = run {
        val array = JSONArray(prefs.getString("activity", "[]"))
        List(array.length()) { i ->
            val v = array.getJSONObject(i)
            ActivityEntry(
                ActivityDay(LocalDate.parse(v.getString("date")),
                    v.getInt("move"),
                    v.getInt("exercise"),
                    v.getInt("stand"),
                    v.getInt("steps"),
                    v.getDouble("distance")
                ),
                Goals(v.getInt("moveGoal"), v.getInt("exerciseGoal"), v.getInt("standGoal")), v.optBoolean("newGoal"))
        }
    }
    private fun activityJson(e: ActivityEntry): JSONObject =
        JSONObject().put("date", e.day.date.toString()).put("move", e.day.move)
            .put("exercise", e.day.exercise).put("stand", e.day.stand).put("steps", e.day.steps).put("distance", e.day.distance)
            .put("moveGoal", e.goals.move).put("exerciseGoal", e.goals.exercise).put("standGoal", e.goals.stand).put("newGoal", e.newMoveGoal)

    fun writeActivity(position: Int, entry: ActivityEntry, replace: Boolean) =
        prefs.writeRecord("activity", position, activityJson(entry).toString(), replace)

    fun saveActivity(entries: List<ActivityEntry>) {
        val array = JSONArray()
        entries.forEach { array.put(activityJson(it)) }
        prefs.edit().putString("activity", array.toString()).apply()
    }
    fun pendingMoveGoal() = prefs.getBoolean("pending_move_goal", false)
    fun setPendingMoveGoal(pending: Boolean) { prefs.edit().putBoolean("pending_move_goal", pending).apply() }
}

package com.example.fitness_tracker.data

import com.example.fitness_tracker.domain.*
import kotlin.math.roundToInt
import com.example.fitness_tracker.sensors.*
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

// Keep the saved records together and build the week, award list and newest-first history for the UI.
internal data class FitnessState(
    val goals: Goals = Goals(),
    val goalsConfirmed: Boolean = false,
    val cards: Set<Category> = Category.entries.toSet(),
    val savedSessions: List<WorkoutLog> = emptyList(),
    val profile: UserProfile? = null,
    val onboardingComplete: Boolean = false,
    val account: AccountSettings = AccountSettings(),
    val activity: List<ActivityEntry> = emptyList(),
    val loading: Boolean = true,
    val storageError: String? = null,
    val friends: List<Friend> = emptyList(),
) {
    val awards get() = Awards.evaluate(activity.filter { it.day.date <= LocalDate.now() })
    val week get() = (6 downTo 0).map { offset ->
        val date = LocalDate.now().minusDays(offset.toLong())
        activity.firstOrNull { it.day.date == date }?.day ?: ActivityDay(date, 0, 0, 0, 0, 0.0)
    }
    val sessions get() = savedSessions.asReversed()
}

// Run storage operations in the order they arrive and publish the resulting state to the screens.
internal class FitnessRepository(private val store: FitnessStore) {
    private val mutableState = MutableStateFlow(FitnessState())
    val state = mutableState.asStateFlow()
    private val queue = Channel<() -> Unit>(Channel.UNLIMITED)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    init {
        scope.launch {
            try { store.initialize(); reload() }
            catch (_: Exception) { mutableState.update { it.copy(loading = false, storageError = "Stored data could not be opened. Restart the app to retry. Your data has been preserved.") } }
            for (action in queue) {
                try { action() }
                catch (_: Exception) { mutableState.update { it.copy(storageError = "Your changes could not be saved. Restart the app to retry.") } }
            }
        }
    }
    // Place a marker behind pending writes so callers can wait for them to finish.
    suspend fun awaitIdle() {
        val completed = CompletableDeferred<Unit>()
        check(queue.trySend { completed.complete(Unit) }.isSuccess)
        completed.await()
    }
    fun close() { queue.close(); scope.cancel() }
    private fun reload() {
        mutableState.value = FitnessState(store.goals(), store.goalsConfirmed(), store.visibleCards(), store.sessions(),
            store.profile(), store.onboardingComplete(), store.account(), store.activity(), loading = false, friends = store.friends())
    }
    // Queue each change on the storage coroutine and check for a previous storage error before writing.
    private fun dispatch(action: () -> Unit) {
        check(queue.trySend { check(state.value.storageError == null) { "Storage unavailable" }; action() }.isSuccess)
    }
    fun saveGoals(goals: Goals) = dispatch { commitGoals(goals) }
    fun saveCards(cards: Set<Category>) = dispatch { commitCards(cards) }
    fun saveSession(log: WorkoutLog, saved: (FitnessState) -> Unit = {}) = dispatch { val before = state.value; commitSession(log); if (before != state.value) saved(before) }
    fun saveProfile(profile: UserProfile) = dispatch { commitProfile(profile) }
    fun completeOnboarding() = dispatch { commitOnboarding() }
    fun saveAccount(account: AccountSettings) = dispatch { commitAccount(account) }
    fun saveActivity(day: ActivityDay, saved: (FitnessState) -> Unit = {}) = dispatch { val before = state.value; commitActivity(day); saved(before) }
    fun eraseAll() = dispatch { store.erase(); store.deleteAvatars(); reload() }
    fun saveFriends(friends: List<Friend>) = dispatch { store.saveFriends(friends); reload() }

    private fun commitGoals(goals: Goals) {
        require(goals.move > 0 && goals.exercise > 0 && goals.stand in 1..24)
        store.transaction {
            if (state.value.goalsConfirmed && state.value.goals.move != goals.move) store.setPendingMoveGoal(true)
            store.saveGoals(goals)
        }
        mutableState.update { it.copy(goals = goals, goalsConfirmed = true) }
    }
    private fun commitCards(cards: Set<Category>) {
        store.saveCards(cards)
        mutableState.update { it.copy(cards = cards) }
    }
    private fun commitSession(log: WorkoutLog) {
        require(log.id > 0 && log.seconds in 0..604800 && log.date <= LocalDate.now())
        // Ignore a second save of the same session so its minutes and steps are only added once.
        if (state.value.savedSessions.any { it.id == log.id }) return
        val before = state.value
        val old = state.value.activity.firstOrNull { it.day.date == log.date }?.day ?: ActivityDay(log.date, 0, 0, 0, 0, 0.0)
        // Merge measured activity once, in the same transaction as the workout.
        val day = old.copy(exercise = Math.addExact(old.exercise, (log.seconds / 60).toInt()),
            steps = Math.addExact(old.steps, log.measurements?.steps ?: 0),
            distance = old.distance + (log.measurements?.metres ?: 0.0) / 1000)
        val activity = store.transaction {
            store.appendSession(before.savedSessions.size, log)
            var entries = before.activity
            // Compare all saved hour buckets so separate workouts can complete the same hour only once.
            val added = log.measurements?.hours.orEmpty()
            val dates = added.keys.map { it.toLocalDate() }.toSet() + log.date
            val priorHours = if (added.isEmpty()) emptyMap() else before.savedSessions.effortByHour(dates)
            for (date in dates.sorted()) {
                val base = if (date == log.date) day else state.value.activity.firstOrNull { it.day.date == date }?.day
                    ?: ActivityDay(date, 0, 0, 0, 0, 0.0)
                // Round the combined energy before and after this save so small fractions carry across workouts.
                val oldEnergy = priorHours.filterKeys { it.toLocalDate() == date }.values.sumOf { it.activeKcal }
                val increments = added.filterKeys { it.toLocalDate() == date }
                val newEnergy = oldEnergy + increments.values.sumOf { it.activeKcal }
                val newHours = increments.count { (hour, effort) ->
                    val previous = priorHours[hour]?.movingMs ?: 0L
                    previous < STAND_THRESHOLD_MS && previous + effort.movingMs >= STAND_THRESHOLD_MS
                }
                entries = persistActivity(entries, base.copy(move = base.move + (newEnergy.roundToInt() - oldEnergy.roundToInt()),
                    stand = (base.stand + newHours).coerceAtMost(24)))
            }
            entries
        }
        mutableState.value = before.copy(savedSessions = before.savedSessions + log, activity = activity)
    }
    private fun commitProfile(profile: UserProfile) {
        require(profile.dateOfBirth <= LocalDate.now() && profile.heightCm.isFinite() && profile.heightCm in 30.0..275.0 && profile.weightKg.isFinite() && profile.weightKg in 1.0..454.0)
        store.saveProfile(profile)
        mutableState.update { it.copy(profile = profile) }
    }
    private fun commitOnboarding() {
        store.completeOnboarding()
        mutableState.update { it.copy(onboardingComplete = true) }
    }
    private fun commitAccount(account: AccountSettings) {
        require(account.name.isNotBlank() && account.name.length <= 60)
        val oldAvatar = state.value.account.avatar
        store.saveAccount(account)
        if (oldAvatar != account.avatar) store.deleteAvatar(oldAvatar)
        mutableState.update { it.copy(account = account) }
    }

    private fun commitActivity(day: ActivityDay) {
        val activity = store.transaction { persistActivity(state.value.activity, day) }
        mutableState.update { it.copy(activity = activity) }
    }
    // Keep the goals that applied on this date so editing today's targets preserves earlier award history.
    private fun persistActivity(entries: List<ActivityEntry>, day: ActivityDay): List<ActivityEntry> {
        require(day.date <= LocalDate.now() && day.move >= 0 && day.exercise >= 0 && day.stand in 0..24 && day.steps >= 0 && day.distance.isFinite() && day.distance >= 0)
        val position = entries.indexOfFirst { it.day.date == day.date }
        val prior = entries.getOrNull(position)
        val pending = store.pendingMoveGoal() && day.date == LocalDate.now()
        val entry = ActivityEntry(day, if (pending) state.value.goals else prior?.goals ?: state.value.goals,
            prior?.newMoveGoal == true || (pending && day.move >= state.value.goals.move))
        if (pending && entry.newMoveGoal) store.setPendingMoveGoal(false)
        // Legacy imports may be unordered. Preserve chronological order and collapse edits to one date.
        val sorted = (1 until entries.size).all { entries[it - 1].day.date < entries[it].day.date }
        if (sorted && position >= 0) {
            store.writeActivity(position, entry, replace = true)
            return entries.toMutableList().apply { set(position, entry) }
        }
        if (sorted && (entries.isEmpty() || entries.last().day.date < day.date)) {
            store.writeActivity(entries.size, entry, replace = false)
            return entries + entry
        }
        val updated = (entries.filterNot { it.day.date == day.date } + entry).sortedBy { it.day.date }
        store.saveActivity(updated)
        return updated
    }
}

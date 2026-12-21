package de.adly

import java.time.Clock

data class RouteItem(val lesson: Lesson, val run: Session, val completed: Boolean, val unlocked: Boolean) {
    val id get() = lesson.mission.id
    val continuing get() = run.started && run.completedAt == null
}

data class PilotState(val items: List<RouteItem>, val recent: String? = null,
    val daily: DailyState? = null, val dailyError: String? = null,
    val bonus: GameState? = null, val issue: String? = null) {
    val primary get() = items.firstOrNull { !it.completed }
    val active get() = items.singleOrNull { it.run.inExercise }
    val uniqueCount get() = items.sumOf { if (it.completed) it.lesson.exercises.size else it.run.finishedCount }
    val total get() = items.sumOf { it.lesson.exercises.size }
    val commandKey get() = (active?.run?.commandKey ?: items.joinToString { it.run.commandKey }) +
        daily?.key.orEmpty() + "/${bonus?.progress?.moves}"
}

class PilotRepository(private val sections: List<Section>, private val dao: ProgressDao,
    content: DailyContent? = null, private val dailyError: String? = null,
    private val game: Courtyard? = null, private val issue: String? = null,
    private val clock: () -> Clock = { Clock.systemDefaultZone() }) {
    private val daily = content?.let { DailyRepository(it, sections, dao, clock) }
    fun resume(): PilotState {
        val history = dao.history().filter { it.courseVersion == sections.first().first.version }
        val completed = history.map { it.missionId }.toSet()
        var unlocked = true
        val items = sections.map { section ->
            val lesson = section.lessonFor(dao.current(section.id, section.first.version))
            val run = LessonRepository(lesson, dao).resume()
            val item = RouteItem(lesson, run, section.id in completed, unlocked)
            unlocked = unlocked && item.completed
            item
        }
        val bonus = runCatching {
            game?.takeIf { it.unlock in completed }?.let { it.restore(dao.bonus(it.id)) }
        }
        // Keep a schedule from a newer content pack intact if this installation cannot read that pack.
        val practice = runCatching { daily?.resume() }
        return PilotState(items, history.firstOrNull()?.missionId, practice.getOrNull(),
            if (practice.isFailure) "daily_state" else dailyError, bonus.getOrNull(),
            if (bonus.isFailure) "hof8 · progress" else issue)
    }

    fun apply(state: PilotState, action: Action): PilotState {
        val practice = state.daily
        val gameState = state.bonus
        if (action is GameAction || gameState?.progress?.active == true && action != DailyAction.Refresh) {
            if (gameState == null || state.active != null || practice?.training != null || practice?.topic != null)
                return state
            return state.copy(bonus = gameState.apply(dao, action))
        }
        if (daily != null && practice != null &&
            (action is DailyAction || practice.training != null || practice.topic != null)) {
            return state.copy(daily = daily.apply(practice, action))
        }
        val active = state.active
        val item = if (action is Action.Enter) {
            if (active != null) return state
            state.items.singleOrNull { it.id == action.sectionId && it.unlocked } ?: return state
        } else active ?: return state
        val observer = daily.takeIf { practice != null }
        val next = LessonRepository(item.lesson, dao, clock(), practice = observer).apply(item.run,
            if (action is Action.Enter) Action.Open else action)
        if (next == item.run) return state
        if (next.completedAt != null) return resume()
        val updated = if (observer != null && (action == Action.Back || action == Action.Submit ||
            action is Action.Rate || action == Action.Hint || action == Action.Next ||
            next.current.pairs.isNotEmpty())) {
            // Statistics are only visible outside a lesson. Avoid reading past runs on every pair.
            observer.resume(if (action == Action.Back || action == Action.Submit || next.current.result)
                null else practice?.stats)
        } else practice
        return state.copy(daily = updated, items = state.items.map { if (it.id == item.id) it.copy(run = next) else it })
    }
}

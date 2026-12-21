package de.adly

import java.time.Clock
import kotlinx.serialization.json.Json
import kotlin.random.Random

sealed interface DailyAction : Action {
    data class Start(val keys: List<String>) : DailyAction
    data object Resume : DailyAction
    data class Rate(val grade: Grade) : DailyAction
    data class Rule(val id: String) : DailyAction
    data object Practice : DailyAction
    data object SkipWrong : DailyAction
    data object Refresh : DailyAction
}

data class FirstAnswer(val skill: String, val passed: Boolean, val error: Boolean, val corrected: Boolean)
data class Stats(val first: List<FirstAnswer>, val supported: Int, val finished: Int,
    val self: Int, val written: Int, val cards: Int, val reviews: Int, val mini: Int)

data class DailyState(val content: DailyContent, val schedule: Schedule, val day: Long, val stats: Stats,
    val lesson: Lesson? = null) {
    val topic = content.topics[schedule.article]
    val mini get() = schedule.mini
    val due get() = schedule.due(day)
    val training get() = schedule.training.takeIf { schedule.running }
    val key get() = "${training?.key}/${topic?.id}/${mini?.attemptId}/${mini?.result}"
}

private fun Schedule.row() = DailyRecord(payload = Json.encodeToString(this))
private fun DailyRecord.decode() = Json.decodeFromString<Schedule>(payload)

class DailyRepository(private val content: DailyContent, private val sections: List<Section>,
    private val dao: ProgressDao, private val clock: () -> Clock, private val random: Random = Random.Default) {
    private val version = sections.first().first.version

    private fun lessonFor(id: String, variant: String?) = sections.single { section ->
        section.first.exercises.any { it.id == id }
    }.variants.single { it.variantId == variant }

    private fun reviewLesson(item: Review): Lesson? {
        val d = item.debt ?: return null
        if (item.card != null) return null
        val lesson = lessonFor(d.task, d.variant)
        return lesson.copy(exercises = listOf(lesson.exercise(d.task)))
    }

    private fun bootstrap(day: Long): Schedule {
        var schedule = Schedule()
        for (run in dao.runs(version)) {
            val section = sections.find { it.id == run.missionId } ?: continue
            if (run.completedAt != null) {
                for (word in content.words.values.filter { it.module == section.id })
                    schedule = schedule.learn(word.id, day)
                continue
            }
            val lesson = section.lessonFor(run)
            for ((id, step) in run.steps) {
                val task = lesson.exercise(id)
                val indices = when (task.content) {
                    is Matching -> step.solved.map { it.left }
                    is Recall -> step.ratings.indices.toList()
                    else -> emptyList()
                }
                for (index in indices) content.word(lesson, task, index)?.let {
                    schedule = schedule.learn(it.id, day)
                }
            }
        }
        dao.store(null, schedule.row(), null)
        return checkNotNull(dao.record()).decode()
    }

    private fun stats(): Stats {
        val runs = dao.runs(version).distinctBy { it.missionId }
        val attempts = dao.attempts(version).filter { a -> runs.any { it.runId == a.runId } }
            .groupBy { it.taskId }
        val first = attempts.mapNotNull { (id, history) ->
            val a = history.first()
            val link = content.links[id] ?: return@mapNotNull null
            if (a.grading != "key" || a.correct == null) return@mapNotNull null
            val step = runs.single { it.runId == a.runId }.steps[id] ?: return@mapNotNull null
            val error = !a.correct || a.retry || step.pairs.any { !it.correct }
            FirstAnswer(link.skill, !error && !a.hintUsed && step.heard != false, error, error && step.done)
        }
        val steps = runs.flatMap { it.steps.values }.filter { it.done }
        return Stats(first, steps.count { it.supported }, steps.size,
            steps.count { it.ratings.isNotEmpty() }, steps.count { it.checks.isNotEmpty() },
            dao.countEvents("card"), dao.countEvents("review"), dao.countEvents("rule"))
    }

    fun resume(previous: Stats? = null): DailyState {
        val day = clock().day()
        val schedule = dao.record()?.decode() ?: bootstrap(day)
        if (schedule.cards.values.any { it.word !in content.words } ||
            schedule.debts.values.any { it.task !in content.links } ||
            schedule.article != null && schedule.article !in content.topics) invalid("daily_state", "material")
        return DailyState(content, schedule, day, previous ?: stats(), schedule.training?.let { reviewLesson(it.item) })
    }

    // Invoked inside the same Room transaction as the original lesson attempt.
    fun observe(lesson: Lesson, before: Session, after: Session, day: Long) {
        if (!before.inExercise) return
        val task = lesson.exercise(before.taskId)
        val prev = before.current
        val step = after.steps.getValue(task.id)
        if (after.completedAt == null && before.taskId == after.taskId &&
            prev.result == step.result && prev.pairs.size == step.pairs.size &&
            prev.hintUsed == step.hintUsed && prev.ratings.size == step.ratings.size) return
        val old = checkNotNull(dao.record()).decode()
        var s = old
        fun assign(card: String? = null, error: Boolean = false, hint: Boolean = false,
            self: Boolean = false, checks: Set<String> = emptySet(), id: String = task.id) {
            s = s.assign(Debt(id, after.variantId, day + 1, card, if (error) 2 else null,
                error, hint, self, checks))
        }
        if (after.completedAt != null) {
            for (w in content.words.values.filter { it.module == lesson.mission.id })
                s = s.learn(w.id, day + 1)
        }
        if (step.pairs.size > prev.pairs.size) {
            val pair = step.pairs.last()
            val word = content.word(lesson, task, pair.left)
            if (pair.correct && word != null) s = s.learn(word.id, day + 1)
            if (!pair.correct) assign(word?.let { Card(it.id, Direction.DE_RU, day).key },
                error = true, hint = step.hintUsed)
        } else if (step.hintUsed && !prev.hintUsed) assign(hint = true)
        if (after.taskId != before.taskId && after.current.hintUsed) assign(id = after.taskId, hint = true)
        if (step.wrong && !prev.wrong) assign(error = true)
        if (step.ratings.size > prev.ratings.size) {
            val word = content.word(lesson, task, prev.ratings.size)
            if (word != null) s = s.learn(word.id, day + 1)
            if (!step.ratings.last()) assign(word?.let { Card(it.id, Direction.RU_DE, day).key }, self = true)
        }
        if (step.done && !prev.done) {
            val checks = step.checks.filterValues { it != Mark.YES }.keys
            if (checks.isNotEmpty()) assign(self = true, checks = checks)
            val count = lesson.position(task.id) + 1
            s = s.complete(task.id, count % lesson.blockSize == 0 || count == lesson.exercises.size, day)
        }
        if (s != old) dao.saveDaily(s.row())
    }

    fun apply(state: DailyState, action: Action): DailyState {
        val now = clock()
        val day = now.day()
        val old = state.schedule
        val t = state.training
        var s = old
        var event: PracticeEvent? = null
        val topic = state.topic
        if (action == DailyAction.Refresh) return state.copy(day = day)
        fun article(id: String?, step: Step?): DailyState {
            val next = s.copy(article = id, mini = step)
            if (!dao.store(old.row(), next.row(), event)) return resume()
            return state.copy(schedule = next, day = day, stats = if (event != null) stats() else state.stats)
        }
        if (action is DailyAction.Rule && action.id in content.topics) return article(action.id, null)
        if (topic != null) {
            val mini = state.mini
            if (action == Action.Back || action == Action.Next)
                return article(topic.id.takeIf { mini != null }, null)
            if (action == DailyAction.Practice && mini == null)
                return article(topic.id, Step(order = topic.question.choices.indices.shuffled(random)))
            if (mini == null || mini.result) return state
            if (action is Action.Select && action.originalIndex in mini.order)
                return article(topic.id, mini.copy(selected = action.originalIndex))
            if (action != Action.Submit || mini.selected == null) return state
            val correct = topic.question.grade(mini.selected)
            val answer = mini.copy(done = correct, wrong = !correct)
            event = PracticeEvent(mini.attemptId, mini.attemptId, "rule", topic.practiceId, day,
                null, correct, false, Json.encodeToString(answer))
            s = s.copy(days = s.days + day)
            return article(topic.id, answer)
        }
        when {
            action == DailyAction.Resume && old.training != null -> s = old.copy(running = true)
            action is DailyAction.Start && old.training == null -> {
                val due = old.due(day).associateBy { it.key }
                val queue = action.keys.distinct().mapNotNull { key ->
                    due[key] ?: old.cards[key]?.let { Review(key, it, null) }
                }
                if (queue.isEmpty()) return state
                s = old.copy(training = Training(queue), running = true)
            }
            t == null -> return state
            action == Action.Back -> s = old.copy(running = false)
            action == DailyAction.SkipWrong && t.session?.current?.wrong == true -> s = old.advance(day)
            t.item.card != null -> when (action) {
                Action.Reveal -> s = old.copy(training = t.copy(flipped = true))
                is DailyAction.Rate -> {
                    s = old.rate(t.key, action.grade, day, content.intervals)
                    event = PracticeEvent("${t.id}/${t.index}", t.id, "card", t.item.key, day,
                        action.grade.name, null, false, Json.encodeToString(t.item))
                }
                else -> return state
            }
            else -> {
                val lesson = checkNotNull(state.lesson)
                val session = checkNotNull(t.session)
                val next = MissionFlow(lesson, random).transition(session, action, now.millis())
                if (session == next) return state
                val step = next.current
                s = old.copy(training = t.copy(session = next))
                val task = lesson.exercises.single()
                if (step.hintUsed && !session.current.hintUsed)
                    s = s.assign(Debt(task.id, next.variantId, day + 1, hint = true))
                if (step.result && !session.current.result) {
                    val success = step.done && !step.supported && step.errors == 0 &&
                        false !in step.ratings && step.checks.values.all { it == Mark.YES }
                    if (step.wrong || step.errors > 0) s = s.assign(Debt(task.id, next.variantId, day + 1, error = true))
                    val doubts = step.checks.filterValues { it != Mark.YES }.keys
                    if (doubts.isNotEmpty() || false in step.ratings)
                        s = s.assign(Debt(task.id, next.variantId, day + 1, self = true, checks = doubts))
                    s = s.settle(t.item.key, day, success)
                    event = PracticeEvent(step.attemptId, t.id, "review", t.item.key, day,
                        null, step.done.takeIf { task.grading == "key" }, step.supported, Json.encodeToString(next), lesson.revision)
                }
                if (next.summary) s = s.advance(day)
            }
        }
        if (s == old) return state
        val training = s.training
        val lesson = training?.let { reviewLesson(it.item) }
        if (lesson != null && training.session == null) {
            val flow = MissionFlow(lesson, random)
            s = s.copy(training = training.copy(session = flow.transition(flow.home(), Action.Open, now.millis())))
        }
        if (!dao.store(old.row(), s.row(), event)) return resume()
        return state.copy(schedule = s, day = day, lesson = lesson, stats = if (event != null) stats() else state.stats)
    }
}

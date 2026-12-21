package de.adly

import java.util.UUID
import kotlin.random.Random
import kotlinx.serialization.Serializable

const val SCENE_LIMIT = 3
fun sceneLimit(id: String?) = if (id == null || id.startsWith("A0.check")) SCENE_LIMIT else 2

@Serializable
data class PairTry(val left: Int, val right: Int, val correct: Boolean)

@Serializable
data class Step(
    val attemptId: String = UUID.randomUUID().toString(),
    val order: List<Int> = emptyList(),
    val rightOrder: List<Int> = emptyList(),
    val selected: Int? = null,
    val right: Int? = null,
    val fragment: Fragment? = null,
    val pairs: List<PairTry> = emptyList(),
    val ratings: List<Boolean> = emptyList(),
    val revealed: Boolean = false,
    val draft: String = "",
    val values: Map<String, String> = emptyMap(),
    val previousDraft: String? = null,
    // Decode v2 data for archival only. New attempts never set these fields.
    @kotlinx.serialization.SerialName("scores") val legacyScores: Map<Int, Int> = emptyMap(),
    @kotlinx.serialization.SerialName("deferred") val legacyDeferred: Boolean = false,
    val sequence: List<Int> = emptyList(),
    val insertAt: Int? = null,
    val compared: Boolean = false,
    val checks: Map<String, Mark> = emptyMap(),
    val formVersion: Int = 0,
    val focusedField: String? = null,
    val cursorStart: Int = 0,
    val cursorEnd: Int = 0,
    val errors: Int = 0,
    val hintUsed: Boolean = false,
    val heard: Boolean? = null,
    val supported: Boolean = false,
    val wrong: Boolean = false,
    val done: Boolean = false,
) {
    val solved get() = pairs.filter { it.correct }
    val result get() = wrong || done
    val needsPractice get() = errors > 0 || supported || false in ratings || checks.values.any { it != Mark.YES }
}

@Serializable
enum class Mark { YES, NO, UNSURE }

sealed interface Action {
    data class Enter(val sectionId: String) : Action
    data class Locate(val range: Fragment) : Action
    data class Playback(val expected: Int, val refund: Boolean = false) : Action
    data object Open : Action
    data object Back : Action
    data object Next : Action
    data object Finish : Action
    data object Edit : Action
    data class Remove(val index: Int) : Action
    data object Hint : Action
    data class Select(val originalIndex: Int, val right: Boolean = false) : Action
    data object Clear : Action
    data object Submit : Action
    data object Retry : Action
    data object Reveal : Action
    data class Rate(val success: Boolean) : Action
    data class Draft(val text: String) : Action
    data class Cursor(val key: String?, val start: Int = 0, val end: Int = 0) : Action
    data class Field(val key: String, val text: String) : Action
    data class Assess(val key: String, val mark: Mark) : Action
}

class MissionFlow(private val lesson: Lesson, private val random: Random = Random.Default) {
    private val tasks = lesson.exercises
    fun home() = Session("", lesson.version, lesson.mission.id, tasks.first().id, emptyMap(),
        revision = lesson.revision, variantId = lesson.variantId)

    private fun fresh(task: Exercise): Step = when (val data = task.content) {
        is ReplyTiles -> Step(order = data.tiles.indices.shuffled(random))
        is Correction -> Step(order = data.choices.indices.shuffled(random))
        is Question -> Step(order = if (lesson.checkpoint) data.choices.indices.toList()
            else data.choices.indices.shuffled(random))
        is Matching -> Step(order = data.left.indices.shuffled(random),
            rightOrder = data.right.indices.shuffled(random))
        else -> Step()
    }

    // Field drafts can predate 03R even when the course revision is unchanged.
    fun upgrade(state: Session): Session {
        if (state.completedAt != null) return state
        if (state.revision == lesson.revision) {
            val form = (lesson.exercise(state.taskId).content as? Writing)?.form ?: return state
            val step = form.restore(state.current)
            return if (step == state.current) state else state.copy(steps = state.steps + (state.taskId to step))
        }
        if (state.missionId != "A0.01") throw CourseError("${state.taskId} · revision")
        // A running 02R lesson keeps its original revision, cards, checks and archive.
        if (state.revision == "02R.1") return state
        if (state.revision != null) throw CourseError("${state.taskId} · revision")
        val revised = state.copy(revision = lesson.revision)
        val reply = tasks.single { it.content is ReplyTiles }
        val letter = tasks.single { it.content is Writing }
        if (reply.id !in state.steps && letter.id !in state.steps) return revised
        val old = state.steps.filterKeys { it == reply.id || it == letter.id }
        val steps = state.steps.toMutableMap()
        steps[reply.id] = fresh(reply)
        old[letter.id]?.let { steps[letter.id] = Step(draft = it.draft, compared = it.revealed) }
        return revised.copy(taskId = reply.id, steps = steps, summary = false,
            legacySteps = StepsConverter().encode(old))
    }

    private fun Session.visit(task: Exercise): Session {
        val supported = lesson.checkpoint && task.type == "listen" && tasks.any {
            it.type == "listen" && steps[it.id]?.hintUsed == true
        }
        val step = steps[task.id] ?: fresh(task).copy(hintUsed = supported, supported = supported)
        return copy(taskId = task.id, summary = false, steps = steps + (task.id to step))
    }

    private fun Session.advance(): Session {
        val next = tasks.drop(lesson.position(taskId) + 1).firstOrNull { steps[it.id]?.done != true }
        return if (next != null) visit(next) else copy(summary = true)
    }

    fun transition(state: Session, action: Action, now: Long): Session {
        if (state.missionId != lesson.mission.id || state.courseVersion != lesson.version) return state
        if (!state.inExercise) {
            if (action != Action.Open) return state
            if (state.started && state.completedAt == null) return state.copy(inExercise = true)
            return home().copy(runId = UUID.randomUUID().toString(), inExercise = true).visit(tasks.first())
        }
        if (action == Action.Back) return state.copy(inExercise = false)
        if (state.summary) {
            return if (action == Action.Finish && tasks.all { state.steps[it.id]?.done == true })
                state.copy(completedAt = now, inExercise = false) else state
        }
        val step = state.current
        val task = lesson.exercise(state.taskId)
        if (action is Action.Playback && lesson.checkpoint && task.type == "listen") {
            val plays = state.plays + if (action.refund) -1 else 1
            return if (!step.result && action.expected == state.plays && plays in 0..lesson.sceneLimit)
                state.copy(plays = plays) else state
        }
        if (action == Action.Next && step.done) return state.advance()
        if (step.done) return state
        val changed = change(task, step, action)
        val updated = if (task.type == "listen" && lesson.checkpoint && changed.result)
            changed.copy(heard = state.plays > 0) else changed
        val next = state.copy(steps = state.steps + (task.id to updated))
        return if (task.content is Writing && updated.done) next.advance() else next
    }

    private fun change(task: Exercise, step: Step, action: Action): Step = with(step) {
        if (wrong) {
            if (action != Action.Retry) return step
            return if (task.content is ReplyTiles || task.content is Correction) copy(attemptId = UUID.randomUUID().toString(), wrong = false)
                else fresh(task).copy(errors = errors, supported = supported, hintUsed = hintUsed)
        }
        when (val data = task.content) {
            is Question -> when {
                action == Action.Hint && data.dialogue.isNotEmpty() -> copy(hintUsed = true, supported = true)
                action is Action.Select && !action.right && action.originalIndex in order ->
                    copy(selected = action.originalIndex)
                action == Action.Submit && selected != null ->
                    if (data.grade(selected)) copy(done = true) else copy(wrong = true, errors = errors + 1)
                else -> step
            }
            is Correction -> when {
                action is Action.Locate && action.range in data.fragments ->
                    copy(fragment = action.range, selected = null)
                action == Action.Clear -> copy(fragment = null, selected = null)
                action is Action.Select && fragment != null && !action.right && action.originalIndex in order ->
                    copy(selected = action.originalIndex)
                action == Action.Submit && fragment != null && selected != null ->
                    if (data.grade(fragment, selected)) copy(done = true)
                    else copy(wrong = true, errors = errors + 1)
                else -> step
            }
            is Matching -> match(data, action)
            is Phonetics -> when {
                action == Action.Reveal && data.comparePairs -> copy(revealed = true)
                action is Action.Rate && data.comparePairs && !revealed -> step
                action is Action.Rate -> copy(ratings = listOf(action.success), done = true)
                action == Action.Hint -> copy(hintUsed = true, supported = true)
                else -> step
            }
            is Recall -> when {
                action == Action.Reveal -> copy(revealed = true)
                action is Action.Rate && revealed -> copy(ratings = ratings + action.success,
                    revealed = false, done = ratings.size + 1 == data.cards.size)
                else -> step
            }
            is ReplyTiles -> data.changeTiles(step, action)
            is Writing -> when {
                action == Action.Hint && !revealed && (data.dictation != null || data.scene != null) -> copy(hintUsed = true, supported = true)
                action is Action.Draft && data.form == null && !revealed && action.text != draft ->
                    copy(draft = action.text, checks = emptyMap())
                action is Action.Cursor && !revealed -> copy(focusedField = action.key,
                    cursorStart = action.start, cursorEnd = action.end)
                action is Action.Field && !revealed && data.form != null &&
                    data.form.fields.any { it.key == action.key } && action.text != values[action.key].orEmpty() -> {
                    val updated = values + (action.key to action.text)
                    copy(values = updated, draft = data.form.format(updated), checks = emptyMap())
                }
                action == Action.Reveal && !revealed && (data.form?.complete(values) ?: draft.isNotBlank()) ->
                    copy(revealed = true, compared = true, focusedField = null)
                action == Action.Edit && revealed -> copy(revealed = false, formVersion = formVersion + 1,
                    previousDraft = draft)
                action is Action.Assess && revealed && data.checks.any { it.key == action.key } ->
                    copy(checks = checks + (action.key to action.mark))
                action == Action.Submit && revealed && data.checks.all { it.key in checks } -> copy(done = true)
                else -> step
            }
        }
    }

    private fun Step.match(data: Matching, action: Action): Step {
        if (action == Action.Clear) return copy(selected = null, right = null)
        if (action !is Action.Select) return this
        val index = action.originalIndex
        val choice = when {
            action.right && index in rightOrder && solved.none { it.right == index } ->
                copy(right = index.takeUnless { it == right })
            !action.right && index in order && solved.none { it.left == index } ->
                copy(selected = index.takeUnless { it == selected })
            else -> return this
        }
        val left = choice.selected ?: return choice
        val translation = choice.right ?: return choice
        val correct = data.keys[left] == translation
        val mistakes = if (correct) errors else errors + 1
        return copy(selected = null, right = null, pairs = pairs + PairTry(left, translation, correct),
            errors = mistakes, done = correct && solved.size + 1 == data.left.size,
            supported = supported || mistakes >= 2, hintUsed = hintUsed || mistakes >= 2)
    }
}

internal fun ReplyTiles.changeTiles(step: Step, action: Action): Step = with(step) {
    when {
        action is Action.Select && !action.right && action.originalIndex in order &&
            action.originalIndex !in sequence && sequence.size < pick -> {
            val updated = sequence.toMutableList()
            updated.add(insertAt ?: sequence.size, action.originalIndex)
            copy(sequence = updated, insertAt = null)
        }
        action is Action.Remove && action.index in sequence ->
            copy(sequence = sequence - action.index, insertAt = sequence.indexOf(action.index))
        action == Action.Clear -> copy(sequence = emptyList(), insertAt = null)
        action == Action.Submit && sequence.size == pick ->
            if (grade(sequence)) copy(done = true) else copy(wrong = true, errors = errors + 1)
        else -> step
    }
}

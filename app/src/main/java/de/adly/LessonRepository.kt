package de.adly

import java.time.Clock
import kotlinx.serialization.json.Json
import kotlin.random.Random

class LessonRepository(
    val lesson: Lesson,
    private val dao: ProgressDao,
    private val clock: Clock = Clock.systemDefaultZone(),
    random: Random = Random.Default,
    private val practice: DailyRepository? = null,
) {
    private val flow = MissionFlow(lesson, random)

    fun resume(): Session {
        val stored = dao.current(lesson.mission.id, lesson.version) ?: return flow.home()
        if (stored.completedAt != null) return stored
        if (stored.variantId != lesson.variantId || stored.plays !in 0..lesson.sceneLimit)
            throw CourseError("${stored.missionId} · variantId/plays")
        val state = flow.upgrade(stored)
        lesson.exercise(state.taskId)
        check(state.taskId in state.steps)
        for ((id, step) in state.steps) {
            val data = lesson.exercise(id).content
            val valid = when (data) {
                is Question -> step.order.sorted() == data.choices.indices.toList() &&
                    (step.selected == null || step.selected in step.order) &&
                    (!step.result || step.selected?.let(data::grade) == step.done)
                is Correction -> step.order.sorted() == data.choices.indices.toList() &&
                    (step.fragment == null || step.fragment in data.fragments) &&
                    (step.selected == null || (step.fragment != null && step.selected in step.order)) &&
                    (!step.result || (step.fragment != null && step.selected != null &&
                        data.grade(step.fragment, step.selected) == step.done))
                is Matching -> step.order.sorted() == data.left.indices.toList() &&
                    step.rightOrder.sorted() == data.right.indices.toList() &&
                    step.pairs.all { it.left in step.order && it.right in step.rightOrder &&
                        (data.keys[it.left] == it.right) == it.correct }
                is Recall -> step.ratings.size in 0..data.cards.size && step.done == (step.ratings.size == data.cards.size)
                is Phonetics -> step.ratings.size == if (step.done) 1 else 0
                is ReplyTiles -> step.order.sorted() == data.tiles.indices.toList() &&
                    step.sequence.size <= data.pick && step.sequence.distinct() == step.sequence &&
                    step.sequence.all { it in step.order } &&
                    (step.insertAt == null || step.insertAt in 0..step.sequence.size) &&
                    (!step.result || (step.sequence.size == data.pick && data.grade(step.sequence) == step.done))
                is Writing -> step.checks.keys.all { key -> data.checks.any { it.key == key } } &&
                    (!step.revealed || (step.draft.isNotBlank() && step.compared)) &&
                    (!step.done || (step.revealed && data.checks.all { it.key in step.checks }))
            }
            if (!valid) throw CourseError("$id · progress")
        }
        if (state.summary && lesson.exercises.any { state.steps[it.id]?.done != true })
            throw CourseError("${state.taskId} · summary")
        return if (stored == state) state else dao.commit(stored, state, null)
    }

    fun apply(state: Session, action: Action): Session {
        val now = clock.instant()
        val next = flow.transition(state, action, now.toEpochMilli())
        if (state == next) return state
        val step = next.steps[state.taskId]
        val attempt = if (state.inExercise && !state.summary && !state.current.result && step?.result == true) {
            val task = lesson.exercise(state.taskId)
            val answer = when (val content = task.content) {
                is Question -> content.choices[checkNotNull(step.selected)]
                is Correction -> Json.encodeToString(checkNotNull(step.fragment))
                is ReplyTiles -> Json.encodeToString(step.sequence)
                is Writing -> step.draft
                else -> null
            }
            Attempt(step.attemptId, task.id, lesson.version, now.toEpochMilli(),
                now.atZone(clock.zone).toLocalDate().toString(), task.grading, step.selected, answer,
                step.done.takeIf { task.grading == "key" }, step.hintUsed, state.runId,
                state.current.errors > 0, state.revision,
                if (task.content is Writing) Json.encodeToString(step.checks) else null)
        } else null
        return dao.commit(state, next, attempt) {
            practice?.observe(lesson, state, next, now.atZone(clock.zone).toLocalDate().toEpochDay())
        }
    }
}

package de.adly

import java.time.Clock
import java.util.UUID
import kotlin.random.Random

sealed interface Action {
    data object Open : Action
    data object Back : Action
    data class Select(val originalIndex: Int) : Action
    data object Submit : Action
    data object Retry : Action
}

class LessonRepository(
    val lesson: Lesson,
    private val dao: ProgressDao,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val random: Random = Random.Default,
) {
    private val question = lesson.question

    private fun fresh(open: Boolean) = Session(
        question.id, lesson.version, UUID.randomUUID().toString(),
        question.choices.indices.shuffled(random), open
    )

    fun resume(): Session {
        val state = dao.current()
        if (state == null || state.taskId != question.id || state.courseVersion != lesson.version) {
            return dao.commit(state, fresh(false), null)
        }
        check(state.optionOrder.sorted() == question.choices.indices.toList())
        check(state.selectedIndex == null || state.selectedIndex in question.choices.indices)
        check(state.correct == null || state.selectedIndex != null)
        return state
    }

    fun apply(state: Session, action: Action): Session {
        if (!state.inExercise && action != Action.Open) return state
        val next = when (action) {
            Action.Open -> state.copy(inExercise = true)
            Action.Back -> state.copy(inExercise = false)
            Action.Retry -> if (state.correct != null) fresh(true) else return state
            is Action.Select -> {
                if (state.correct != null || action.originalIndex !in state.optionOrder) return state
                state.copy(selectedIndex = action.originalIndex)
            }
            Action.Submit -> {
                val index = state.selectedIndex ?: return state
                if (state.correct != null) return state
                val correct = question.grade(index)
                val now = clock.instant()
                val attempt = Attempt(
                    state.attemptId, question.id, lesson.version, now.toEpochMilli(),
                    now.atZone(clock.zone).toLocalDate().toString(), question.grading,
                    index, question.choices[index], correct, hintUsed = false
                )
                return dao.commit(state, state.copy(correct = correct), attempt)
            }
        }
        return dao.commit(state, next, null)
    }
}

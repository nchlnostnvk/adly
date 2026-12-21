package de.adly

import java.io.File
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class MissionFlowTest {
    private val lesson = readCourse(File("src/main/assets/$COURSE_ASSET").readText()).revised(revisionSource).firstMission()
    private val flow = MissionFlow(lesson, Random(42))
    private var state = flow.home()
    private val step get() = state.current
    private val task get() = lesson.exercise(state.taskId)

    private fun send(vararg actions: Action) {
        actions.forEach { action ->
            state = flow.transition(state, action, 1234)
            if (state.started) {
                val codec = StepsConverter()
                assertEquals(state.steps, codec.decode(codec.encode(state.steps)))
            }
        }
    }

    private fun unchanged(action: Action) {
        val before = state
        send(action)
        assertEquals(before, state)
    }

    private fun solveChoice() {
        val data = task.content as Question
        send(Action.Select(data.correctIndex), Action.Submit)
        assertTrue(step.done)
        unchanged(Action.Submit)
        send(Action.Next)
        unchanged(Action.Next)
    }

    private fun solvePairs() {
        val data = task.content as Matching
        send(Action.Select(0), Action.Clear)
        assertNull(step.selected)
        for (i in step.order) {
            send(Action.Select(data.keys[i], true), Action.Select(i))
            assertTrue(step.solved.any { it.left == i })
            unchanged(Action.Select(i))
        }
        assertTrue(step.done)
        send(Action.Next)
    }

    @Test fun shuffledKeysAndMatchingMistakes() {
        val orders = (0..20).map { seed ->
            val machine = MissionFlow(lesson, Random(seed))
            val opened = machine.transition(machine.home(), Action.Open, 0)
            val chosen = machine.transition(opened, Action.Select(
                (lesson.exercise(opened.taskId).content as Question).correctIndex), 0)
            val pairs = machine.transition(machine.transition(chosen, Action.Submit, 0), Action.Next, 0)
            Triple(opened.current.order, pairs.current.order, pairs.current.rightOrder)
        }
        assertTrue(orders.map { it.first }.distinct().size > 1)
        assertTrue(orders.map { it.second }.distinct().size > 1)
        assertTrue(orders.map { it.third }.distinct().size > 1)
        assertTrue(orders.any { it.second != it.third })
        send(Action.Open)
        solveChoice()
        val data = task.content as Matching
        val wrong = data.right.indices.first { it != data.keys.first() }
        repeat(2) { send(Action.Select(0), Action.Select(wrong, true)) }
        assertTrue(step.hintUsed)
        assertEquals(2, step.errors)
        assertTrue(step.solved.isEmpty())
        solvePairs()
        assertEquals(6, state.steps.getValue("A0.01.02").pairs.size)
        assertEquals(2, state.finishedCount)
    }

    @Test fun eightStepsReplyConfirmationAndReplay() {
        send(Action.Open)
        assertEquals("listen", task.type)
        unchanged(Action.Submit)
        unchanged(Action.Next)
        send(Action.Hint, Action.Back, Action.Open)
        assertTrue(step.hintUsed)
        solveChoice()
        solvePairs()
        assertEquals("phonetics", task.type)
        send(Action.Rate(false), Action.Back, Action.Open)
        assertTrue(step.needsPractice)
        send(Action.Next)
        assertEquals("cloze", task.type)
        val old = step.attemptId
        send(Action.Select((task.content as Question).choices.indexOf("bist")), Action.Submit)
        assertTrue(step.wrong)
        unchanged(Action.Next)
        send(Action.Retry)
        assertNotEquals(old, step.attemptId)
        solveChoice()
        assertEquals("chat", task.type)
        solveChoice()
        val recall = task.content as Recall
        assertEquals(listOf(1,0,2,3).map { lesson.mission.lexicon[it] }, recall.cards)
        recall.cards.indices.forEach {
            unchanged(Action.Rate(true))
            send(Action.Reveal, Action.Rate(it != 2))
            assertEquals(it + 1, step.ratings.size)
        }
        send(Action.Next)
        val reply = task.content as ReplyTiles
        val order = step.order
        val correct = reply.orders.first()
        val error = reply.tiles.indexOf("bist")
        send(Action.Select(correct[0]))
        unchanged(Action.Select(correct[0]))
        unchanged(Action.Submit)
        send(Action.Select(correct[1]), Action.Select(error), Action.Select(correct.last()), Action.Submit)
        assertTrue(step.wrong)
        val wrong = step
        unchanged(Action.Next)
        send(Action.Retry)
        assertNotEquals(wrong.attemptId, step.attemptId)
        assertEquals(order, step.order)
        assertEquals(wrong.sequence, step.sequence)
        send(Action.Remove(error), Action.Select(correct[2]), Action.Submit)
        assertEquals(correct, step.sequence)
        assertTrue(step.done)
        send(Action.Next)
        assertEquals("write", task.type)
        send(Action.Draft("   "))
        unchanged(Action.Reveal)
        send(Action.Draft("Hallo, Lina!"), Action.Back, Action.Open, Action.Reveal)
        assertTrue(step.checks.isEmpty())
        unchanged(Action.Assess("other", Mark.YES))
        send(Action.Assess("c1", Mark.NO))
        unchanged(Action.Submit)
        send(Action.Edit, Action.Reveal)
        assertEquals(Mark.NO, step.checks["c1"])
        send(Action.Edit, Action.Draft("Hi! Mein Name ist Lina."))
        assertTrue(step.checks.isEmpty())
        assertTrue(step.compared)
        assertFalse(step.hintUsed)
        send(Action.Reveal, Action.Assess("c1", Mark.YES), Action.Assess("c2", Mark.UNSURE), Action.Submit)
        assertTrue(step.needsPractice)
        unchanged(Action.Submit)
        unchanged(Action.Next)
        assertTrue(state.summary)
        assertNull(state.completedAt)
        send(Action.Finish)
        unchanged(Action.Finish)
        assertEquals(1234L, state.completedAt)
        assertEquals(8, state.finishedCount)
        val original = state.runId
        send(Action.Open)
        assertNotEquals(original, state.runId)
        assertEquals("listen", task.type)
        assertEquals(0, state.finishedCount)
        assertFalse(step.hintUsed)
    }
}

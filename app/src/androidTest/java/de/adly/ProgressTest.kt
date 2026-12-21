package de.adly

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class ProgressTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val lesson = testLesson(context)

    @Test fun reopenAfterSelectionAndSubmission() {
        val name = "test-${UUID.randomUUID()}.db"
        val clock = Clock.fixed(Instant.parse("2026-03-01T22:30:00Z"), ZoneId.of("Europe/Moscow"))
        fun <T> withDatabase(block: (ProgressDatabase) -> T): T {
            val db = Room.databaseBuilder(context, ProgressDatabase::class.java, name).build()
            return try {
                block(db)
            } finally {
                db.close()
            }
        }
        fun repository(db: ProgressDatabase) = LessonRepository(lesson, db.progress(), clock, Random(42))
        try {
            val selected = withDatabase { db ->
                val repo = repository(db)
                var question = repo.apply(repo.resume(), Action.Open)
                fun act(action: Action) { question = repo.apply(question, action) }
                act(Action.Hint)
                act(Action.Select((lesson.exercise(question.taskId).content as Question).correctIndex))
                act(Action.Submit)
                act(Action.Next)
                val match = lesson.exercise(question.taskId).content as Matching
                match.keys.forEachIndexed { index, key ->
                    act(Action.Select(index))
                    act(Action.Select(key, true))
                }
                act(Action.Next)
                act(Action.Rate(true))
                act(Action.Next)
                assertEquals(question, repo.apply(question, Action.Submit))
                val data = lesson.exercise(question.taskId).content as Question
                repo.apply(question, Action.Select(data.choices.indexOf("bist")))
            }
            val wrong = withDatabase { db ->
                val repo = repository(db)
                assertEquals(selected, repo.resume())
                val result = repo.apply(selected, Action.Submit)
                assertTrue(result.current.wrong)
                assertEquals(result, repo.apply(selected, Action.Submit))
                assertEquals(result, repo.apply(result, Action.Submit))
                result
            }
            val correct = withDatabase { db ->
                val repo = repository(db)
                assertEquals(wrong, repo.resume())
                val again = repo.apply(wrong, Action.Retry)
                assertNotEquals(wrong.current.attemptId, again.current.attemptId)
                assertNull(again.current.selected)
                assertFalse(again.current.result)
                assertEquals(again, repo.apply(selected, Action.Submit))
                val data = lesson.exercise(again.taskId).content as Question
                val chosen = repo.apply(again, Action.Select(data.choices.indexOf("bin")))
                repo.apply(chosen, Action.Submit)
            }
            withDatabase { db ->
                assertEquals(correct, repository(db).resume())
                assertTrue(correct.current.done)
                val data = lesson.exercise(correct.taskId).content as Question
                db.openHelper.readableDatabase.query(
                    "SELECT COUNT(*),SUM(hintUsed),COUNT(correct) FROM attempts"
                ).use {
                    it.moveToFirst()
                    assertEquals(5, it.getInt(0))
                    assertEquals(1, it.getInt(1))
                    assertEquals(4, it.getInt(2))
                }
                db.openHelper.readableDatabase.query(
                    "SELECT id,taskId,courseVersion,timestampMillis,localDate,grading,answer,correct,hintUsed,retry " +
                        "FROM attempts WHERE taskId='A0.01.04' ORDER BY rowid"
                ).use { rows ->
                    assertEquals(2, rows.count)
                    for (state in listOf(wrong, correct)) {
                        assertTrue(rows.moveToNext())
                        assertEquals(state.current.attemptId, rows.getString(0))
                        assertEquals("A0.01.04", rows.getString(1))
                        assertEquals(lesson.version, rows.getString(2))
                        assertEquals(clock.millis(), rows.getLong(3))
                        assertEquals("2026-03-02", rows.getString(4))
                        assertEquals("key", rows.getString(5))
                        assertEquals(data.choices[state.current.selected!!], rows.getString(6))
                        assertEquals(state.current.done, rows.getInt(7) == 1)
                        assertEquals(0, rows.getInt(8))
                        assertEquals(state == correct, rows.getInt(9) == 1)
                    }
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test fun revisionSeparatesAttemptsAndOnlyCommitsMarksOnce() {
        val db = Room.inMemoryDatabaseBuilder(context, ProgressDatabase::class.java).build()
        try {
            val reply = lesson.exercise("A0.01.07")
            val writing = lesson.exercise("A0.01.08")
            val repo = LessonRepository(lesson.copy(exercises = listOf(reply, writing)), db.progress())
            var state = repo.apply(repo.resume(), Action.Open)
            fun act(action: Action) {
                val previous = state
                state = repo.apply(state, action)
                assertEquals(state, repo.resume())
                assertEquals(state, repo.apply(previous, action))
            }
            val tiles = reply.content as ReplyTiles
            val order = state.current.order
            val solution = tiles.orders.first()
            val wrong = solution.dropLast(1) + tiles.tiles.indexOf("Mira.")
            wrong.forEach { act(Action.Select(it)) }
            act(Action.Submit)
            act(Action.Retry)
            assertEquals(order, state.current.order)
            act(Action.Remove(wrong.last()))
            act(Action.Select(solution.last()))
            act(Action.Submit)
            act(Action.Next)
            act(Action.Draft("Hallo, Lina!"))
            act(Action.Reveal)
            act(Action.Assess("c1", Mark.NO))
            act(Action.Edit)
            act(Action.Draft("Hi! Mein Name ist Lina."))
            assertTrue(state.current.compared)
            assertTrue(state.current.checks.isEmpty())
            act(Action.Reveal)
            act(Action.Assess("c1", Mark.NO))
            act(Action.Assess("c1", Mark.YES))
            act(Action.Assess("c2", Mark.UNSURE))
            db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM attempts").use {
                it.moveToFirst()
                assertEquals(2, it.getInt(0))
            }
            act(Action.Submit)
            assertTrue(state.summary)
            act(Action.Finish)
            assertEquals(1, db.progress().history().size)
            db.openHelper.readableDatabase.query(
                "SELECT revision,correct,hintUsed,retry,checks,answer FROM attempts ORDER BY rowid"
            ).use { rows ->
                assertEquals(3, rows.count)
                for ((i, answer) in listOf(wrong, solution).withIndex()) {
                    assertTrue(rows.moveToNext())
                    assertEquals(lesson.revision, rows.getString(0))
                    assertEquals(i, rows.getInt(1))
                    assertEquals(i, rows.getInt(3))
                    assertEquals(answer, kotlinx.serialization.json.Json.decodeFromString<List<Int>>(rows.getString(5)))
                }
                assertTrue(rows.moveToNext())
                assertEquals(lesson.revision, rows.getString(0))
                assertTrue(rows.isNull(1))
                assertEquals(0, rows.getInt(2))
                assertEquals(0, rows.getInt(3))
                assertEquals(mapOf("c1" to Mark.YES, "c2" to Mark.UNSURE),
                    kotlinx.serialization.json.Json.decodeFromString<Map<String, Mark>>(rows.getString(4)))
            }
        } finally {
            db.close()
        }
    }
}

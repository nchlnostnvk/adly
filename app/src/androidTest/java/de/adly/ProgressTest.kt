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
    private val lesson = readCourse(context.assets.open(COURSE_ASSET).bufferedReader().use {
        it.readText()
    }).preview()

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
                val question = repo.apply(repo.resume(), Action.Open)
                assertEquals(question, repo.apply(question, Action.Submit))
                repo.apply(question, Action.Select(lesson.question.choices.indexOf("bist")))
            }
            val wrong = withDatabase { db ->
                val repo = repository(db)
                assertEquals(selected, repo.resume())
                val result = repo.apply(selected, Action.Submit)
                assertEquals(false, result.correct)
                assertEquals(result, repo.apply(selected, Action.Submit))
                assertEquals(result, repo.apply(result, Action.Submit))
                result
            }
            val correct = withDatabase { db ->
                val repo = repository(db)
                assertEquals(wrong, repo.resume())
                val again = repo.apply(wrong, Action.Retry)
                assertNotEquals(wrong.attemptId, again.attemptId)
                assertNull(again.selectedIndex)
                assertNull(again.correct)
                assertEquals(again, repo.apply(selected, Action.Submit))
                val chosen = repo.apply(again, Action.Select(lesson.question.choices.indexOf("bin")))
                repo.apply(chosen, Action.Submit)
            }
            withDatabase { db ->
                assertEquals(correct, repository(db).resume())
                assertEquals(true, correct.correct)
                db.openHelper.readableDatabase.query(
                    "SELECT id,taskId,courseVersion,timestampMillis,localDate,grading,answer,correct,hintUsed " +
                        "FROM attempts ORDER BY rowid"
                ).use { rows ->
                    assertEquals(2, rows.count)
                    for (state in listOf(wrong, correct)) {
                        assertTrue(rows.moveToNext())
                        assertEquals(state.attemptId, rows.getString(0))
                        assertEquals(PREVIEW_TASK, rows.getString(1))
                        assertEquals(lesson.version, rows.getString(2))
                        assertEquals(clock.millis(), rows.getLong(3))
                        assertEquals("2026-03-02", rows.getString(4))
                        assertEquals("key", rows.getString(5))
                        assertEquals(lesson.question.choices[state.selectedIndex!!], rows.getString(6))
                        assertEquals(state.correct, rows.getInt(7) == 1)
                        assertEquals(0, rows.getInt(8))
                    }
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}

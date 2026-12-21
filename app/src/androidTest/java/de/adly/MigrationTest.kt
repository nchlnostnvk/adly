package de.adly

import android.content.Context
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class MigrationTest {
    @Test fun upgradePreservesStandaloneAnswersAndStartsAtDialogue() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val name = "upgrade-${UUID.randomUUID()}.db"
        val schema = instrumentation.context.assets.open("de.adly.ProgressDatabase/1.json")
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
        try {
            context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
                val tables = schema.getJSONArray("entities")
                for (i in 0 until tables.length()) {
                    val table = tables.getJSONObject(i)
                    db.execSQL(table.getString("createSql").replace("\${TABLE_NAME}", table.getString("tableName")))
                }
                db.execSQL("INSERT INTO attempts VALUES ('a','A0.01.04','0.1.0',1,'2026-01-01','key',0,'bist',0,0)")
                db.execSQL("INSERT INTO attempts VALUES ('b','A0.01.04','0.1.0',2,'2026-01-01','key',1,'bin',1,0)")
                db.execSQL("INSERT INTO session VALUES ('A0.01.04','0.1.0','b','2,0,1',1,1,1,1)")
                db.version = 1
            }
            val db = Room.databaseBuilder(context, ProgressDatabase::class.java, name)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6).build()
            try {
                val lesson = testLesson(context)
                val repo = LessonRepository(lesson, db.progress())
                val home = repo.resume()
                assertFalse(home.started)
                val upgraded = db.openHelper.readableDatabase
                assertEquals(6, upgraded.version)
                upgraded.query("SELECT attemptId,optionOrder,selectedIndex,correct FROM session").use {
                    assertEquals(1, it.count)
                    assertTrue(it.moveToFirst())
                    assertEquals(listOf("b", "2,0,1", "1", "1"), (0..3).map(it::getString))
                }
                assertEquals("A0.01.01", repo.apply(home, Action.Open).taskId)
                db.openHelper.readableDatabase.query(
                    "SELECT id,answer,correct FROM attempts WHERE runId IS NULL AND courseVersion='0.1.0' ORDER BY id"
                ).use {
                    assertEquals(2, it.count)
                    assertTrue(it.moveToNext())
                    assertEquals("a", it.getString(0))
                    assertEquals("bist", it.getString(1))
                    assertEquals(0, it.getInt(2))
                    assertTrue(it.moveToNext())
                    assertEquals("b", it.getString(0))
                    assertEquals("bin", it.getString(1))
                    assertEquals(1, it.getInt(2))
                }
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test fun v2PreservesAttemptsAndDraftAndOnlyReplacesUnfinishedAssessments() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val lesson = testLesson(context)
        val schema = instrumentation.context.assets.open("de.adly.ProgressDatabase/2.json")
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
        val recall = "A0.01.06"
        val speech = "A0.01.07"
        val letter = "A0.01.08"
        for (phase in listOf("recall", "started", "deferred", "summary", "completed")) {
            val name = "upgrade-${UUID.randomUUID()}.db"
            val old = mutableMapOf(recall to Step(ratings = listOf(true, false)))
            val graded = phase == "summary" || phase == "completed"
            if (phase != "recall") {
                old[recall] = Step(ratings = listOf(true, false, true, true), done = true)
                old[speech] = Step(legacyDeferred = phase == "deferred", done = graded,
                    legacyScores = if (graded) mapOf(0 to 1, 1 to 2, 2 to 0) else emptyMap())
                if (phase != "started") old[letter] = Step(draft = "Hallo, Lina!", revealed = graded,
                    done = graded, legacyScores = if (graded) mapOf(0 to 2, 1 to 2, 2 to 2) else emptyMap())
            }
            try {
                context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
                    val tables = schema.getJSONArray("entities")
                    for (i in 0 until tables.length()) {
                        val table = tables.getJSONObject(i)
                        db.execSQL(table.getString("createSql").replace("\${TABLE_NAME}", table.getString("tableName")))
                    }
                    db.execSQL("INSERT INTO attempts VALUES ('a','A0.01.04','0.1.0',1,'2026-01-01','key',0,'bist',0,0,'r',0)")
                    db.execSQL("INSERT INTO mission_runs VALUES ('r','0.1.0','A0.01',?,?,?,?,?)",
                        arrayOf<Any?>(old.keys.last(), StepsConverter().encode(old), if (phase == "completed") 0 else 1,
                            if (graded) 1 else 0, if (phase == "completed") 17L else null))
                    db.version = 2
                }
                val db = Room.databaseBuilder(context, ProgressDatabase::class.java, name)
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6).build()
                try {
                    val repo = LessonRepository(lesson, db.progress())
                    val resumed = repo.resume()
                    assertEquals(old[recall], resumed.steps[recall])
                    assertEquals(resumed, repo.resume())
                    if (phase == "completed") {
                        assertNull(resumed.revision)
                        assertEquals(old, resumed.steps)
                        assertEquals(17L, db.progress().history().single().completedAt)
                        assertNotEquals("r", repo.apply(resumed, Action.Open).runId)
                    } else if (phase == "recall") {
                        assertEquals(recall, resumed.taskId)
                    } else {
                        assertEquals(speech, resumed.taskId)
                        assertEquals(lesson.revision, resumed.revision)
                        assertFalse(resumed.current.done)
                        assertFalse(resumed.summary)
                        assertEquals(old - recall, StepsConverter().decode(checkNotNull(resumed.legacySteps)))
                        if (letter in old) {
                            assertEquals(old[letter]?.draft, resumed.steps[letter]?.draft)
                            assertTrue(resumed.steps.getValue(letter).checks.isEmpty())
                        }
                        val partial = repo.apply(resumed, Action.Select(0))
                        assertEquals(partial, repo.resume())
                    }
                    db.openHelper.readableDatabase.query("SELECT id, revision FROM attempts").use {
                        assertEquals(1, it.count)
                        assertTrue(it.moveToFirst())
                        assertEquals("a", it.getString(0))
                        assertTrue(it.isNull(1))
                    }
                } finally {
                    db.close()
                }
            } finally {
                context.deleteDatabase(name)
            }
        }
    }
}

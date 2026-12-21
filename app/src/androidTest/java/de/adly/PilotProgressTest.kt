package de.adly

import android.content.Context
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class PilotProgressTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val sections = testCourse(context).pilot(context.assets.open(PILOT_ASSET)
        .bufferedReader().use { it.readText() })

    @Test fun allStepsIndependentReplayAndVariants() {
        val db = Room.inMemoryDatabaseBuilder(context, ProgressDatabase::class.java).build()
        try {
            val repo = PilotRepository(sections, db.progress())
            var state = repo.resume()
            fun act(action: Action) {
                val previous = state
                state = repo.apply(previous, action)
                if (action == Action.Submit || action == Action.Next || action == Action.Finish || action is Action.Enter)
                    assertEquals(state, repo.apply(previous, action))
            }
            fun restore() = assertEquals(state, repo.resume())
            fun active() = checkNotNull(state.active)
            fun runSection(section: Section, variant: String? = null) {
                act(Action.Enter(section.id))
                assertEquals(variant, active().run.variantId)
                assertEquals(0, active().run.finishedCount)
                val runId = active().run.runId
                for (task in active().lesson.exercises) {
                    assertEquals(task.id, active().run.taskId)
                    assertEquals(runId, active().run.runId)
                    when (val data = task.content) {
                        is Question -> {
                            if (task.id == "A0.check.1") {
                                act(Action.Playback(0))
                                if (variant == "tom") act(Action.Hint)
                            }
                            if (task.id == "A0.check.2") {
                                assertEquals(1, active().run.plays)
                                act(Action.Back)
                                restore()
                                act(Action.Enter(section.id))
                                if (variant == "nora") act(Action.Hint)
                                act(Action.Playback(1))
                                act(Action.Playback(2))
                                act(Action.Playback(3))
                                assertEquals(3, active().run.plays)
                                assertEquals(variant != "paul", active().run.current.hintUsed)
                                restore()
                            }
                            act(Action.Select(data.correctIndex))
                            act(Action.Submit)
                        }
                        is Matching -> data.keys.forEachIndexed { index, key ->
                            act(Action.Select(index))
                            act(Action.Select(key, true))
                        }
                        is Phonetics -> {
                            if (data.comparePairs) act(Action.Reveal)
                            act(Action.Rate(true))
                        }
                        is Recall -> data.cards.forEach { act(Action.Reveal); act(Action.Rate(true)) }
                        is Correction -> {
                            act(Action.Locate(data.fragments.first { it != data.error }))
                            act(Action.Select(data.correctIndex))
                            restore()
                            act(Action.Submit)
                            assertTrue(active().run.current.wrong)
                            act(Action.Retry)
                            act(Action.Clear)
                            act(Action.Locate(data.error))
                            act(Action.Select(data.correctIndex))
                            act(Action.Submit)
                        }
                        is ReplyTiles -> {
                            data.orders.last().forEach { act(Action.Select(it)); restore() }
                            act(Action.Submit)
                        }
                        is Writing -> {
                            if (data.dictation != null) act(Action.Hint)
                            if (data.form == null) act(Action.Draft("Test"))
                            else for (field in data.form.fields) {
                                assertNull(active().run.current.values[field.key])
                                act(Action.Field(field.key, "Test"))
                                restore()
                                act(Action.Back)
                                restore()
                                act(Action.Enter(section.id))
                                assertEquals("Test", active().run.current.values[field.key])
                                assertEquals(variant, active().run.variantId)
                            }
                            act(Action.Reveal)
                            data.checks.forEach { act(Action.Assess(it.key, Mark.UNSURE)); restore() }
                            act(Action.Submit)
                        }
                    }
                    if (task.content !is Writing) {
                        assertTrue(active().run.current.done)
                        act(Action.Next)
                    }
                }
                assertTrue(active().run.summary)
                assertNull(active().run.completedAt)
                restore()
                val count = state.uniqueCount
                act(Action.Finish)
                assertEquals(count, state.uniqueCount)
                assertNull(state.active)
                restore()
            }
            act(Action.Enter("A1.01"))
            assertNull(state.active)
            runSection(sections.first())
            act(Action.Enter("A0.02"))
            act(Action.Select(1))
            val main = active().run
            act(Action.Back)
            act(Action.Enter("A0.01"))
            act(Action.Select(0))
            val replay = active().run
            assertNotEquals(main.runId, replay.runId)
            assertNotEquals(main.commandKey, replay.commandKey)
            act(Action.Back)
            restore()
            act(Action.Enter("A0.01"))
            assertEquals(replay, active().run)
            act(Action.Back)
            act(Action.Enter("A0.02"))
            assertEquals(main, active().run)
            act(Action.Back)
            sections.drop(1).forEach { runSection(it, it.first.variantId) }
            val checkpoint = sections.single { it.id == "A0.check" }
            runSection(checkpoint, "nora")
            runSection(checkpoint, "paul")
            assertEquals(46, state.uniqueCount)
            db.openHelper.readableDatabase.query(
                "SELECT runId, answer FROM attempts WHERE taskId='A0.check.6'"
            ).use {
                val runs = mutableSetOf<String>()
                assertEquals(3, it.count)
                while (it.moveToNext()) {
                    assertTrue(runs.add(it.getString(0)))
                    assertEquals("Name: Test\nTisch: Test\nTest", it.getString(1))
                }
            }
            assertNull(state.primary)
            act(Action.Enter(checkpoint.id))
            assertEquals("tom", active().run.variantId)
            assertEquals(0, active().run.plays)
            db.openHelper.readableDatabase.query("""
                SELECT count(*), count(DISTINCT taskId), count(DISTINCT id), sum(retry),
                    sum(CASE WHEN taskId LIKE 'A0.check.%' THEN hintUsed ELSE 0 END) FROM attempts
            """).use {
                assertTrue(it.moveToFirst())
                assertEquals(listOf(60, 46, 60, 2, 3), (0..4).map(it::getInt))
            }
        } finally {
            db.close()
        }
    }

    @Test fun directV3UpdateNeverReplacesReplyOrMarksOrLegacyArchive() {
        val schema = instrumentation.context.assets.open("de.adly.ProgressDatabase/3.json")
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
        val lesson = testLesson(context)
        val flow = MissionFlow(lesson)
        var run = flow.transition(flow.home(), Action.Open, 0)
        fun send(action: Action) { run = flow.transition(run, action, 123) }
        val phases = mutableListOf<List<Session>>()
        for (task in lesson.exercises) {
            when (val data = task.content) {
                is Question -> { send(Action.Select(data.correctIndex)); send(Action.Submit) }
                is Matching -> data.keys.forEachIndexed { i, k -> send(Action.Select(i)); send(Action.Select(k, true)) }
                is Phonetics -> send(Action.Rate(true))
                is Recall -> data.cards.forEach { send(Action.Reveal); send(Action.Rate(true)) }
                is ReplyTiles -> {
                    data.orders.first().forEachIndexed { i, k ->
                        send(Action.Select(k))
                        if (i == 1) phases.add(listOf(run))
                    }
                    send(Action.Submit)
                }
                is Writing -> {
                    send(Action.Draft("Hallo, Lina!"))
                    send(Action.Reveal)
                    send(Action.Assess("c1", Mark.NO))
                    phases.add(listOf(run))
                    send(Action.Assess("c2", Mark.UNSURE))
                    send(Action.Submit)
                }
                else -> fail(task.id)
            }
            if (!run.summary) send(Action.Next)
        }
        phases.add(listOf(run))
        send(Action.Finish)
        val complete = run
        phases.add(listOf(complete))
        send(Action.Open)
        phases.add(listOf(complete, run))
        for (phase in phases) {
            val name = "v3-${UUID.randomUUID()}.db"
            val old = phase.map { it.copy(legacySteps = "{}") }
            try {
                context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sql ->
                    val tables = schema.getJSONArray("entities")
                    for (i in 0 until tables.length()) {
                        val table = tables.getJSONObject(i)
                        sql.execSQL(table.getString("createSql").replace("\${TABLE_NAME}", table.getString("tableName")))
                    }
                    old.forEach { r ->
                        sql.execSQL("INSERT INTO mission_runs VALUES (?,?,?,?,?,?,?,?,?,?)",
                            arrayOf<Any?>(r.runId, r.courseVersion, r.missionId, r.taskId, StepsConverter().encode(r.steps),
                                if (r.inExercise) 1 else 0, if (r.summary) 1 else 0, r.completedAt, r.revision, r.legacySteps))
                    }
                    sql.execSQL("INSERT INTO attempts VALUES ('a','A0.01.01','0.1.0',1,'2026-01-01','key',0,'Mira',1,0,?,0,'02R.1',NULL)",
                        arrayOf(old.first().runId))
                    sql.version = 3
                }
                val db = Room.databaseBuilder(context, ProgressDatabase::class.java, name)
                    .addMigrations(MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6).build()
                try {
                    val repo = PilotRepository(sections, db.progress())
                    val resumed = repo.resume()
                    assertEquals(old.last(), resumed.items.first().run)
                    assertEquals(old.first().completedAt != null, resumed.items[1].unlocked)
                    assertEquals(resumed, repo.resume())
                    db.openHelper.readableDatabase.query(
                        "SELECT id,runId,answer,revision,(SELECT count(*) FROM mission_runs) FROM attempts"
                    ).use {
                        assertEquals(1, it.count)
                        assertTrue(it.moveToFirst())
                        assertEquals(listOf("a", old.first().runId, "Mira", "02R.1"), (0..3).map(it::getString))
                        assertEquals(old.size, it.getInt(4))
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

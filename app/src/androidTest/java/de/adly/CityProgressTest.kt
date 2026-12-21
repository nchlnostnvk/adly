package de.adly

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test

class CityProgressTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val catalog = testCourse(context).catalog { context.assets.open(it).bufferedReader().use { r -> r.readText() } }

    @Test fun wholeRouteWithReplaysAndIndependentGame() {
        val db = Room.inMemoryDatabaseBuilder(context, ProgressDatabase::class.java).build()
        try {
            val dao = db.progress()
            var clock = Clock.fixed(Instant.parse("2026-12-20T23:59:00Z"), ZoneOffset.UTC)
            val repo = PilotRepository(catalog.sections, dao, catalog.practice, game = catalog.game) { clock }
            var state = repo.resume()
            fun act(vararg actions: Action) {
                actions.forEach { action -> state = repo.apply(state, action) }
            }
            fun restore() {
                val restored = repo.resume()
                assertEquals(state.items, restored.items)
                assertEquals(state.bonus, restored.bonus)
                assertEquals(state.daily!!.schedule, restored.daily!!.schedule)
                state = restored
            }
            fun run() = state.active!!.run
            fun complete(id: String) {
                act(Action.Enter(id))
                assertEquals(id, run().missionId)
                for (task in state.active!!.lesson.exercises) {
                    assertEquals(task.id, run().taskId)
                    when (val data = task.content) {
                        is Question -> {
                            if (task.id.endsWith("check.1") && id != "A0.check") {
                                act(Action.Playback(0), Action.Playback(0))
                                assertEquals(1, run().plays)
                            }
                            if (task.id.endsWith("check.2") && id != "A0.check") {
                                act(Action.Back, Action.Enter(id), Action.Playback(1), Action.Playback(2), Action.Hint)
                                restore()
                                assertEquals(2, run().plays)
                                assertFalse(run().steps.getValue("$id.1").supported)
                                assertTrue(run().current.supported)
                            }
                            if (task.id == "A2.check.1" && run().variantId == "base") {
                                act(Action.Select(2), Action.Submit, Action.Retry)
                            }
                            if (task.type == "decide") {
                                act(Action.Select((data.correctIndex + 1) % data.choices.size), Action.Submit)
                                val wrong = run()
                                val topic = state.daily!!.content.links.getValue(task.id).topics.first()
                                act(DailyAction.Rule(topic), DailyAction.Practice, Action.Back, Action.Back)
                                assertEquals(wrong, run())
                                act(Action.Retry)
                            }
                            act(Action.Select(data.correctIndex))
                            val before = state
                            act(Action.Submit)
                            assertEquals(run(), repo.apply(before, Action.Submit).active!!.run)
                        }
                        is Matching -> data.keys.forEachIndexed { i, key ->
                            act(Action.Select(i), Action.Select(key, true))
                        }
                        is Correction -> act(Action.Locate(data.error), Action.Select(data.correctIndex), Action.Submit)
                        is ReplyTiles -> {
                            data.orders.first().forEach {
                                act(Action.Select(it))
                                if (task.type == "order") restore()
                            }
                            act(Action.Submit)
                        }
                        is Phonetics -> {
                            if (data.comparePairs) act(Action.Reveal)
                            act(Action.Rate(true))
                        }
                        is Recall -> data.cards.forEach { act(Action.Reveal, Action.Rate(true)) }
                        is Writing -> {
                            if (data.form == null) act(Action.Draft("Test"))
                            else data.form!!.fields.forEach { act(Action.Field(it.key, "Test")) }
                            act(Action.Reveal)
                            data.checks.forEach { act(Action.Assess(it.key, Mark.YES)) }
                            act(Action.Submit)
                        }
                    }
                    if (task.content !is Writing) act(Action.Next)
                }
                assertTrue(run().summary)
                if (id == "A1.08") assertNull(state.bonus)
                act(Action.Finish)
                restore()
            }
            act(Action.Enter("A2.01"), Action.Enter("A1.check"), GameAction.Enter)
            assertNull(state.active)
            assertNull(state.bonus)
            for (section in catalog.sections) {
                if (section.id == "A1.02") {
                    assertEquals(46, state.uniqueCount)
                    assertEquals(40, state.daily!!.schedule.cards.size)
                }
                if (section.id == "A1.09") {
                    assertEquals(102, state.uniqueCount)
                    act(Action.Enter(section.id), Action.Select(1), Action.Back)
                    val saved = state.items
                    val schedule = dao.record()
                    val attempts = dao.attempts(section.first.version)
                    act(GameAction.Enter, GameAction.Choose(1), GameAction.Choose(0), GameAction.Choose(1))
                    restore()
                    assertEquals("cafe_hint", state.bonus!!.progress.node)
                    act(GameAction.Return, GameAction.Choose(2), GameAction.Choose(1), GameAction.Choose(2))
                    catalog.game!!.puzzle.orders.first().forEach { act(Action.Select(it)) }
                    val before = state
                    act(Action.Submit)
                    assertEquals(state.bonus, repo.apply(before, Action.Submit).bonus)
                    act(Action.Back)
                    assertEquals(saved, state.items)
                    assertEquals(schedule, dao.record())
                    assertEquals(attempts, dao.attempts(section.first.version))
                    complete("A0.01")
                    complete("A0.check")
                    assertEquals(102, state.uniqueCount)
                    assertEquals(saved.single { it.id == section.id }, state.primary)
                }
                if (section.id == "A1.check") assertEquals(134, state.uniqueCount)
                if (section.id == "A2.01") {
                    assertEquals(140, state.uniqueCount)
                    assertEquals(128, state.daily!!.schedule.cards.size)
                    assertEquals(90, state.daily!!.stats.first.size)
                }
                if (section.id == "A2.check") assertEquals(252, state.uniqueCount)
                if (section.id == "B1.01") {
                    assertEquals(258, state.uniqueCount)
                    act(Action.Enter(section.id), Action.Select(1), Action.Back)
                    val before = state.primary
                    complete("A2.check")
                    assertEquals("base", state.items.single { it.id == "A2.check" }.lesson.variantId)
                    assertEquals(before, state.primary)
                    act(DailyAction.Start(listOf("A2.check.1/base")))
                    restore()
                    assertEquals("base", state.daily!!.lesson!!.variantId)
                    assertEquals(0, (state.daily!!.lesson!!.exercises.single().content as Question).correctIndex)
                    act(Action.Select(0), Action.Submit, Action.Next)
                    assertEquals(before, state.primary)
                    assertNull(state.daily!!.training)
                    assertTrue("A2.check.1/base" in state.daily!!.schedule.debts)
                }
                if (section.id == "B1.check") assertEquals(386, state.uniqueCount)
                complete(section.id)
            }
            complete("A1.check")
            complete("B1.check")
            assertEquals("base", state.items.last().lesson.variantId)
            assertEquals(392, state.uniqueCount)
            assertEquals(50, state.daily!!.stats.written)
            assertEquals(92, state.daily!!.stats.self)
            val runs = dao.runs("0.1.0")
            for ((id, alt) in mapOf("A2.check" to "garten", "B1.check" to "werkstatt")) {
                val checks = runs.filter { it.missionId == id }
                assertEquals(listOf("base", alt), checks.map { it.variantId })
                assertTrue(checks.all { it.plays == 2 && it.revision == "06.1" })
                for (run in checks) {
                    val letter = dao.attempts("0.1.0").single { it.runId == run.runId && it.taskId == "$id.6" }
                    assertNull(letter.correct)
                    assertEquals(4, run.current.checks.size)
                }
            }
            assertNull(state.primary)
            assertEquals(368, state.daily!!.schedule.cards.size)
            assertEquals(1, state.daily!!.schedule.days.size)
            assertEquals(250, state.daily!!.stats.first.size)
            clock = Clock.offset(clock, Duration.ofMinutes(2))
            act(DailyAction.Refresh)
            assertEquals(368, state.daily!!.due.count { it.card != null })
            val cards = state.daily!!.schedule.cards
            val key = "a2_02_w0/DE_RU"
            act(DailyAction.Start(listOf(key)), Action.Reveal, DailyAction.Rate(Grade.GOOD))
            val changed = state.daily!!.schedule.cards
            assertEquals(cards - key, changed - key)
            assertNotEquals(changed[key], changed["b1_03_w2/DE_RU"])
            assertEquals(1, changed.getValue(key).level)
            assertEquals(0, changed.getValue("b1_03_w2/DE_RU").level)
            assertTrue(state.daily!!.due.any { it.debt?.task == "A1.04.05" })
            assertTrue(state.daily!!.due.any { it.debt?.task == "A1.check.2" })
        } finally { db.close() }
    }
}

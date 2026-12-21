package de.adly

import java.io.File
import kotlin.random.Random
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class FullCourseTest {
    private fun asset(path: String) = File("src/main/assets/$path").readText()
    private val course = readCourse(asset(COURSE_ASSET)).revised(asset(REVISION_ASSET))
    private val catalog = course.catalog(::asset)
    private fun section(id: String) = catalog.sections.single { it.id == id }

    @Test fun coverageAndKeyIntegrity() {
        assertEquals(File("../docs/qa/ADLY_06_CONTENT.json").readText(), asset(FULL_ASSET))
        assertNull(catalog.issue)
        assertNull(catalog.practiceIssue)
        assertEquals(course.cityCatalog(::asset).sections, catalog.sections.take(18))
        assertEquals(50, catalog.sections.size)
        val tasks = catalog.sections.flatMap { it.first.exercises }
        assertEquals(course.tasks.map { it.id }.toSet(), tasks.map { it.id }.toSet())
        assertEquals(392, tasks.size)
        assertEquals(13, tasks.map { it.type }.distinct().size)
        assertEquals(mapOf("key" to 250, "writing" to 50, "self" to 92), tasks.groupingBy { it.grading }.eachCount())
        assertEquals(135, tasks.sumOf { (it.content as? Writing)?.checks?.size ?: 0 })
        val daily = catalog.practice!!
        assertEquals(392, daily.links.size)
        assertEquals(99, daily.topics.size)
        assertEquals(184, daily.words.size)
        val articles = daily.topics.values.mapNotNull { it.pronunciation }
        assertEquals(46, articles.size)
        val buttons = articles.flatMap { assertNull(it.issue); it.words + it.examples.values }
        assertEquals(204, buttons.size)
        assertEquals(204, buttons.distinctBy { it.controlId }.size)
        for (i in buttons) assertTrue(i.path, File("src/main/assets/${i.path}").isFile)
        for (lesson in catalog.sections.flatMap { it.variants }) for (task in lesson.exercises) {
            val flow = MissionFlow(lesson.copy(exercises = listOf(task)), Random(6))
            var state = flow.transition(flow.home(), Action.Open, 0)
            fun act(action: Action) { state = flow.transition(state, action, 1) }
            when (val data = task.content) {
                is Question -> {
                    assertEquals(data.choices.indices.toList(), state.current.order.sorted())
                    for (i in state.current.order) {
                        act(Action.Select(i))
                        val submitted = flow.transition(state, Action.Submit, 1)
                        assertEquals(i == data.correctIndex, submitted.current.done)
                        assertEquals(i != data.correctIndex, submitted.current.wrong)
                    }
                }
                is Matching -> data.keys.forEachIndexed { i, k ->
                    assertEquals(Expression(data.left[i], data.right[k]), daily.word(lesson, task, i)!!.text)
                    act(Action.Select(i)); act(Action.Select(k, true))
                }
                is Correction -> {
                    assertTrue(data.error in data.fragments)
                    for (f in data.fragments) for (i in data.choices.indices)
                        assertEquals(f == data.error && i == data.correctIndex, data.grade(f, i))
                }
                is ReplyTiles -> {
                    assertFalse(data.grade(emptyList()))
                    data.orders.forEach { assertTrue(data.grade(it)) }
                    assertFalse(data.prefix in data.tiles)
                }
                is Phonetics -> assertTrue(data.question != null || task.id == "A0.01.03")
                is Recall -> data.cards.forEachIndexed { i, card -> assertEquals(card, daily.word(lesson, task, i)!!.text) }
                is Writing -> assertTrue(data.checks.isNotEmpty())
            }
        }
    }

    @Test fun countingAndLimits() {
        assertEquals(0, wordCount("  … !? —\n , "))
        assertEquals(4, wordCount("  E-Mail…  \nKäse, \t 32\u00a0Euro!"))
        for ((id, range) in mapOf("A2.check" to 30..45, "B1.check" to 80..100)) {
            for (lesson in section(id).variants) {
                val writing = lesson.exercises.last().content as Writing
                assertEquals(range, writing.target)
                for (n in listOf(range.first - 1, range.first, range.last, range.last + 1))
                    assertEquals(n in range, wordCount("Hallo! ".repeat(n)) in writing.target!!)
                assertEquals(4, writing.checks.size)
                val tasks = lesson.exercises
                assertEquals((tasks[0].content as Question).dialogue, (tasks[1].content as Question).dialogue)
                assertEquals((tasks[2].content as Question).reading, (tasks[3].content as Question).reading)
                val flow = MissionFlow(lesson)
                var s = flow.home()
                fun act(vararg actions: Action) { actions.forEach { s = flow.transition(s, it, 1) } }
                act(Action.Open, Action.Playback(0), Action.Select((tasks[0].content as Question).correctIndex),
                    Action.Submit, Action.Next, Action.Back)
                s = Json.decodeFromString<Session>(Json.encodeToString(s))
                assertEquals(lesson, section(id).lessonFor(s))
                assertEquals(1, s.plays)
                act(Action.Open, Action.Playback(1), Action.Playback(2))
                assertEquals(2, s.plays)
                act(Action.Playback(2, refund = true), Action.Hint)
                assertEquals(1, s.plays)
                assertTrue(s.current.supported)
                assertNotEquals(lesson.variantId, section(id).lessonFor(s.copy(completedAt = 3)).variantId)
            }
        }
    }

    @Test fun lostBagAndWritingSupport() {
        val lesson = section("A2.08").first
        val task = lesson.exercises.last()
        val writing = task.content as Writing
        val form = writing.form!!
        assertEquals(listOf("Gegenstand:", "Farbe:", "Wann?", "Wo zuletzt gesehen?"), form.fields.map { it.label })
        val flow = MissionFlow(lesson.copy(exercises = listOf(task)))
        var s = flow.transition(flow.home(), Action.Open, 0)
        fun act(action: Action) { s = flow.transition(s, action, 1) }
        assertTrue(s.current.values.isEmpty())
        form.fields.zip(listOf("Tasche", "blau", "gestern", "im Zug")).forEach { (field, text) ->
            act(Action.Field(field.key, " "))
            act(Action.Reveal)
            assertFalse(s.current.revealed)
            act(Action.Field(field.key, text))
            s = flow.upgrade(Json.decodeFromString(Json.encodeToString(s)))
        }
        act(Action.Reveal)
        assertEquals(writing.examples.single(), s.current.draft)
        act(Action.Assess("c1", Mark.UNSURE))
        s = flow.upgrade(Json.decodeFromString(Json.encodeToString(s)))
        assertEquals(Mark.UNSURE, s.current.checks["c1"])
        act(Action.Edit)
        act(Action.Field("place", "im ICE"))
        assertTrue(s.current.checks.isEmpty())
        assertEquals(writing.examples.single(), s.current.previousDraft)
        for (id in listOf("A2.07", "A2.10", "B1.04", "B1.08", "B1.09")) {
            val l = section(id).first
            val last = l.exercises.last()
            val scene = (last.content as Writing).scene!!
            assertEquals(l.exercises.first().id, scene.audioId)
            assertEquals((l.exercises.first().content as Question).dialogue, scene.lines)
            val repeat = MissionFlow(l.copy(exercises = listOf(last)))
            val start = repeat.transition(repeat.home(), Action.Open, 0)
            assertTrue(repeat.transition(start, Action.Hint, 1).current.supported)
        }
    }

    @Test fun specificKeysAndCheckpointVariants() {
        fun task(id: String) = section(id.substringBeforeLast('.')).first.exercise(id).content
        for ((id, answer) in mapOf("A2.03.05" to "möbliert · 490 € warm · 18:30",
            "B1.04.05" to "10:45–12:55 · direkt", "B1.15.05" to "Saal · 35 Plätze · ab 15 Uhr · 65 €")) {
            val data = task(id) as Question
            assertEquals(answer, data.choices[data.correctIndex])
        }
        assertEquals(4, (task("B1.07.05") as ReplyTiles).pick)
        assertEquals("Ich bin dafür,", (task("B1.13.05") as ReplyTiles).prefix)
        val refund = task("B1.11.05") as Correction
        assertEquals("80", refund.errorText)
        assertEquals("48", refund.choices[refund.correctIndex])
        val letter = (task("B1.11.08") as Writing).examples.single()
        for (detail in listOf("R17", "80 Euro", "48 Euro", "32 Euro")) assertTrue(detail in letter)
        val checks = section("A2.check").variants + section("B1.check").variants
        assertEquals(listOf("base", "garten", "base", "werkstatt"), checks.map { it.variantId })
        assertEquals(listOf("00111", "21020", "0121", "1020"), checks.map { l ->
            l.exercises.mapNotNull { (it.content as? Question)?.correctIndex }.joinToString("")
        })
        for (l in checks.takeLast(2)) {
            val tiles = l.exercises[4].content as ReplyTiles
            assertEquals(5, tiles.pick)
            assertEquals(7, tiles.tiles.size)
        }
    }

    @Test fun damagedExtensionKeepsCity() {
        fun damaged(from: String, to: String) = course.catalog {
            if (it == FULL_ASSET) asset(it).replaceFirst(from, to) else asset(it)
        }
        for (bad in listOf(damaged("06.1", "broken"), damaged("audio/A2.01.01_0.wav", "../file.wav"),
            damaged("A2.14", "B1.01"), damaged("practice.a2_01", "oops"))) {
            assertNotNull(bad.issue)
            assertEquals(140, bad.practice!!.links.size)
            assertNotNull(bad.game)
        }
        val sound = damaged("audio/grammar/a2_02_sound_0.wav", "audio/grammar/other.wav")
        assertNotNull(sound.practice!!.topics.getValue("a2_02_sound").pronunciation!!.issue)
        assertNull(sound.practice!!.topics.getValue("sound_prices").pronunciation!!.issue)
    }
}

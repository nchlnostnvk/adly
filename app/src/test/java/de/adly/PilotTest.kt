package de.adly

import java.io.File
import kotlin.random.Random
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class PilotTest {
    private val base = readCourse(File("src/main/assets/$COURSE_ASSET").readText()).revised(revisionSource)
    private val pack = File("src/main/assets/$PILOT_ASSET").readText()
    private val sections = base.pilot(pack)
    private val tasks = sections.flatMap { it.first.exercises }
    private fun task(id: String) = tasks.single { it.id == id }

    @Test fun androidAudioReferenceCoversEveryPlannedClip() {
        // The last column is an unquoted APK path. Dialogue may contain commas.
        val plan = File("../docs/qa/ADLY_03_AUDIO.csv").readLines().drop(1)
            .map { it.substringAfterLast(',').removePrefix("assets/") }
        val reference = File("src/androidTest/assets/adly03-audio-frames.csv").readLines().drop(1)
            .map { it.substringBefore(',') }
        assertEquals(42, plan.size)
        assertEquals(42, plan.distinct().size)
        assertEquals(plan.sorted(), reference.sorted())
    }

    @Test fun pilotCompositionAndContent() {
        assertEquals(File("../docs/qa/ADLY_03_CONTENT.json").readText(), pack)
        assertEquals(listOf("A0.01", "A0.02", "A0.03", "A0.04", "A0.check", "A1.01"), sections.map { it.id })
        assertEquals(listOf(8, 8, 8, 8, 6, 8), sections.map { it.first.exercises.size })
        assertEquals(46, tasks.map { it.id }.distinct().size)
        assertEquals(20, sections.sumOf { it.first.mission.lexicon.size })
        assertEquals(mapOf("listen" to 7, "match" to 5, "phonetics" to 5, "cloze" to 5, "chat" to 2,
            "edit" to 2, "recall" to 5, "reply_tiles" to 6, "write" to 6, "read" to 2, "build" to 1),
            tasks.groupingBy { it.type }.eachCount())
        assertEquals(mapOf("key" to 30, "self" to 10, "writing" to 6), tasks.groupingBy { it.grading }.eachCount())
        assertEquals(13, tasks.sumOf { (it.content as? Writing)?.checks?.size ?: 0 })
        assertEquals(base.firstMission().exercises, sections.first().first.exercises)
        assertThrows(CourseError::class.java) { base.pilot(pack.replace("02R.1", "other")) }
        assertThrows(CourseError::class.java) { base.pilot(pack.replace("A0.02.08", "bad")) }
        assertThrows(CourseError::class.java) { base.pilot(pack.replace("A0.02.03", "bad")) }
        assertThrows(CourseError::class.java) { base.pilot(pack.replace(""""correct_index": 2""", """"correct_index": 9""")) }
    }

    @Test fun allKeysAndEveryTileOrderSurviveShuffle() {
        val choices = listOf("Mira", "bin", "Tschüss, Mira!", "Klein", "bitte", "2058", "sieben",
            "воду", "Einen", "Nein, danke.", "Tom", "3802", "Mai", "чай", "Köln", "wohnst")
        assertEquals(choices, tasks.mapNotNull { (it.content as? Question)?.let { q -> q.choices[q.correctIndex] } })
        for (section in sections) for (lesson in section.variants) for (exercise in lesson.exercises) {
            val raw = lesson.mission.tasks.single { it.id == exercise.id }.source
            val data = exercise.content
            if (data is Recall) assertEquals(raw.numbers("lexicon_indices").map { lesson.mission.lexicon[it] }, data.cards)
            if (data is ReplyTiles) assertEquals(raw.array("accepted_orders").map { row ->
                row.jsonArray.map { it.jsonPrimitive.content }
            }, data.orders.map { order -> order.map { data.tiles[it] } })
            for (seed in 0..10) {
                val flow = MissionFlow(lesson.copy(exercises = listOf(exercise)), Random(seed))
                var state = flow.transition(flow.home(), Action.Open, 0)
                fun send(a: Action) { state = flow.transition(state, a, 1) }
                val start = state
                when (data) {
                    is Question -> for (i in start.current.order) {
                        state = start
                        send(Action.Select(i))
                        send(Action.Submit)
                        assertEquals(i == raw["correct_index"]!!.jsonPrimitive.int, state.current.done)
                    }
                    is ReplyTiles -> for (order in data.orders) {
                        state = start
                        assertEquals(data.tiles.indices.toList(), state.current.order.sorted())
                        order.forEach { send(Action.Select(it)) }
                        send(Action.Submit)
                        assertTrue(state.current.done)
                    }
                    is Matching -> {
                        assertEquals(data.right.indices.toList(), state.current.rightOrder.sorted())
                        for (i in start.current.order) {
                            send(Action.Select(i))
                            send(Action.Select(raw.numbers("correct_right_indices")[i], true))
                        }
                        assertTrue(state.current.done)
                        assertEquals(0, state.current.errors)
                    }
                    is Correction -> {
                        send(Action.Locate(data.error))
                        send(Action.Select(data.correctIndex))
                        send(Action.Submit)
                        assertTrue(state.current.done)
                    }
                    else -> assertTrue(exercise.grading != "key")
                }
            }
        }
        val build = task("A1.01.05").content as ReplyTiles
        assertEquals("Jetzt", build.prefix)
        assertFalse(build.prefix in build.tiles)
        assertEquals(build.pick, build.tiles.size)
        assertEquals(listOf("wohne", "ich", "in Bonn."), build.orders.single().map { build.tiles[it] })
        assertFalse(build.grade(listOf(1, 2, 0)))
    }

    @Test fun originalUtf16OffsetsAndReplacementAreBothRequired() {
        for ((id, range, result) in listOf(Triple("A0.02.05", Fragment(6, 11), "Name: Stein."),
            Triple("A0.03.05", Fragment(8, 9), "Code: 1 9 3 0."))) {
            val data = task(id).content as Correction
            assertEquals(range, data.error)
            assertEquals(result, data.corrected)
            assertTrue(data.fragments.size >= 2)
            for (fragment in data.fragments) for (i in data.choices.indices)
                assertEquals(fragment == range && i == data.correctIndex, data.grade(fragment, i))
            assertFalse(data.copy(errorText = "bad").grade(range, data.correctIndex))
            assertFalse(data.copy(corrected = "bad").grade(range, data.correctIndex))
            assertFalse(data.grade(range, 99))
        }
        val item = (task("A0.03.05").content as Correction).copy(draft = "🦅 7 7", error = Fragment(5, 6),
            corrected = "🦅 7 9")
        assertEquals(listOf(Fragment(3, 4), Fragment(5, 6)), item.fragments)
        for (range in listOf(Fragment(3, 4), Fragment(-1, 0), Fragment(5, 7), Fragment(6, 5),
            Fragment(5, 5), Fragment(1, 2), Fragment(0, 1))) assertFalse(item.grade(range, item.correctIndex))
        assertTrue(item.grade(Fragment(5, 6), item.correctIndex))
    }

    @Test fun variantsUseOneSceneAndConsistentWriting() {
        val check = sections.single { it.id == "A0.check" }
        assertEquals(listOf("tom", "nora", "paul"), check.variants.map { it.variantId })
        for ((index, lesson) in check.variants.withIndex()) {
            val name = listOf("Tom", "Nora", "Paul")[index]
            val code = listOf("3802", "0476", "7315")[index]
            val q = lesson.exercises.map { it.content }
            val first = q[0] as Question
            val second = q[1] as Question
            assertEquals(name, first.choices[first.correctIndex])
            assertEquals(code, second.choices[second.correctIndex])
            assertEquals(first.dialogue, second.dialogue)
            val spoken = code.map { "null eins zwei drei vier fünf sechs sieben acht neun".split(' ')[it.digitToInt()] }
                .joinToString(", ")
            assertEquals(listOf("Hallo, ich bin $name. Dein Code ist $spoken.", "Wie bitte?",
                spoken.replaceFirstChar { it.uppercase() } + ". Tschüss!"), first.dialogue.map { it.text })
            assertFalse(code in first.explanation || spoken in first.explanation)
            val writing = q.last() as Writing
            assertEquals("Name: Mai. Tisch: 5. Getränk: Tee.", writing.reading)
            listOf(2, 3).forEach { assertEquals(writing.reading, (q[it] as Question).reading) }
            assertTrue(name in writing.examples.single() && name in writing.checks.last().tip)
            assertEquals(3, writing.checks.size)
            assertEquals(2, (q[4] as ReplyTiles).orders.size)
            val flow = MissionFlow(lesson)
            var run = flow.home()
            fun send(a: Action) { run = flow.transition(run, a, 1) }
            send(Action.Open)
            send(Action.Playback(0))
            send(Action.Playback(1, true))
            assertEquals(0, run.plays)
            if (index == 0) send(Action.Hint)
            send(Action.Select(first.correctIndex))
            send(Action.Submit)
            val prior = run.current
            send(Action.Next)
            assertEquals(index == 0, run.current.supported)
            if (index == 1) send(Action.Hint)
            repeat(5) { send(Action.Playback(run.plays)) }
            send(Action.Back)
            send(Action.Open)
            send(Action.Select((second.correctIndex + 1) % second.choices.size))
            send(Action.Submit)
            send(Action.Retry)
            assertEquals(3, run.plays)
            assertEquals(index != 2, run.current.hintUsed)
            assertEquals(prior, run.steps[lesson.exercises.first().id])
            assertEquals(run.variantId, lesson.variantId)
        }
    }

    @Test fun dictationsAndPairsHideSolutionsUntilRequested() {
        for (id in listOf("A0.02.08", "A0.03.08")) {
            val data = task(id).content as Writing
            assertFalse(checkNotNull(data.dictation) in data.prompt)
            assertFalse(data.examples.single() in data.prompt)
        }
        val sound = task("A0.02.03").content as Phonetics
        assertTrue(sound.comparePairs)
        assertFalse("Sie" in sound.prompt || "wie" in sound.prompt)
    }
}

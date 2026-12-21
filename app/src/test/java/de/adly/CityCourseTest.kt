package de.adly

import java.io.File
import kotlin.random.Random
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class CityCourseTest {
    private fun asset(path: String) = File("src/main/assets/$path").readText()
    private val course = readCourse(asset(COURSE_ASSET)).revised(asset(REVISION_ASSET))
    private val city = course.cityCatalog(::asset)
    private val tasks = city.sections.flatMap { it.first.exercises }
    private fun section(id: String) = city.sections.single { it.id == id }.first

    @Test fun coverageAndMappings() {
        assertEquals(File("../docs/qa/ADLY_05_CONTENT.json").readText(), asset(CITY_ASSET))
        assertNull(city.issue)
        assertNull(city.practiceIssue)
        assertEquals(392, course.tasks.distinctBy { it.id }.size)
        assertEquals(course.pilot(asset(PILOT_ASSET)), city.sections.take(6))
        assertEquals(18, city.sections.size)
        assertEquals("A1.check", city.sections.last().id)
        assertEquals(140, tasks.distinctBy { it.id }.size)
        assertEquals(13, tasks.distinctBy { it.type }.size)
        assertEquals(mapOf("key" to 90, "self" to 32, "writing" to 18), tasks.groupingBy { it.grading }.eachCount())
        assertEquals(40, tasks.sumOf { (it.content as? Writing)?.checks?.size ?: 0 })
        val content = city.practice!!
        assertEquals(tasks.map { it.id }.toSet(), content.links.keys)
        assertEquals(64, content.words.size)
        assertEquals(39, content.topics.size)
        val articles = content.topics.values.mapNotNull { it.pronunciation }
        assertEquals(16, articles.size)
        val clips = articles.flatMap { article ->
            assertNull(article.issue)
            article.words + article.examples.values
        }
        assertEquals(79, clips.size)
        assertEquals(79, clips.distinctBy { it.controlId }.size)
        assertEquals(8, content.words.values.count { !it.audio.startsWith("audio/words/") })
        val csv = File("../docs/qa/ADLY_05_AUDIO.csv").readLines().drop(1).map { it.substringBefore(',') }
        assertEquals(123, csv.distinct().size)
        assertEquals(csv, File("src/androidTest/assets/adly05-audio-frames.csv").readLines().drop(1)
            .map { it.substringBefore(',') })
        for (s in city.sections.drop(6)) for (task in s.first.exercises) {
            when (val data = task.content) {
                is Phonetics -> {
                    assertNotNull(data.question)
                    assertFalse("Ответь голосом" in data.prompt)
                }
                is Matching -> data.keys.forEachIndexed { index, key ->
                    assertEquals(Expression(data.left[index], data.right[key]), content.word(s.first, task, index)!!.text)
                }
                is Recall -> data.cards.forEachIndexed { index, card ->
                    assertEquals(card, content.word(s.first, task, index)!!.text)
                }
                else -> Unit
            }
        }
    }

    @Test fun damagedPacksKeepUsableMaterial() {
        fun read(from: String, to: String) = course.cityCatalog {
            if (it == CITY_ASSET) asset(it).replaceFirst(from, to) else asset(it)
        }
        for (damaged in listOf(read("05.1", "unknown"), read("A1.12", "A2.01"))) {
            assertNotNull(damaged.issue)
            assertEquals(46, damaged.practice!!.links.size)
            assertEquals(6, damaged.sections.size)
        }
        val sound = read("audio/grammar/sound_prices_0.wav", "../file.wav")
        assertNotNull(sound.practice!!.topics.getValue("sound_prices").pronunciation!!.issue)
        assertNull(sound.practice!!.topics.getValue("sound_clock").pronunciation!!.issue)
        assertNull(read("hof8.finish", "other").game)
        assertNotNull(read("practice.a1_mine", "practice.greet").practiceIssue)
    }

    @Test fun shuffledKeysOrderUndoAndFixedPrefix() {
        val keys = mapOf("A1.04.05" to 2, "A1.05.05" to 1, "A1.11.05" to 0)
        for (task in tasks.filter { it.type in setOf("order", "decide", "build", "reply_tiles") }) {
            val lesson = section(task.id.substringBeforeLast('.')).copy(exercises = listOf(task))
            repeat(8) { seed ->
                val flow = MissionFlow(lesson, Random(seed))
                var run = flow.transition(flow.home(), Action.Open, 0)
                fun send(action: Action) { run = flow.transition(run, action, 1) }
                val data = task.content
                if (data is Question) {
                    assertEquals(keys.getValue(task.id), data.correctIndex)
                    send(Action.Select(run.current.order.first { it != data.correctIndex }))
                    send(Action.Submit)
                    assertTrue(run.current.wrong)
                    send(Action.Retry)
                    send(Action.Select(data.correctIndex))
                } else {
                    val tiles = data as ReplyTiles
                    tiles.orders.forEach { assertTrue(tiles.grade(it)) }
                    val order = tiles.orders.first()
                    if (task.type == "order" || task.id == "A1.09.05") {
                        if (task.type == "order") {
                            assertTrue(task.instruction.isNotBlank())
                            assertEquals(task.id, lesson.mission.id + ".05")
                        } else assertEquals("In der Küche", tiles.prefix)
                        (order.dropLast(2) + order.takeLast(2).reversed()).forEach { send(Action.Select(it)) }
                        send(Action.Submit)
                        assertTrue(run.current.wrong)
                        send(Action.Retry)
                        send(Action.Clear)
                    }
                    send(Action.Select(order.first()))
                    send(Action.Submit)
                    assertEquals(order.size == 1, run.current.done)
                    if (order.size > 1) {
                        run = Json.decodeFromString<Session>(Json.encodeToString(run))
                        send(Action.Remove(order.first()))
                        assertTrue(run.current.sequence.isEmpty())
                        order.forEach { send(Action.Select(it)) }
                    }
                }
                send(Action.Submit)
                assertTrue(task.id, run.current.done)
                assertEquals(run, flow.transition(run, Action.Submit, 2))
            }
        }
    }

    @Test fun linaLimitSharedSupportAndFreeWriting() {
        val lesson = section("A1.check")
        val questions = lesson.exercises.mapNotNull { it.content as? Question }
        assertEquals(listOf(0, 1, 2, 0, 0), questions.map { it.correctIndex })
        assertEquals(questions[0].dialogue, questions[1].dialogue)
        assertEquals("A1.check", questions[1].audioId)
        assertEquals(course.checkpoints[1].sources.string("reading_de"), questions[2].reading)
        assertEquals(questions[2].reading, questions[3].reading)
        assertNull((lesson.exercises.last().content as Writing).form)
        val flow = MissionFlow(lesson)
        var s = flow.home()
        fun act(vararg actions: Action) { actions.forEach { s = flow.transition(s, it, 1) } }
        act(Action.Open, Action.Playback(0), Action.Playback(0), Action.Playback(1, refund = true))
        assertEquals(0, s.plays)
        act(Action.Playback(0), Action.Hint, Action.Select(0), Action.Submit, Action.Next, Action.Back, Action.Open)
        assertTrue(s.current.supported)
        assertEquals(1, s.plays)
        act(Action.Playback(1), Action.Playback(2))
        assertEquals(2, s.plays)
        questions.drop(1).forEach { act(Action.Select(it.correctIndex), Action.Submit, Action.Next) }
        act(Action.Draft("Test"), Action.Reveal, Action.Assess("c1", Mark.NO), Action.Edit, Action.Draft("Test 2"))
        assertEquals("Test", s.current.previousDraft)
        assertTrue(s.current.checks.isEmpty())
    }

    @Test fun everyWrongTurnAndBothFinishes() {
        val game = city.game!!
        var p = GameProgress(game.entry)
        fun play(action: Action) { p = game.play(p, action, Random(0)) }
        play(GameAction.Enter)
        for (branch in listOf("cafe", "garden")) {
            for (id in listOf("time", "route", branch, "locker", "reply")) {
                assertEquals(id, p.node)
                val moves = game.scenes.getValue(id).actions
                for ((i, move) in moves.withIndex()) if (move.target in game.hints) {
                    play(GameAction.Choose(i))
                    assertEquals(move.target, p.node)
                    assertEquals(p, game.restore(BonusRecord(game.id, Json.encodeToString(p))).progress)
                    play(GameAction.Return)
                    assertEquals(id, p.node)
                }
                play(GameAction.Choose(moves.indexOfFirst { it.target !in game.hints && (id != "route" || it.target == branch) }))
            }
            assertEquals(8, p.mistakes)
            assertEquals(game.finish, p.node)
            val correct = game.puzzle.orders.single()
            assertEquals(5, correct.size)
            for (extra in game.puzzle.tiles.indices - correct.toSet()) {
                (correct.take(4) + extra).forEach { play(Action.Select(it)) }
                play(Action.Submit)
                assertTrue(p.answer!!.wrong)
                play(Action.Retry)
                play(Action.Clear)
            }
            correct.forEach { play(Action.Select(it)) }
            play(Action.Submit)
            assertEquals(p, game.play(p, Action.Submit))
            assertTrue(p.won && branch in p.completed)
            play(GameAction.Replay)
        }
        assertEquals(setOf("cafe", "garden"), p.completed)
    }
}

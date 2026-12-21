package de.adly

import java.io.File
import kotlin.random.Random
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class RevisionTest {
    private val base = readCourse(File("src/main/assets/$COURSE_ASSET").readText())
    private val patch = Json.parseToJsonElement(revisionSource).jsonObject

    @Test fun allReplacementsAndChecksKeepIdentityAndSources() {
        val active = base.revised(revisionSource)
        assertEquals("02R.1", active.revision)
        assertEquals(base.tasks.map { it.id }, active.tasks.map { it.id })
        assertEquals(mapOf("key" to 250, "self" to 92, "writing" to 50),
            active.tasks.groupingBy { it.grading }.eachCount())
        assertFalse(active.tasks.any { it.type == "speak" })
        val changed = active.tasks.mapNotNull { it.revisedContent }
        assertEquals(27, changed.filterIsInstance<ReplyTiles>().size)
        assertEquals(23, changed.filterIsInstance<Question>().size)
        assertEquals(50, changed.filterIsInstance<Writing>().size)
        assertEquals(135, changed.filterIsInstance<Writing>().sumOf { it.checks.size })
        for ((old, task) in base.tasks.zip(active.tasks)) {
            when (old.type) {
                "speak" -> {
                    assertEquals(patch.getValue("replacements").jsonArray.single {
                        it.jsonObject["id"] == JsonPrimitive(old.id)
                    }, task.source)
                    when (val data = task.revisedContent) {
                        is Question -> for (seed in 0..8) {
                            val order = data.choices.indices.shuffled(Random(seed))
                            assertEquals(listOf(task.source.getValue("correct_index").jsonPrimitive.int),
                                order.filter(data::grade))
                        }
                        is ReplyTiles -> {
                            val solutions = task.source.getValue("accepted_orders").jsonArray.map { row ->
                                row.jsonArray.map { data.tiles.indexOf(it.jsonPrimitive.content) }
                            }
                            assertEquals(solutions, data.orders)
                            solutions.forEach {
                                assertTrue(data.grade(it))
                                assertFalse(data.grade(it.drop(1)))
                            }
                        }
                        else -> fail(task.id)
                    }
                }
                "write" -> {
                    val data = task.revisedContent as Writing
                    val item = patch.getValue("writing").jsonArray.single {
                        it.jsonObject["id"] == JsonPrimitive(old.id)
                    }.jsonObject
                    assertEquals((item["prompt_ru"] ?: old.source.getValue("prompt_ru")).jsonPrimitive.content, data.prompt)
                    assertEquals(item["examples_de"]?.jsonArray?.map { it.jsonPrimitive.content }
                        ?: listOf(old.source.getValue("example_de").jsonPrimitive.content), data.examples)
                    assertEquals(item.getValue("checks").jsonArray.map { it.jsonObject["key"] },
                        data.checks.map { JsonPrimitive(it.key) })
                }
                else -> assertEquals(old, task)
            }
        }
        base.checkpoints.zip(active.checkpoints).forEach { (old, new) ->
            for (field in listOf("reading_de", "listening_de")) assertEquals(old.sources[field], new.sources[field])
        }
    }

    @Test fun sourceOrderDoesNotSelectReplacementsOrChangeBuildAndOrder() {
        val reordered = JsonObject(patch + listOf("replacements", "writing").associateWith {
            JsonArray(patch.getValue(it).jsonArray.reversed())
        })
        val active = base.revised(reordered.toString())
        assertEquals(base.revised(revisionSource), active)
        val stage = base.stages.first()
        val mission = stage.modules.first()
        val reorderedMission = mission.copy(tasks = mission.tasks.reversed())
        val reorderedStage = stage.copy(modules = listOf(reorderedMission) + stage.modules.drop(1))
        val moved = base.copy(stages = listOf(reorderedStage) + base.stages.drop(1))
            .revised(revisionSource).firstMission()
        assertEquals(active.firstMission().exercises.reversed(), moved.exercises)
    }

    @Test fun everyRevisedExerciseAcceptsItsOwnAnswers() {
        val active = base.revised(revisionSource)
        val lesson = active.firstMission()
        for (task in active.tasks) {
            val content = task.revisedContent ?: continue
            val exercise = Exercise(task.id, task.type, task.grading, "", content)
            val flow = MissionFlow(lesson.copy(exercises = listOf(exercise)), Random(13))
            var state = flow.transition(flow.home(), Action.Open, 0)
            fun act(action: Action) { state = flow.transition(state, action, 1) }
            when (content) {
                is ReplyTiles -> {
                    assertEquals(content.tiles.indices.toList(), state.current.order.sorted())
                    content.orders.first().forEach { act(Action.Select(it)) }
                }
                is Question -> act(Action.Select(content.correctIndex))
                is Writing -> {
                    act(Action.Draft("Test"))
                    act(Action.Reveal)
                    for (check in content.checks) {
                        act(Action.Submit)
                        assertFalse(state.current.done)
                        act(Action.Assess(check.key, Mark.NO))
                    }
                }
                else -> fail(task.id)
            }
            act(Action.Submit)
            assertTrue(task.id, state.current.done)
        }
    }

    @Test fun feedbackUsesFirstWholeTileOrPosition() {
        val data = base.revised(revisionSource).firstMission().exercise("A0.01.07").content as ReplyTiles
        fun reason(vararg words: String) = data.reason(words.map { data.tiles.indexOf(it) })
        assertEquals(data.feedback[0].message, reason("Tschüss!", "Ich", "bist", "Mira."))
        assertEquals(data.feedback[1].message, reason("Hallo!", "Ich", "bist", "Mira."))
        assertEquals(data.feedback[2].message, reason("Hallo!", "Ich", "bist", "Alex."))
        assertEquals(data.feedback[3].message, reason("Ich", "Hallo!", "bin", "Alex."))
        assertEquals(data.explanation, data.copy(feedback = emptyList()).reason(listOf(0, 1, 2, 3)))
    }

    @Test fun rejectsInvalidPatchBeforeStartingMission() {
        fun reject(key: String, field: String, index: Int = 0, mutate: (MutableMap<String, JsonElement>) -> Unit) {
            val rows = patch.getValue(key).jsonArray.toMutableList()
            val row = rows[index].jsonObject
            rows[index] = JsonObject(row.toMutableMap().apply(mutate))
            val error = assertThrows(CourseError::class.java) {
                base.revised(JsonObject(patch + (key to JsonArray(rows))).toString())
            }
            assertTrue(error.location, field in error.location)
            if (field != "id") assertTrue(error.location, row.getValue("id").jsonPrimitive.content in error.location)
        }
        for (key in listOf("writing", "replacements")) {
            for (id in listOf("alien", "A0.01.01", patch.getValue(key).jsonArray[1].jsonObject.getValue("id").jsonPrimitive.content))
                reject(key, "id") { it["id"] = JsonPrimitive(id) }
            val short = JsonArray(patch.getValue(key).jsonArray.dropLast(1))
            assertThrows(CourseError::class.java) { base.revised(JsonObject(patch + (key to short)).toString()) }
        }
        reject("replacements", "tiles") { it["tiles"] = JsonArray(List(8) { JsonPrimitive("a") }) }
        reject("replacements", "pick") { it["pick"] = JsonPrimitive(0) }
        for (order in listOf("[]", """[["A"]]""", """[["Ich","Ich","bin","Alex."]]""",
            """[["Hallo!","Ich","bin","?"]]""", """[["Ich","bin","Alex."]]"""))
            reject("replacements", "accepted_orders") { it["accepted_orders"] = Json.parseToJsonElement(order) }
        val chat = patch.getValue("replacements").jsonArray.indexOfFirst { "choices" in it.jsonObject }
        reject("replacements", "correct_index", chat) { it["correct_index"] = JsonPrimitive(99) }
        reject("replacements", "position") {
            it["feedback"] = Json.parseToJsonElement("""[{"position":4,"expected":"Ich","message_ru":"test"}]""")
        }
        for (field in listOf("key", "question_ru", "tip_ru")) reject("writing", field) {
            val check = it.getValue("checks").jsonArray.first().jsonObject
            it["checks"] = JsonArray(listOf(JsonObject(check + (field to JsonPrimitive(" ")))))
        }
        reject("writing", "key") { it["checks"] = JsonArray(List(2) { _ -> it.getValue("checks").jsonArray.first() }) }
        reject("writing", "checks") { it["checks"] = JsonArray(emptyList()) }
        assertThrows(CourseError::class.java) { base.revised(revisionSource.replace("0.1.0", "0.2.0")) }
    }
}

package de.adly

import java.io.File
import kotlin.random.Random
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class CourseTest {
    private val source = File("src/main/assets/$COURSE_ASSET").readText()
    private val compact by lazy { Json.parseToJsonElement(source).toString() }

    @Test fun bundledCourseIsOriginalAndComplete() {
        assertArrayEquals(File("../docs/Adly_course_ru_de.json").readBytes(),
            File("src/main/assets/$COURSE_ASSET").readBytes())
        val course = readCourse(source)
        assertEquals("0.1.0", course.version)
        assertEquals(listOf("A0", "A1", "A2", "B1"), course.stages.map { it.id })
        val modules = course.stages.flatMap { it.modules }
        assertEquals(46, modules.size)
        assertTrue(modules.all { it.tasks.size == 8 })
        assertEquals(course.stages.map { it.id }, course.checkpoints.map { it.stage })
        assertTrue(course.checkpoints.all { it.tasks.size == 6 })
        val tasks = modules.flatMap { it.tasks } + course.checkpoints.flatMap { it.tasks }
        assertEquals(392, tasks.size)
        assertEquals(392, tasks.map { it.id }.toSet().size)
        assertEquals(13, tasks.map { it.type }.toSet().size)
        assertEquals(mapOf("key" to 200, "self" to 92, "rubric" to 100),
            tasks.groupingBy { it.grading }.eachCount())
        assertEquals(listOf(1, 3, 7, 14, 30), course.intervals)
        assertEquals(8, course.games.size)
        assertEquals("A1.08", course.bonus.getValue("after_module").jsonPrimitive.content)
        val route = course.bonus.getValue("nodes").jsonArray.map { it.jsonObject }
            .single { it["id"] == JsonPrimitive("route") }
        assertEquals(setOf("cafe", "garden"), route.getValue("actions").jsonArray.map {
            it.jsonObject.getValue("target").jsonPrimitive.content
        }.toSet())
    }

    @Test fun gradesOriginalIndicesAcrossPermutations() {
        val lesson = readCourse(source).revised(revisionSource).firstMission()
        assertEquals("У двери во двор", lesson.mission.title)
        val exercise = lesson.exercises.single { it.type == "cloze" }
        val question = exercise.content as Question
        assertEquals("A0.01.04", exercise.id)
        assertEquals("Ich ___ Ben.", question.prompt)
        assertEquals("bin", question.choices[question.correctIndex])
        val orders = (0..30).map { question.choices.indices.shuffled(Random(it)) }.distinct()
        assertTrue(orders.size > 1)
        for (order in orders) {
            for (original in order) {
                assertEquals(question.choices[original] == "bin", question.grade(original))
            }
        }
        assertThrows(IllegalArgumentException::class.java) { question.grade(-1) }
    }

    @Test fun gradingFollowsData() {
        val changed = compact.replaceFirst(""""choices":["bist","bin","ist"],"correct_index":1""",
            """"choices":["bist","bin","ist"],"correct_index":2""")
        assertTrue((readCourse(changed).revised(revisionSource).firstMission().exercise("A0.01.04").content as Question).grade(2))
    }

    private fun rejects(original: String, replacement: String, field: String) {
        val changed = compact.replaceFirst(original, replacement)
        assertNotEquals(original, compact, changed)
        val error = assertThrows(CourseError::class.java) { readCourse(changed).revised(revisionSource).firstMission() }
        assertTrue(error.location, field in error.location)
    }

    @Test fun rejectsBadReferencesAndKeys() {
        assertThrows(CourseError::class.java) { readCourse("{") }
        rejects(""""modules":["A0.01"""", """"modules":["missing"""", "modules")
        rejects(""""review_candidates":["A0.01"]""", """"review_candidates":["missing"]""", "review_candidates")
        rejects(""""id":"A0.01.02"""", """"id":"A0.01.01"""", "A0.01.01")
        rejects(""""correct_index":1""", """"correct_index":3""", "A0.01.04 · correct_index")
        rejects(""""correct_index":0""", """"correct_index":-1""", "correct_index")
        rejects(""""lexicon_indices":[1""", """"lexicon_indices":[4""", "lexicon_indices")
        rejects(""""correct_right_indices":[1,2""", """"correct_right_indices":[2,2""", "correct_right_indices")
        rejects(""""accepted_orders":[["wohne"""", """"accepted_orders":[["ich"""", "accepted_orders")
    }

    @Test fun checksExclusiveUtf16RangeAndReplacement() {
        rejects(""""error_range_utf16":[6,11]""", """"error_range_utf16":[6,12]""", "error_range_utf16")
        rejects(""""corrected":"Name: Stein."""", """"corrected":"Name: Mai."""", "corrected")
        val withSurrogate = compact.replace("Name: Stien.", "🦅Name: Stien.")
            .replace("Name: Stein.", "🦅Name: Stein.")
            .replaceFirst(""""error_range_utf16":[6,11]""", """"error_range_utf16":[8,13]""")
        readCourse(withSurrogate)
    }

    @Test fun checksBonusBranchesRetriesAndFinalReturn() {
        rejects(""""target":"garden"""", """"target":"cafe"""", "garden")
        rejects(""""target":"time_hint"""", """"target":"missing"""", "target")
        rejects(""""target":"time"""", """"target":"route"""", "time_hint")
        rejects(""""target":"finish"""", """"target":"route"""", "target")
        val brokenFinish = compact.replaceAfterLast(""""target":""", """"missing"}}}""")
        assertEquals("finish · target",
            assertThrows(CourseError::class.java) { readCourse(brokenFinish) }.location)
    }
}

val revisionSource get() = File("src/main/assets/$REVISION_ASSET").readText()

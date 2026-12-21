package de.adly

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class WritingFieldsTest {
    private val sections = readCourse(File("src/main/assets/$COURSE_ASSET").readText())
        .revised(revisionSource).pilot(File("src/main/assets/$PILOT_ASSET").readText())

    private fun writing(id: String) = sections.flatMap { it.first.exercises }
        .single { it.id == id }.content as Writing

    @Test fun onlyPilotFormsChangeAndExamplesFollowVariant() {
        for (id in listOf("A0.01.08", "A0.04.08")) assertNull(writing(id).form)
        val eva = writing("A1.01.08")
        assertEquals("Ева родом из Вены и сейчас живёт в Кёльне. Заполни её анкету", eva.prompt)
        assertEquals("Name: Eva\nWohnort: Köln", eva.examples.single())
        for (lesson in sections.single { it.id == "A0.check" }.variants) {
            val data = lesson.exercise("A0.check.6").content as Writing
            val form = checkNotNull(data.form)
            val name = checkNotNull(lesson.variantId).replaceFirstChar { it.uppercase() }
            assertEquals("Name: Mai\nTisch: 5\nTschüss, $name!", data.examples.single())
            val values = mapOf("name" to "Müller", "table" to "05", "farewell" to "Bis bald, $name!")
            assertTrue(form.complete(values))
            for (key in values.keys) assertFalse(form.complete(values - key))
            assertEquals("Name: Müller\nTisch: 05\nBis bald, $name!", form.format(values))
            assertEquals(values, form.parse("Name: Müller. Tisch: 05. Bis bald, $name!"))
        }
    }

    @Test fun oneAttemptSurvivesEditsPartialSaveAndComparison() {
        val lesson = sections.last().first
        val flow = MissionFlow(lesson.copy(exercises = listOf(lesson.exercise("A1.01.08"))))
        var state = flow.transition(flow.home(), Action.Open, 0)
        val id = state.current.attemptId
        fun send(vararg actions: Action) {
            actions.forEach { state = flow.transition(state, it, 1) }
            val codec = StepsConverter()
            assertEquals(state, flow.upgrade(state.copy(steps = codec.decode(codec.encode(state.steps)))))
        }
        send(Action.Draft("bypass"), Action.Field("other", "x"), Action.Reveal)
        assertTrue(state.current.values.isEmpty())
        assertFalse(state.current.revealed)
        send(Action.Field("name", "Eva"), Action.Back, Action.Open, Action.Reveal)
        assertFalse(state.current.revealed)
        send(Action.Field("city", "  "), Action.Reveal)
        assertFalse(state.current.revealed)
        send(Action.Field("city", "Wien"), Action.Reveal, Action.Assess("c1", Mark.NO))
        assertEquals("Name: Eva\nWohnort: Wien", state.current.draft)
        send(Action.Edit, Action.Field("city", "Wien"), Action.Reveal)
        assertEquals(Mark.NO, state.current.checks["c1"])
        send(Action.Edit, Action.Field("city", ""), Action.Reveal)
        assertFalse(state.current.revealed)
        assertTrue(state.current.checks.isEmpty())
        send(Action.Field("city", "Köln"), Action.Reveal, Action.Reveal)
        assertEquals("Name: Eva\nWohnort: Köln", state.current.draft)
        send(Action.Assess("c1", Mark.NO), Action.Assess("c2", Mark.UNSURE), Action.Submit, Action.Submit)
        assertTrue(state.summary)
        assertEquals(1, state.finishedCount)
        assertEquals(id, state.current.attemptId)
    }

    @Test fun oldDraftConversionIsConservativeAndIdempotent() {
        val form = checkNotNull(writing("A1.01.08").form)
        for (draft in listOf("Name: Eva. Wohnort: Köln.", "Name: Eva\r\nWohnort: Köln")) {
            val step = Step(draft = draft, revealed = true, compared = true, checks = mapOf("c1" to Mark.YES))
            val restored = form.restore(step)
            assertEquals(step.copy(values = mapOf("name" to "Eva", "city" to "Köln"),
                draft = "Name: Eva\nWohnort: Köln"), restored)
            assertEquals(restored, form.restore(restored))
            assertEquals(step.copy(done = true), form.restore(step.copy(done = true)))
        }
        for (draft in listOf("  Eva\nKöln!   ", "Name: Eva. Wohnort: Wien. Wohnort: Köln.", "Name: Eva")) {
            val old = Step(draft = draft, compared = true, revealed = true, checks = mapOf("c2" to Mark.NO))
            assertEquals(old.copy(previousDraft = draft), form.restore(old))
        }
        val code = checkNotNull(writing("A0.03.08").form)
        for (text in listOf("0047", "null  vier, fünf!")) {
            assertEquals(text, code.restore(Step(draft = text)).values["code"])
            assertEquals("Code: $text", code.restore(Step(draft = "Code: $text")).draft)
        }
        val surname = checkNotNull(writing("A0.02.08").form)
        assertEquals("Groß", surname.restore(Step(draft = "Groß")).values["name"])
    }
}

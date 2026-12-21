package de.adly

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PilotUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()
    private fun hidden(text: String) {
        compose.onAllNodes(hasText(text, substring = true) or hasContentDescription(text, substring = true),
            useUnmergedTree = true).assertCountEquals(0)
    }

    private fun sections() = testCourse(compose.activity).pilot(compose.activity.assets.open(PILOT_ASSET)
        .bufferedReader().use { it.readText() })

    private fun narrow(content: @Composable () -> Unit) {
        compose.runOnUiThread {
            compose.activity.setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 1.7f)) {
                    Box(Modifier.width(320.dp)) { Page { content() } }
                }
            }
        }
    }

    private fun field(label: String) = compose.onNode(hasContentDescription(label) and hasSetTextAction())

    @Test fun growingLetterStaysVisibleAboveKeyboard() {
        val ctx = compose.activity
        val catalog = testCourse(ctx).catalog { ctx.assets.open(it).bufferedReader().use { r -> r.readText() } }
        val task = catalog.sections.last().first.exercises.last()
        val draft = "Hallo! Ich bin Mia."
        val initial = Step(draft = draft, previousDraft = draft)
        compose.runOnUiThread {
            ctx.setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 1.7f)) {
                    // Bound the viewport independently of the emulator's keyboard and screen size.
                    Box(Modifier.width(320.dp).height(380.dp)) {
                        Page { WritingForm(task.id, task.content as Writing, initial, rememberLessonAudio()) {} }
                    }
                }
            }
        }
        val input = compose.onNode(hasSetTextAction())
        input.performScrollTo().performClick()
        input.performTextReplacement("$draft Ich möchte zum Buchclub kommen. Meine Nummer ist 0123456. Darf ich einen Freund mitbringen?")
        compose.waitForIdle()
        val node = input.assertIsFocused().fetchSemanticsNode()
        assertTrue("The expanded letter is clipped", node.boundsInRoot.height >= node.size.height - 1)
    }

    private fun editable(label: String, expected: String) {
        val node = field(label).fetchSemanticsNode()
        assertEquals(expected, node.config[SemanticsProperties.EditableText].text)
    }

    private fun showWriting(lesson: Lesson, initial: Step = Step()) {
        val task = lesson.exercises.last()
        val flow = MissionFlow(lesson.copy(exercises = listOf(task)))
        val run = flow.transition(flow.home(), Action.Open, 0)
        var state by mutableStateOf(flow.upgrade(run.copy(steps = mapOf(task.id to initial))))
        narrow {
            key(state.commandKey) {
                WritingForm(task.id, task.content as Writing, state.current, rememberLessonAudio()) {
                    state = flow.transition(state, it, 1)
                }
            }
        }
    }

    @Test fun evaFieldsKeyboardAndReassessment() {
        val lesson = sections().last().first
        val data = lesson.exercises.last().content as Writing
        showWriting(lesson)
        val compare = compose.onNodeWithText("Сравнить с примером")
        compare.assertIsNotEnabled()
        editable("Name:", "")
        editable("Wohnort:", "")
        hidden("Eva")
        hidden("Köln")
        data.checks.forEach { hidden(it.question) }
        field("Name:").performScrollTo().performClick().performTextInput("Eva")
        editable("Name:", "Eva")
        compare.assertIsNotEnabled()
        field("Name:").performImeAction()
        field("Wohnort:").assertIsFocused().performTextInput("   ")
        compare.assertIsNotEnabled()
        field("Wohnort:").performTextReplacement("Kln")
        field("Wohnort:").performTextInputSelection(TextRange(1))
        field("Wohnort:").performTextInput("ö")
        editable("Wohnort:", "Köln")
        compare.assertIsEnabled()
        field("Wohnort:").performTextClearance()
        compare.assertIsNotEnabled()
        field("Wohnort:").performTextInput("Wien")
        field("Wohnort:").performImeAction()
        field("Wohnort:").assertIsNotFocused()
        compare.assertIsEnabled().performScrollTo().performClick()
        compose.onNodeWithText("Name: Eva\nWohnort: Wien").assertExists()
        compose.onNodeWithText("Name: Eva\nWohnort: Köln").assertExists()
        val yes = data.checks.first().question + " · Да"
        compose.onNodeWithContentDescription(yes).performScrollTo().performClick()
        tap("Исправить")
        editable("Name:", "Eva")
        editable("Wohnort:", "Wien")
        field("Wohnort:").performScrollTo().performClick()
        compare.performScrollTo().performClick()
        compose.onNodeWithContentDescription(yes).assertIsSelected()
        tap("Исправить")
        field("Wohnort:").performScrollTo().performTextReplacement("Köln")
        compare.performScrollTo().performClick()
        compose.onAllNodesWithText("Name: Eva\nWohnort: Köln").assertCountEquals(2)
        compose.onNodeWithContentDescription(yes).assertIsNotSelected()
    }

    @Test fun checkpointFormsUseCardAndCurrentRecipient() {
        for (lesson in sections().single { it.id == "A0.check" }.variants) {
            val data = lesson.exercises.last().content as Writing
            showWriting(lesson)
            compose.onNodeWithText(checkNotNull(data.reading)).assertExists()
            val compare = compose.onNodeWithText("Сравнить с примером")
            field("Name:").performScrollTo().performClick().performTextInput("Mai")
            field("Name:").performImeAction()
            field("Tisch:").assertIsFocused().performTextInput("5")
            field("Tisch:").performImeAction()
            compare.assertIsNotEnabled()
            field("Прощание").assertIsFocused().performTextInput("Bis bald!")
            field("Прощание").performImeAction()
            compare.performScrollTo().performClick()
            compose.onNodeWithText("Name: Mai\nTisch: 5\nBis bald!").assertExists()
            compose.onNodeWithText(data.examples.single()).assertExists()
            data.checks.forEach { compose.onNodeWithText(it.question).assertExists() }
        }
    }

    @Test fun previousComparisonAndUnsplitDraftSurviveUpdate() {
        val lesson = sections().last().first
        val text = "  Aus Wien, jetzt in Köln!  "
        showWriting(lesson, Step(draft = text, compared = true, revealed = true, checks = mapOf("c1" to Mark.NO)))
        compose.onNodeWithText(text).assertExists()
        compose.onNodeWithContentDescription("В поле Name стоит Eva? · Нет").assertIsSelected()
        tap("Исправить")
        compose.onNodeWithText("Предыдущий черновик").assertExists()
        compose.onNodeWithText(text).assertExists()
        editable("Name:", "")
        editable("Wohnort:", "")
        compose.onNodeWithText("Сравнить с примером").assertIsNotEnabled()
    }

    @Test fun dictationKeyboardWithoutLeaksAndMissingClipFallback() {
        val tasks = sections().flatMap { it.first.exercises }
        val dictations = tasks.filter { (it.content as? Writing)?.dictation != null }
        var index by mutableIntStateOf(0)
        var step by mutableStateOf(Step())
        val send: Send = { action ->
            step = when (action) {
                is Action.Field -> step.copy(values = mapOf(action.key to action.text))
                Action.Hint -> step.copy(hintUsed = true, supported = true)
                Action.Reveal -> step.copy(revealed = true)
                else -> step
            }
        }
        narrow {
            key(index, step.revealed) {
                WritingForm("missing", dictations[index].content as Writing, step, rememberLessonAudio(), send)
            }
        }
        for ((i, task) in dictations.withIndex()) {
            compose.runOnIdle { step = Step(); index = i }
            val data = task.content as Writing
            val transcript = checkNotNull(data.dictation)
            hidden(transcript)
            hidden(data.examples.single())
            data.checks.forEach { hidden(it.question) }
            val text = if (i == 0) "Meyer" else "sechs eins neun vier"
            compose.onNode(hasSetTextAction()).performScrollTo().performTextInput(text)
            val field = checkNotNull(data.form).fields.single()
            compose.onNode(hasSetTextAction()).assertContentDescriptionEquals(field.label)
            compose.runOnIdle { assertEquals(text, step.values[field.key]) }
            hidden(transcript)
            tap(if (i == 0) "Показать текст" else "Слушать диктант")
            compose.onNodeWithText(transcript).performScrollTo().assertIsDisplayed()
            compose.runOnIdle { assertTrue(step.supported) }
            tap("Сравнить с примером")
            compose.onNodeWithText(data.examples.single()).performScrollTo().assertIsDisplayed()
        }
    }

    @Test fun secondQuestionCanStartSceneAndRefundsMissingNextClip() {
        val lesson = sections().single { it.id == "A0.check" }.first
        val flow = MissionFlow(lesson)
        var run by mutableStateOf(flow.transition(flow.home(), Action.Open, 0))
        val send: Send = { run = flow.transition(run, it, 1) }
        send(Action.Select((lesson.exercises.first().content as Question).correctIndex))
        send(Action.Submit)
        val firstAnswer = run.current
        send(Action.Next)
        val task = lesson.exercises[1]
        // This one-clip dictation starts normally, then the second scene file is missing.
        val data = (task.content as Question).copy(audioId = "A0.02.08")
        narrow {
            androidx.compose.foundation.layout.Column {
                Choices(task, data, run.current, rememberLessonAudio(), send, run.plays)
            }
        }
        tap("Слушать диалог")
        compose.waitUntil(5_000) { run.plays == 1 }
        compose.waitUntil(10_000) { run.current.supported }
        compose.runOnIdle {
            assertEquals(0, run.plays)
            assertTrue(run.current.hintUsed)
            assertFalse(firstAnswer.supported)
            assertEquals(firstAnswer, run.steps[lesson.exercises.first().id])
        }
        compose.onNodeWithText(compose.activity.getString(R.string.sound_unavailable))
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(data.dialogue.first().text, substring = true)
            .performScrollTo().assertIsDisplayed()
    }

    @Test fun pairDoesNotRevealCodeAndReadingIsAlwaysAvailable() {
        val checkpoint = sections().single { it.id == "A0.check" }
        var lesson by mutableStateOf(checkpoint.first)
        var position by mutableIntStateOf(0)
        var step by mutableStateOf(Step())
        narrow {
            key(lesson.variantId, position, step.result) {
                val task = lesson.exercises[position]
                val data = task.content as Question
                val audio = rememberLessonAudio()
                if (step.result) Result(task, step, audio, pairDone = false)
                else ColumnChoices(task, data, step, audio)
            }
        }
        for (variant in checkpoint.variants) {
            val first = variant.exercises.first().content as Question
            val second = variant.exercises[1].content as Question
            for (index in first.choices.indices) {
                compose.runOnIdle {
                    lesson = variant
                    position = 0
                    step = Step(selected = index, done = first.grade(index), wrong = !first.grade(index))
                }
                second.choices.forEach(::hidden)
                first.dialogue.forEach { hidden(it.text) }
                hidden("Слушать ещё раз")
            }
            for (p in 2..3) {
                val q = variant.exercises[p].content as Question
                compose.runOnIdle { position = p; step = Step(order = q.choices.indices.toList()) }
                compose.onNodeWithText(checkNotNull(q.reading)).performScrollTo().assertIsDisplayed()
                tap(q.choices[q.correctIndex])
                hidden("Чтение с опорой")
            }
        }
    }

    @Composable
    private fun ColumnChoices(task: Exercise, data: Question, step: Step, audio: LessonAudio) {
        androidx.compose.foundation.layout.Column { Choices(task, data, step, audio, {}) }
    }

    @Test fun editAndBuildWithLargeText() {
        val sections = sections()
        val edit = sections[1].first.exercise("A0.02.05")
        val build = sections.last().first.exercise("A1.01.05")
        val lesson = sections[1].first.copy(exercises = listOf(edit, build))
        val flow = MissionFlow(lesson)
        var session by mutableStateOf(flow.transition(flow.home(), Action.Open, 0))
        val send: Send = { session = flow.transition(session, it, 1) }
        narrow {
            androidx.compose.foundation.layout.Column {
                if (session.taskId == edit.id) CorrectionForm(edit.content as Correction, session.current, send)
                else ReplyForm(build.content as ReplyTiles, session.current, send)
            }
        }
        tap("Name")
        tap("Stein")
        tap("Отменить выбор")
        compose.onNodeWithText("Проверить").assertIsNotEnabled()
        tap("Stien")
        tap("Stein")
        tap("Проверить")
        compose.runOnIdle { assertTrue(session.current.done); send(Action.Next) }
        compose.onNodeWithText("Jetzt").assertHasNoClickAction()
        listOf("wohne", "ich", "in Bonn.", "Проверить").forEach { tap(it) }
        compose.runOnIdle { assertTrue(session.current.done) }
    }
}

package de.adly

import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.room.Room
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue

class CityRouteUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    // Drive the real screen tree. Drain callbacks on the instrumentation thread so Room never
    // runs on the UI thread, and never inject an answer straight into the repository.
    @Test fun allFiftySections() {
        val ctx = compose.activity
        val catalog = testCourse(ctx).catalog { ctx.assets.open(it).bufferedReader().use { r -> r.readText() } }
        val db = Room.inMemoryDatabaseBuilder(ctx, ProgressDatabase::class.java).build()
        try {
            val repo = PilotRepository(catalog.sections, db.progress(), catalog.practice, game = catalog.game)
            var state by mutableStateOf(repo.resume())
            val pending = ConcurrentLinkedQueue<Action>()
            compose.runOnUiThread { ctx.setContent { DailyApp(state) { pending.add(it) } } }
            fun drain() {
                compose.waitForIdle()
                var next = state
                while (true) next = repo.apply(next, pending.poll() ?: break)
                state = next
            }
            fun tap(matcher: SemanticsMatcher) {
                val control = compose.onNode(matcher and hasClickAction())
                if (control.fetchSemanticsNode().config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled))
                    compose.mainClock.advanceTimeBy(500)
                control.assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
                drain()
            }
            fun press(text: String) = tap(hasText(text))
            fun enter(text: String, label: String? = null) {
                val matcher = if (label == null) hasSetTextAction() else hasContentDescription(label) and hasSetTextAction()
                compose.onNode(matcher).performTextReplacement(text)
                drain()
            }
            var count = 0
            var questions = 0
            for (section in catalog.sections) {
                val lesson = section.first
                assertEquals(section.id, state.primary!!.id)
                press(if (lesson.checkpoint) "Начать проверку" else "Начать миссию")
                for (task in lesson.exercises) {
                    assertEquals(task.id, state.active!!.run.taskId)
                    when (val data = task.content) {
                        is Question -> {
                            if (task.id == "A1.check.2") press("Показать текст")
                            if (task.type == "decide") {
                                press(data.choices[(data.correctIndex + 1) % data.choices.size])
                                press("Проверить")
                                assertTrue(state.active!!.run.current.wrong)
                                press("Попробовать ещё раз")
                            }
                            press(data.choices[data.correctIndex])
                            press("Проверить")
                        }
                        is Correction -> {
                            val index = data.fragments.indexOf(data.error)
                            tap(hasContentDescription(ctx.getString(R.string.fragment, index + 1, data.errorText)))
                            press(data.choices[data.correctIndex])
                            press("Проверить")
                        }
                        is Matching -> data.keys.forEachIndexed { i, key ->
                            press(data.left[i])
                            press(data.right[key])
                        }
                        is Phonetics -> {
                            if (data.comparePairs) press("Сверить пары")
                            press("Да")
                        }
                        is Recall -> data.cards.forEach {
                            press("Показать ответ")
                            press("Вспомнил")
                        }
                        is ReplyTiles -> {
                            val order = data.orders.first()
                            if (task.type == "order") {
                                compose.onNodeWithText(data.prompt).assertExists()
                                order.reversed().forEach { press(data.tiles[it]) }
                                press("Проверить")
                                press("Исправить ответ")
                                press("Очистить ответ")
                                compose.onNodeWithText("Проверить").assertIsNotEnabled()
                            }
                            order.forEach { press(data.tiles[it]) }
                            press("Проверить")
                        }
                        is Writing -> {
                            val form = data.form
                            if (form == null) enter("Hallo!")
                            else form.fields.forEach { enter(if (it.numeric) "5" else "Test", it.label) }
                            press("Сравнить с примером")
                            data.checks.forEach { tap(hasContentDescription("${it.question} · Да")) }
                            questions += data.checks.size
                            press("К итогам")
                        }
                    }
                    assertEquals(task.id, ++count, state.uniqueCount)
                    if (task.content !is Writing) press("Дальше")
                }
                press(if (lesson.checkpoint) "Завершить проверку" else "Завершить миссию")
                compose.onNodeWithText("$count из 392").assertExists()
            }
            compose.onNodeWithText(ctx.getString(R.string.course_done)).assertExists()
            assertEquals(135, questions)
            assertEquals(392, state.uniqueCount)
            assertEquals(368, state.daily!!.schedule.cards.size)
        } finally { db.close() }
    }
}

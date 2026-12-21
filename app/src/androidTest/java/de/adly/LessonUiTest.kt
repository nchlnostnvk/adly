package de.adly

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LessonUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun awaitText(text: String): SemanticsNodeInteraction {
        compose.waitUntil(15_000) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
        return compose.onNodeWithText(text).performScrollTo()
    }

    @Test fun wrongAnswerRecreationThenCorrectRetry() {
        val context = compose.activity.application as TestApplication
        val lesson = testLesson(context)
        val question = lesson.exercise("A0.01.04").content as Question
        awaitText("Начать миссию").performClick()
        val dialogue = lesson.exercise("A0.01.01").content as Question
        awaitText(dialogue.prompt)
        compose.onNodeWithText(dialogue.dialogue.first().text, substring = true).assertDoesNotExist()
        awaitText("Показать текст").performClick()
        awaitText("Чтение с опорой")
        awaitText(dialogue.choices[dialogue.correctIndex]).performClick()
        checkAnswer()
        advance()
        val match = lesson.exercise("A0.01.02").content as Matching
        match.keys.forEachIndexed { index, key ->
            awaitText(match.left[index]).performClick()
            awaitText(match.right[key]).performClick()
        }
        advance()
        awaitText("Да")
        compose.mainClock.advanceTimeBy(600)
        awaitText("Да").performClick()
        advance()
        awaitText("Проверить").assertIsNotEnabled()
        compose.onNodeWithText(question.explanation).assertDoesNotExist()
        compose.onNodeWithContentDescription("Ich пропуск Ben.").assertExists()
        awaitText("bist").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasText("bist") and isSelected()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.activityRule.scenario.recreate()
        awaitText("bist").assertIsSelected()
        compose.onNodeWithText(question.explanation).assertDoesNotExist()
        awaitText("Проверить").performTouchInput { doubleClick() }
        awaitText("Пока неверно").assertIsDisplayed().assertIsFocused()
        compose.activityRule.scenario.recreate()
        awaitText("С ich говорим bin, с du — bist").assertIsDisplayed()
        awaitText("Ich bin Ben.").assertIsDisplayed()
        compose.onNodeWithText(question.explanation).assertDoesNotExist()
        awaitText("Подробнее").performClick()
        awaitText(question.explanation).assertIsDisplayed()
        compose.mainClock.advanceTimeBy(600)
        awaitText("Попробовать ещё раз").assertIsEnabled().performClick()
        awaitText("bin").performClick()
        checkAnswer()
        awaitText("Верно!").assertIsDisplayed()
        context.database.openHelper.readableDatabase.query(
            "SELECT count(*) FROM attempts WHERE taskId='A0.01.04'"
        ).use {
            it.moveToFirst()
            assertEquals(2, it.getInt(0))
        }
        advance()
        val chat = lesson.exercise("A0.01.05").content as Question
        awaitText(chat.prompt)
        awaitText(chat.choices[chat.correctIndex]).performClick()
        checkAnswer()
        advance()
        val recall = lesson.exercise("A0.01.06").content as Recall
        recall.cards.forEachIndexed { index, card ->
            awaitText(card.ru)
            compose.onNodeWithText(card.de).assertDoesNotExist()
            clickWhenReady("Показать ответ")
            awaitText(card.de)
            clickWhenReady(if (index == 1) "Ещё повторю" else "Вспомнил")
        }
        advance()
        val reply = lesson.exercise("A0.01.07").content as ReplyTiles
        awaitText(reply.prompt)
        awaitText("Проверить").assertIsNotEnabled()
        fun assemble(vararg words: String) {
            words.forEachIndexed { index, word ->
                awaitText(word).performClick()
                awaitText("Твой ответ · ${index + 1} из 4")
            }
            clickWhenReady("Проверить", double = true)
        }
        val errors = listOf(
            listOf("Tschüss!", "Ich", "bin", "Alex."),
            listOf("Hallo!", "Ich", "bin", "Mira."),
            listOf("Hallo!", "Ich", "bist", "Alex."),
            listOf("Ich", "Hallo!", "bin", "Alex.")
        )
        errors.forEachIndexed { i, words ->
            assemble(*words.toTypedArray())
            awaitText(reply.feedback[i].message)
            compose.onNodeWithText(reply.explanation).assertDoesNotExist()
            clickWhenReady("Исправить ответ")
            awaitText("Твой ответ · 4 из 4")
            awaitText("Очистить ответ").performClick()
            awaitText("Твой ответ · 0 из 4")
        }
        assemble("Hallo!", "Ich", "heiße", "Alex.")
        awaitText("Hallo! Ich heiße Alex.")
        advance()
        val write = lesson.exercise("A0.01.08").content as Writing
        awaitText(write.prompt)
        write.examples.forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("   ")
        awaitText("Сравнить с примером").assertIsNotEnabled()
        field.performTextReplacement("Hallo, Lina!")
        clickWhenReady("Сравнить с примером")
        write.examples.forEach { awaitText(it) }
        awaitText("К итогам").assertIsNotEnabled()
        fun mark(index: Int, label: String) = compose.onNodeWithContentDescription(
            "${write.checks[index].question} · $label").performScrollTo()
        mark(0, "Нет").performClick()
        awaitText(write.checks[0].tip)
        awaitText("К итогам").assertIsNotEnabled()
        compose.activityRule.scenario.recreate()
        awaitText(write.checks[0].tip)
        clickWhenReady("Исправить сообщение")
        clickWhenReady("Сравнить с примером")
        awaitText(write.checks[0].tip)
        mark(0, "Нет").assertIsSelected()
        clickWhenReady("Исправить сообщение")
        awaitText(write.prompt)
        field.assertTextContains("Hallo, Lina!").performTextReplacement("Hi! Mein Name ist Lina.")
        clickWhenReady("Сравнить с примером")
        awaitText("К итогам").assertIsNotEnabled()
        mark(0, "Нет").assertIsNotSelected()
        val choices = listOf("Да", "Нет", "Не уверен")
        for (first in choices) for (second in choices) {
            listOf(first, second).forEachIndexed { i, option ->
                mark(i, option).performClick()
                compose.waitUntil(5000) {
                    compose.onAllNodes(hasContentDescription("${write.checks[i].question} · $option") and isSelected())
                        .fetchSemanticsNodes().isNotEmpty()
                }
                val tip = compose.onNodeWithText(write.checks[i].tip)
                if (option == "Да") tip.assertDoesNotExist() else tip.assertExists()
            }
            awaitText("К итогам").assertIsEnabled()
        }
        mark(0, "Да").performClick()
        clickWhenReady("К итогам", double = true)
        awaitText("Итоги миссии")
        awaitText(write.checks[1].tip)
        compose.onNodeWithText(write.checks[0].tip).assertDoesNotExist()
        awaitText("Стоит повторить")
        compose.activityRule.scenario.recreate()
        clickWhenReady("Завершить миссию", double = true)
        clickWhenReady("Пройти ещё раз")
        awaitText(dialogue.prompt)
        context.database.openHelper.readableDatabase.query(
            "SELECT count(*), count(completedAt), (SELECT count(*) FROM attempts) FROM mission_runs"
        ).use {
            it.moveToFirst()
            assertEquals(2, it.getInt(0))
            assertEquals(1, it.getInt(1))
            assertEquals(13, it.getInt(2))
        }
    }

    private fun clickWhenReady(text: String, double: Boolean = false) {
        awaitText(text)
        compose.mainClock.advanceTimeBy(600)
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasText(text) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        val control = awaitText(text)
        if (double) control.performTouchInput { doubleClick() } else control.performClick()
    }

    private fun advance() {
        clickWhenReady("Дальше", double = true)
    }

    private fun checkAnswer() {
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasText("Проверить") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        awaitText("Проверить").performClick()
    }
}

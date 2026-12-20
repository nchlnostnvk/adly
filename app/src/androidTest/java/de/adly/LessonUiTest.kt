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
        val question = readCourse(context.assets.open(COURSE_ASSET).bufferedReader().use {
            it.readText()
        }).preview().question
        awaitText("Попробовать задание").performClick()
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
        awaitText("Пока неверно").assertIsDisplayed()
        compose.activityRule.scenario.recreate()
        awaitText(question.explanation).assertIsDisplayed()
        compose.mainClock.advanceTimeBy(600)
        awaitText("Попробовать ещё раз").assertIsEnabled().performClick()
        awaitText("bin").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasText("Проверить") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        awaitText("Проверить").performClick()
        awaitText("Верно!").assertIsDisplayed()
        context.database.openHelper.readableDatabase.query(
            "SELECT count(*) FROM attempts"
        ).use {
            it.moveToFirst()
            assertEquals(2, it.getInt(0))
        }
    }
}

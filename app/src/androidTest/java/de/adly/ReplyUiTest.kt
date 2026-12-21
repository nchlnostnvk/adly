package de.adly

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ReplyUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun shuffledChatFirstSolutionAndLongReplyOnNarrowScreen() {
        val course = testCourse(compose.activity)
        val lesson = course.firstMission()
        fun exercise(id: String): Exercise {
            val task = course.tasks.single { it.id == id }
            return Exercise(id, task.type, task.grading, "", checkNotNull(task.revisedContent))
        }
        val chat = exercise("A1.02.07")
        val reply = exercise("A0.01.07")
        val long = exercise("B1.check.5")
        val flow = MissionFlow(lesson.copy(exercises = listOf(chat, reply, long)), Random(42))
        var session by mutableStateOf(flow.transition(flow.home(), Action.Open, 0))
        val send: Send = { session = flow.transition(session, it, 1) }
        compose.runOnUiThread {
            compose.activity.setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 1.7f)) {
                    androidx.compose.foundation.layout.Box(Modifier.width(320.dp)) {
                        key(session.taskId) {
                            Page {
                                when (session.taskId) {
                                    chat.id -> Choices(chat, chat.content as Question, session.current,
                                        rememberLessonAudio(), send)
                                    reply.id -> ReplyForm(reply.content as ReplyTiles, session.current, send)
                                    long.id -> ReplyForm(long.content as ReplyTiles, session.current, send)
                                }
                            }
                        }
                    }
                }
            }
        }
        fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()
        val data = chat.content as Question
        assertNotEquals(data.choices.indices.toList(), session.current.order)
        tap(data.choices[data.correctIndex])
        tap("Проверить")
        compose.runOnIdle { assertTrue(session.current.done); send(Action.Next) }
        for (task in listOf(reply, long)) {
            val tiles = task.content as ReplyTiles
            for (index in tiles.orders.first()) tap(tiles.tiles[index])
            tap("Проверить")
            compose.runOnIdle { assertTrue(session.current.done); send(Action.Next) }
        }
    }
}

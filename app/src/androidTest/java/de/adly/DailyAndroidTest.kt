package de.adly

import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.*
import androidx.room.Room
import java.time.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class DailyAndroidTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun fixture(block: (ProgressDao, List<Section>, DailyContent) -> Unit) {
        val ctx = compose.activity
        val course = testCourse(ctx)
        fun text(path: String) = ctx.assets.open(path).bufferedReader().use { it.readText() }
        val sections = course.pilot(text(PILOT_ASSET))
        val db = Room.inMemoryDatabaseBuilder(ctx, ProgressDatabase::class.java).build()
        try {
            block(db.progress(), sections, readDaily(text(DAILY_ASSET), course, sections).withPronunciation(sections, ::text))
        } finally {
            db.close()
        }
    }

    @Test fun allPronunciationButtonsPlayTheirOwnClip() = fixture { _, _, content ->
        val topics = content.topics.values.filter { it.category == "phonetics" }
        assertEquals(5, topics.size)
        playTopics(topics, 23)
    }

    @Test fun allCityPronunciationButtonsPlayTheirOwnClip() {
        val ctx = compose.activity
        val catalog = testCourse(ctx).catalog { ctx.assets.open(it).bufferedReader().use { r -> r.readText() } }
        val topics = catalog.practice!!.topics.values.filter { it.category == "phonetics" && it.id.startsWith("sound_") }
        assertEquals(11, topics.size)
        playTopics(topics, 56)
    }

    @Test fun advancedPronunciationButtons() {
        val ctx = compose.activity
        val catalog = testCourse(ctx).catalog { ctx.assets.open(it).bufferedReader().use { r -> r.readText() } }
        val topics = catalog.practice!!.topics.values.filter { it.category == "phonetics" && it.level in setOf("A2", "B1") }
        assertEquals(30, topics.size)
        playTopics(topics, 125)
    }

    private fun playTopics(topics: List<Topic>, expected: Int) {
        val ctx = compose.activity
        var count = 0
        for (topic in topics) {
            val article = topic.pronunciation!!
            lateinit var player: LessonAudio
            compose.runOnUiThread {
                ctx.setContent {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, 1.7f)) {
                        player = rememberLessonAudio()
                        Box(Modifier.width(320.dp)) { Page { Pronunciation(topic, article, player) } }
                    }
                }
            }
            compose.runOnIdle { assertFalse(player.playing) }
            for (clip in article.words + article.examples.values) {
                val word = clip in article.words
                val play = ctx.getString(if (word) R.string.play_word else R.string.play_example, clip.textDe)
                val node = compose.onNodeWithContentDescription(play)
                node.performScrollTo().assertIsDisplayed().assertHasClickAction()
                    .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
                assertFalse(node.fetchSemanticsNode().config.contains(androidx.compose.ui.semantics.SemanticsProperties.Text))
                node.performClick()
                compose.runOnUiThread {
                    assertEquals(clip, player.selectedClip)
                    assertTrue(player.playing)
                }
                compose.waitUntil(5000) { !player.playing }
                assertFalse(clip.path, player.failed)
                node.assertExists()
                count++
            }
        }
        assertEquals(expected, count)
    }

    @Test fun switchWhileLoadingStopRetryAndLoseFocus() = fixture { _, _, content ->
        val topic = content.topics.getValue("ie_ei")
        val article = topic.pronunciation!!
        val wie = article.words.first()
        val mein = article.words[2]
        val missing = wie.copy(controlId = "missing", path = "audio/grammar/missing.wav")
        lateinit var audio: LessonAudio
        compose.runOnUiThread {
            compose.activity.setContent {
                audio = rememberLessonAudio()
                Page { Pronunciation(topic, article.copy(words = listOf(missing, mein)), audio) }
            }
        }
        compose.onNodeWithContentDescription("Послушать слово «wie»").performClick()
        compose.onNodeWithText("Не удалось воспроизвести", substring = true).assertExists()
        compose.onNodeWithContentDescription("Послушать слово «mein»").performClick()
        compose.onNodeWithText("Не удалось воспроизвести", substring = true).assertDoesNotExist()
        compose.runOnUiThread {
            audio.toggle(wie)
            audio.toggle(mein)
            audio.toggle(wie)
            assertEquals(wie, audio.selectedClip)
        }
        android.os.SystemClock.sleep(120)
        compose.runOnUiThread {
            assertTrue(audio.playing)
            assertEquals(wie, audio.selectedClip)
            audio.toggle(wie)
            assertFalse(audio.playing)
            audio.toggle(wie)
            assertTrue(audio.playing)
        }
        compose.waitUntil(5000) { !audio.playing }
        assertFalse(audio.failed)
        val other = LessonAudio(compose.activity)
        compose.runOnUiThread {
            audio.toggle(article.examples.values.last())
            other.play(listOf(mein.path))
        }
        compose.waitUntil(5000) { !audio.playing }
        compose.runOnUiThread {
            assertTrue(other.playing)
            other.stop()
            audio.toggle(wie)
        }
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        assertFalse(audio.playing)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        compose.runOnIdle { assertFalse(audio.playing) }
    }

    @Test fun articleReturnsToUnchangedCorrection() = fixture { dao, sections, content ->
        val repo = PilotRepository(sections, dao, content)
        val debt = Debt("A0.02.05", null, 0, error = true)
        val schedule = Schedule().assign(debt).learn("hello", 0)
        dao.saveDaily(DailyRecord(payload = kotlinx.serialization.json.Json.encodeToString(schedule)))
        var pilot = repo.apply(repo.resume(), DailyAction.Start(listOf(debt.key)))
        val data = pilot.daily!!.lesson!!.exercises.single().content as Correction
        pilot = repo.apply(pilot, Action.Locate(data.error))
        pilot = repo.apply(pilot, Action.Select(1))
        pilot = repo.apply(pilot, Action.Submit)
        val before = pilot
        assertTrue(before.daily!!.training!!.session!!.current.wrong)
        val commands = java.util.concurrent.LinkedBlockingQueue<Action>()
        var screen by mutableStateOf(pilot)
        compose.runOnUiThread {
            compose.activity.setContent { DailyApp(screen) { if (it != DailyAction.Refresh) commands.add(it) } }
        }
        fun navigate(label: String) {
            compose.onNodeWithText(label).performScrollTo().performClick()
            pilot = repo.apply(pilot, commands.remove())
            screen = pilot
            compose.waitForIdle()
        }
        navigate("Разобрать правило")
        val saved = dao.record()
        val example = compose.onNodeWithContentDescription("Послушать пример «Mein Name ist Klein.»")
        example.performScrollTo().performClick()
        compose.onNodeWithContentDescription("Остановить пример «Mein Name ist Klein.»").assertExists()
        assertTrue(commands.isEmpty())
        assertEquals(saved, dao.record())
        navigate("Потренироваться")
        example.assertDoesNotExist()
        fun back() {
            compose.onNodeWithContentDescription("Назад").performScrollTo().performClick()
            pilot = repo.apply(pilot, commands.remove())
            screen = pilot
            compose.waitForIdle()
        }
        back()
        example.assertIsDisplayed().performClick()
        back()
        assertEquals(before, repo.resume())
        assertEquals(0, dao.countEvents("rule"))
        assertEquals(0, dao.countEvents("card"))
        assertEquals(1, dao.countEvents("review"))
    }

    @Test fun tomorrowAndDelayedReturn() = fixture { dao, sections, content ->
        var time = Clock.fixed(Instant.parse("2026-12-20T20:59:00Z"), ZoneId.of("Europe/Moscow"))
        val repo = PilotRepository(sections, dao, content) { time }
        var state = repo.resume()
        fun daily() = state.daily!!
        fun send(vararg actions: Action) {
            for (action in actions) state = repo.apply(state, action)
        }
        assertTrue(daily().schedule.cards.isEmpty())
        send(Action.Enter("A0.01"), Action.Select(0), Action.Submit, Action.Next)
        val lesson = sections.first().first
        val match = lesson.exercises[1].content as Matching
        send(Action.Select(0), Action.Select(0, true))
        assertTrue(daily().schedule.cards.isEmpty())
        match.keys.forEachIndexed { index, key -> send(Action.Select(index), Action.Select(key, true)) }
        assertEquals(8, daily().schedule.cards.size)
        assertFalse(daily().stats.first.last().passed)
        send(Action.Next, Action.Rate(true), Action.Next, Action.Select(0), Action.Submit)
        val wrong = state.active!!.run
        send(DailyAction.Rule("intro"), DailyAction.Practice, Action.Select(2))
        assertEquals(state, repo.resume())
        val pending = state
        send(Action.Submit)
        assertEquals(state, repo.apply(pending, Action.Submit))
        assertEquals(state, repo.resume())
        assertEquals(1, dao.countEvents("rule"))
        send(Action.Next, Action.Back)
        assertEquals(wrong, state.active!!.run)
        send(Action.Retry, Action.Select(1), Action.Submit, Action.Next, Action.Select(1), Action.Submit)
        val key = "A0.01.04/"
        assertEquals(1, daily().schedule.debts.getValue(key).remaining)
        send(Action.Next)
        repeat(4) { send(Action.Reveal, Action.Rate(true)) }
        assertEquals(0, daily().schedule.debts.getValue(key).remaining)
        val original = state.active!!.run
        send(DailyAction.Start(listOf(key)), Action.Select(1), Action.Submit, Action.Next)
        assertEquals(original, state.active!!.run)
        assertFalse(daily().due.any { it.key == key })
        send(Action.Back)
        time = Clock.offset(time, Duration.ofMinutes(2))
        send(DailyAction.Refresh)
        assertEquals(9, daily().due.size)
        assertEquals(1, daily().due.count { it.key == key })
        assertEquals(1, daily().due.count { it.key == "bye/DE_RU" })
        assertEquals(state, repo.resume())
        val tomorrow = state
        compose.runOnUiThread {
            compose.activity.setContent {
                MaterialTheme(colorScheme = lightColorScheme(primary = teal, surface = paper)) {
                    Surface(color = paper, contentColor = ink, modifier = Modifier.fillMaxSize()) {
                        Box(Modifier.safeDrawingPadding()) { DailyApp(tomorrow) {} }
                    }
                }
            }
        }
        compose.onNodeWithText("Повторить сегодня · 9").assertExists()
        compose.onNodeWithText("Начать повтор · 3").performScrollTo().assertIsDisplayed()
        compose.activity.openFileOutput("tomorrow.png", 0).use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        send(DailyAction.Start(listOf(key)), Action.Select(1), Action.Submit, Action.Next)
        assertFalse(key in daily().schedule.debts)
        assertEquals(original.copy(inExercise = false), state.primary!!.run)
        assertEquals(2, daily().schedule.days.size)
        assertEquals(2, dao.countEvents("review"))
    }

    @Test fun noraReviewKeepsItsOwnPlaysAndChoices() = fixture { dao, sections, content ->
        val clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)
        val repo = PilotRepository(sections, dao, content) { clock }
        val debt = Debt("A0.check.2", "nora", clock.day(), hint = true)
        val s = Schedule().assign(debt)
        dao.saveDaily(DailyRecord(payload = kotlinx.serialization.json.Json.encodeToString(s)))
        var state = repo.resume()
        fun send(action: Action) { state = repo.apply(state, action) }
        send(DailyAction.Start(listOf(debt.key)))
        send(Action.Playback(0))
        val data = state.daily!!.lesson!!.exercises.single().content as Question
        assertEquals("0476", data.choices[data.correctIndex])
        send(Action.Select(data.correctIndex))
        val session = state.daily!!.training!!.session!!
        assertEquals(1, session.plays)
        send(Action.Back)
        send(DailyAction.Rule("numbers_sound"))
        val article = state
        val saved = dao.record()
        compose.runOnUiThread {
            compose.activity.setContent { DailyApp(article) { assertEquals(DailyAction.Refresh, it) } }
        }
        val word = compose.onNodeWithContentDescription("Послушать слово «zehn»")
        val example = compose.onNodeWithContentDescription("Послушать пример «zehn»")
        word.performScrollTo().performClick()
        compose.onNodeWithContentDescription("Остановить слово «zehn»").assertExists()
        example.performScrollTo().performClick()
        word.assertExists()
        compose.onNodeWithContentDescription("Остановить пример «zehn»").performClick()
        example.assertExists()
        assertEquals(saved, dao.record())
        send(Action.Back)
        state = repo.resume()
        send(DailyAction.Resume)
        assertEquals(session, state.daily!!.training!!.session)
        send(Action.Submit)
        send(Action.Next)
        assertTrue(state.daily!!.schedule.debts.isEmpty())
        assertEquals(0, state.uniqueCount)
        assertTrue(dao.runs(sections.first().first.version).isEmpty())
    }

    @Test fun narrowCardDoesNotExposeAnswerAndRestoresAfterRating() = fixture { dao, sections, content ->
        val repo = PilotRepository(sections, dao, content)
        val schedule = Schedule().learn("my_name", 0).learn("hello", 0)
        dao.saveDaily(DailyRecord(payload = kotlinx.serialization.json.Json.encodeToString(schedule)))
        val order = schedule.cards.values.filter { it.direction == Direction.RU_DE }.map { it.key }
        var state = repo.apply(repo.resume(), DailyAction.Start(order))
        val word = content.words.getValue("my_name")
        fun show() {
            val current = state.daily!!
            compose.runOnUiThread {
                compose.activity.setContent {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, 1.7f)) {
                        Box(Modifier.width(320.dp)) { Flashcard(current, current.training!!) {} }
                    }
                }
            }
        }
        show()
        listOf(word.text.de, word.example.de, "Послушать").forEach {
            compose.onAllNodes(hasText(it, substring = true) or hasContentDescription(it, substring = true),
                useUnmergedTree = true).assertCountEquals(0)
        }
        compose.onNodeWithText("Показать ответ").performScrollTo().assertIsDisplayed()
        state = repo.apply(state, Action.Reveal)
        assertEquals(state, repo.resume())
        show()
        listOf("Снова", "Трудно", "Хорошо", "Легко").forEach {
            compose.onNodeWithText(it).performScrollTo().assertIsDisplayed()
        }
        val previous = state
        state = repo.apply(previous, DailyAction.Rate(Grade.GOOD))
        assertEquals(state, repo.apply(previous, DailyAction.Rate(Grade.GOOD)))
        assertEquals(state, repo.resume())
        assertEquals(1, dao.countEvents("card"))
        assertEquals(1, state.daily!!.training!!.index)
    }
    @Test fun wordAndGrammarSearch() = fixture { dao, sections, content ->
        val repo = PilotRepository(sections, dao, content)
        val schedule = Schedule().learn("my_name", 0).learn("hello", 0)
        dao.saveDaily(DailyRecord(payload = kotlinx.serialization.json.Json.encodeToString(schedule)))
        val pilot = repo.resume()
        compose.runOnUiThread {
            compose.activity.setContent { DailyApp(pilot) {} }
        }
        compose.onNodeWithText("Слова").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("HEISSE")
        compose.onNodeWithText("Ich heiße …").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Hallo!").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextReplacement("пРиВеТ")
        compose.onNodeWithText("Hallo!").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Грамматика").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("felix")
        compose.onNodeWithText("Приветствие и прощание").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Как представиться").assertDoesNotExist()
    }

    @Test fun migrateV4KeepsEvaAndNoraAndInitializesOnce() = fixture { _, sections, content ->
        val ctx = compose.activity
        val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val schema = instrumentation.context.assets.open("de.adly.ProgressDatabase/4.json")
            .bufferedReader().use { org.json.JSONObject(it.readText()).getJSONObject("database") }
        val name = "v4-${java.util.UUID.randomUUID()}.db"
        val rows = sections.map { section ->
            val lesson = section.first
            val steps = lesson.exercises.associate { it.id to Step(done = true) }
            Session("first-${section.id}", lesson.version, section.id, lesson.exercises.last().id, steps,
                completedAt = 123, revision = lesson.revision, variantId = lesson.variantId)
        }
        val eva = rows.last().copy(runId = "eva", completedAt = null, taskId = "A1.01.08",
            steps = mapOf("A1.01.08" to Step(values = mapOf("name" to "Eva"), draft = "Name: Eva")))
        val nora = rows.single { it.missionId == "A0.check" }.copy(runId = "nora", completedAt = null,
            taskId = "A0.check.2", inExercise = true, variantId = "nora", plays = 2,
            steps = mapOf("A0.check.2" to Step(order = listOf(0, 1, 2), selected = 1)))
        val expected = rows + eva + nora
        try {
            ctx.openOrCreateDatabase(name, 0, null).use { sql ->
                val tables = schema.getJSONArray("entities")
                for (i in 0 until tables.length()) {
                    val table = tables.getJSONObject(i)
                    sql.execSQL(table.getString("createSql").replace("\${TABLE_NAME}", table.getString("tableName")))
                }
                expected.forEach { r ->
                    sql.execSQL("INSERT INTO mission_runs VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
                        arrayOf<Any?>(r.runId, r.courseVersion, r.missionId, r.taskId, StepsConverter().encode(r.steps),
                            if (r.inExercise) 1 else 0, 0, r.completedAt, r.revision, r.legacySteps, r.variantId, r.plays))
                }
                sql.version = 4
            }
            var saved: DailyRecord? = null
            repeat(2) {
                val db = Room.databaseBuilder(ctx, ProgressDatabase::class.java, name)
                    .addMigrations(MIGRATION_4_5, MIGRATION_5_6).build()
                try {
                    val dao = db.progress()
                    val state = PilotRepository(sections, dao, content).resume()
                    assertEquals(46, state.uniqueCount)
                    assertEquals(expected, dao.runs(eva.courseVersion))
                    assertEquals(40, state.daily!!.due.size)
                    assertTrue(state.daily!!.schedule.days.isEmpty())
                    assertTrue(dao.attempts(eva.courseVersion).isEmpty())
                    if (saved != null) assertEquals(saved, dao.record())
                    saved = dao.record()
                } finally { db.close() }
            }
        } finally { ctx.deleteDatabase(name) }
    }
}

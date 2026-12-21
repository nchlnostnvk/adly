package de.adly

import java.io.File
import java.time.*
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class DailyTest {
    private fun asset(path: String) = File("src/main/assets/$path").readText()
    private val course = readCourse(asset(COURSE_ASSET)).revised(revisionSource)
    private val sections = course.pilot(asset(PILOT_ASSET))
    private val source = asset(DAILY_ASSET)
    private val content = readDaily(source, course, sections)

    @Test fun phoneticsUsesOnlyMatchingClips() {
        val source = asset(PRONUNCIATION_ASSET)
        assertEquals(File("../docs/qa/grammar_audio/Adly_04R_audio.json").readText(), source)
        val topics = content.withPronunciation(sections, ::asset).topics
        val phonetics = topics.filterValues { it.category == "phonetics" }
        assertEquals(5, phonetics.size)
        assertEquals(phonetics.keys, topics.filterValues { it.pronunciation != null }.keys)
        val clips = phonetics.values.flatMap { topic ->
            val article = topic.pronunciation!!
            assertNull(article.issue)
            assertEquals(topic.examples.map { it.de }, article.examples.values.map { it.textDe })
            assertEquals(2, article.examples.size)
            article.words + article.examples.values
        }
        assertEquals(23, clips.size)
        assertEquals(23, clips.distinctBy { it.controlId }.size)
        assertEquals(22, clips.distinctBy { it.path }.size)
        val numbers = phonetics.getValue("numbers_sound").pronunciation!!
        assertEquals(numbers.words.single { it.textDe == "zehn" }.path, numbers.examples.getValue("zehn").path)
        for (clip in clips) assertTrue(clip.path, File("src/main/assets", clip.path).length() > 44)
    }

    @Test fun brokenPronunciationStaysLocal() {
        val map = asset(PRONUNCIATION_ASSET)
        fun read(source: String) = content.withPronunciation(sections) { source }.topics
        val missing = read(map.replaceFirst("\"ich\"", "\"missing\""))
        assertNotNull(missing.getValue("ich").pronunciation!!.issue)
        val duplicate = read(map.replaceFirst("\"ie_ei\"", "\"ich\""))
        assertTrue(duplicate.getValue("ich").pronunciation!!.words.isEmpty())
        assertNull(duplicate.getValue("length").pronunciation!!.issue)
        val unsafe = read(map.replace("grammar/ich.wav", "../ich.wav"))
            .getValue("ich").pronunciation!!
        assertTrue(unsafe.words.isEmpty())
        assertTrue(unsafe.issue!!.contains("path"))
        assertEquals(2, unsafe.examples.size)
        val wrongClip = read(map.replace("A0.02.03_2.wav", "A0.02.03_1.wav"))
        assertEquals(listOf("Sie", "mein", "klein"), wrongClip.getValue("ie_ei").pronunciation!!.words.map { it.textDe })
        val mismatch = read(map.replace("Ich bin Lea.", "Ich bin Ben.")).getValue("ich").pronunciation!!
        assertEquals(setOf("Ich heiße Ben."), mismatch.examples.keys)
        assertNotNull(mismatch.issue)
        for (bad in listOf(content.withPronunciation(sections) { throw java.io.IOException() },
            content.withPronunciation(sections) { "{" }, content.withPronunciation(sections) { map.replace("04.1", "05.1") })) {
            assertEquals(content.words, bad.words)
            assertEquals(content.links, bad.links)
            assertEquals(content.topics, bad.topics.mapValues { it.value.copy(pronunciation = null) })
            assertNotNull(bad.topics.getValue("ich").pronunciation!!.issue)
        }
    }

    @Test fun coverageAndOriginalIndices() {
        assertEquals(File("../docs/qa/ADLY_04_CONTENT.json").readText(), source)
        assertEquals(46, content.links.size)
        assertEquals(15, content.topics.size)
        assertEquals(20, content.words.size)
        val paths = File("../docs/qa/ADLY_04_AUDIO.csv").readLines().drop(1).map { it.substringAfterLast(',') }
        assertEquals(paths, content.words.values.map { it.audio })
        assertEquals(paths.sorted(), File("src/androidTest/assets/adly04-audio-frames.csv")
            .readLines().drop(1).map { it.substringBefore(',') }.sorted())
        for (section in sections) {
            val lesson = section.first
            for (task in lesson.exercises) when (val data = task.content) {
                is Matching -> repeat(12) { seed ->
                    for (left in data.left.indices.shuffled(Random(seed))) {
                        val word = content.word(lesson, task, left)!!
                        assertEquals(data.left[left], word.text.de)
                        assertEquals(data.right[data.keys[left]], word.text.ru)
                    }
                }
                is Recall -> data.cards.forEachIndexed { index, card ->
                    assertEquals(card, content.word(lesson, task, index)!!.text)
                }
                else -> Unit
            }
        }
        assertEquals("heisse", "HEIẞE".searchable())
        assertTrue(content.topics.getValue("greet").matches("felix"))
        for (bad in listOf(source.replaceFirst("\"hello\"", "\"bye\""),
            source.replaceFirst("\"communication\"", "\"bad\""),
            source.replaceFirst("practice.greet", "practice.intro"),
            source.replaceFirst("A0.01.01", "A0.01.02"))) {
            assertThrows(CourseError::class.java) { readDaily(bad, course, sections) }
        }
    }

    @Test fun allIntervalTransitionsAndLateReviews() {
        assertEquals(listOf(1, 3, 7, 14, 30), content.intervals)
        for (direction in Direction.entries) for (level in 0..4) {
            val card = Card("hello", direction, 7, level)
            for ((grade, expected) in Grade.entries.zip(listOf(0, level, minOf(level + 1, 4), minOf(level + 2, 4)))) {
                val next = card.rate(grade, 15, content.intervals)
                assertEquals(expected, next.level)
                assertEquals(15L + content.intervals[expected], next.due)
                if (grade != Grade.AGAIN) assertEquals(card, card.rate(grade, 6, content.intervals))
            }
        }
    }

    @Test fun errorsHintsAndTwoOtherCompletions() {
        val error = Debt("A0.01.04", null, 2, remaining = 2, error = true)
        val start = Schedule().assign(error).assign(error.copy(remaining = null, hint = true, error = false))
        assertEquals(1, start.debts.size)
        assertEquals(start, start.complete(error.task, false, 1))
        val one = start.complete("05", false, 1)
        assertTrue(one.due(1).isEmpty())
        val two = one.complete("06", true, 1)
        assertTrue(two.due(1).single().debt!!.hint)
        assertEquals(1, two.due(2).size)
        val corrected = two.settle(error.key, 1, true)
        assertTrue(corrected.due(1).isEmpty())
        assertEquals(1, corrected.due(2).size)
        assertTrue(corrected.settle(error.key, 2, true).debts.isEmpty())
        assertEquals(3L, corrected.settle(error.key, 2, false).debts.values.single().due)
    }

    @Test fun independentCardsDedupAndBoundedAgain() {
        val base = Schedule().learn("hello", 2)
        val first = base.cards.values.first()
        val s = base.assign(Debt("match", null, 2, first.key, 0, true))
        assertEquals(2, s.due(2).size)
        val t = Training(s.due(2).take(1), flipped = true)
        val rated = s.copy(training = t, running = true).rate(t.key, Grade.AGAIN, 2, content.intervals)
        assertEquals(rated, rated.rate(t.key, Grade.EASY, 2, content.intervals))
        assertEquals(3, rated.cards.getValue(first.key).due)
        assertEquals(2, rated.cards.values.last().due)
        val extra = rated.training!!.copy(flipped = true)
        assertEquals(2, extra.queue.size)
        for (grade in Grade.entries) {
            val end = rated.copy(training = extra).rate(extra.key, grade, 2, content.intervals)
            assertNull(end.training)
            assertEquals(3, end.cards.getValue(first.key).due)
            assertEquals(setOf(2L), end.days)
        }
    }

    @Test fun midnightZonesDstAndStreak() {
        val zone = ZoneId.of("Europe/Berlin")
        for ((day, hours) in listOf("2026-03-29" to 23L, "2026-10-25" to 25L)) {
            val midnight = LocalDate.parse(day).atStartOfDay(zone)
            assertEquals(hours, Duration.between(midnight, midnight.plusDays(1)).toHours())
            val before = Clock.fixed(midnight.minusMinutes(1).toInstant(), zone)
            val after = Clock.offset(before, Duration.ofMinutes(2))
            assertEquals(before.day() + 1, after.day())
            assertEquals(before.day(), after.withZone(ZoneOffset.UTC).day())
            val card = Card("hello", Direction.DE_RU, after.day())
            assertEquals(midnight.plusDays(1).toLocalDate().toEpochDay(),
                card.rate(Grade.HARD, after.day(), content.intervals).due)
        }
        val days = setOf(1L, 2L, 3L, 5L, 6L)
        assertEquals(Streak(2, 3), streak(days, 7))
        assertEquals(Streak(0, 3), streak(days, 8))
        assertEquals(Streak(1, 3), streak(days, 5))
    }
}

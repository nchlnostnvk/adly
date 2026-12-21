package de.adly

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaPlayer
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class AudioTest {
    @Test fun readEveryPcmStreamToEnd() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val assets = instrumentation.targetContext.assets
        // Independent frame counts from the original 0.3.0 APK. PilotTest checks the paths against the plan.
        val expected = instrumentation.context.assets.open("adly03-audio-frames.csv").bufferedReader().useLines { rows ->
            rows.drop(1).associate { it.substringBefore(',') to it.substringAfter(',').toLong() }
        }
        assertEquals(42, expected.size)
        val words = instrumentation.context.assets.open("adly04-audio-frames.csv").bufferedReader().useLines { rows ->
            rows.drop(1).associate { it.substringBefore(',') to it.substringAfter(',').toLong() }
        }
        assertEquals(20, words.size)
        val city = instrumentation.context.assets.open("adly05-audio-frames.csv").bufferedReader().useLines { rows ->
            rows.drop(1).associate { it.substringBefore(',') to it.substringAfter(',').toLong() }
        }
        assertEquals(123, city.size)
        val full = instrumentation.context.assets.open("adly06-audio-frames.csv").bufferedReader().useLines { rows ->
            rows.drop(1).associate { it.substringBefore(',') to it.substringAfter(',').toLong() }
        }
        assertEquals(257, full.size)
        val all = expected + words + city + full
        assertEquals(words.keys + (city + full).keys.filter { it.startsWith("audio/words/") }, assets.list("audio/words")!!.map { "audio/words/$it" }.toSet())
        val grammar = instrumentation.context.assets.open("adly04r-audio-frames.csv").bufferedReader().useLines { rows ->
            rows.drop(1).associate { it.substringBefore(',') to it.substringAfter(',').toLong() }
        }
        assertEquals(7, grammar.size)
        assertEquals(grammar.keys + (city + full).keys.filter { it.startsWith("audio/grammar/") }, assets.list("audio/grammar")!!.map { "audio/grammar/$it" }.toSet())
        val buffer = ByteBuffer.allocate(64 * 1024)
        val paths = checkNotNull(assets.list("audio")).toList() - setOf("words", "grammar")
        assertEquals(221, paths.size)
        assertEquals(expected.keys + (city + full).keys.filter { it.count { c -> c == '/' } == 1 }, paths.map { "audio/$it" }.toSet())
        assertEquals(449, (all + grammar).size)
        for ((file, frames) in all + grammar) {
            val extractor = MediaExtractor()
            try {
                assets.openFd(file).use { extractor.setDataSource(it) }
                assertEquals(file, 1, extractor.trackCount)
                val format = extractor.getTrackFormat(0)
                assertEquals(file, MediaFormat.MIMETYPE_AUDIO_RAW, format.getString(MediaFormat.KEY_MIME))
                assertEquals(file, 1, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                assertEquals(file, 22050, format.getInteger(MediaFormat.KEY_SAMPLE_RATE))
                extractor.selectTrack(0)
                var bytes = 0L
                var signal = false
                do {
                    buffer.clear()
                    val length = extractor.readSampleData(buffer, 0)
                    assertTrue(file, length > 0 && length % 2 == 0)
                    bytes += length
                    if (!signal) signal = (0 until length).any { buffer.get(it) != 0.toByte() }
                } while (extractor.advance())
                assertEquals(file, -1, extractor.readSampleData(buffer, 0))
                assertTrue(file, signal)
                assertEquals(file, frames * 2, bytes)
                val micros = bytes * 1_000_000L / (2 * 22050)
                // Allow sub-millisecond rounding in Android's reported duration only.
                assertTrue(file, kotlin.math.abs(micros - format.getLong(MediaFormat.KEY_DURATION)) < 1000)
            } finally {
                extractor.release()
            }
        }
    }

    @Test fun decodeAllClipsReplayAndStop() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var audio: LessonAudio
            lateinit var lesson: Lesson
            scenario.onActivity { activity ->
                audio = LessonAudio(activity)
                lesson = testLesson(activity)
            }
            val dialogue = lesson.exercises.first { it.type == "listen" }
            val lines = (dialogue.content as Question).dialogue.indices.map { clip(dialogue.id, it) }
            val phonetics = lesson.exercises.first { it.type == "phonetics" }
            val phrases = (phonetics.content as Phonetics).phrases.indices.map { clip(phonetics.id, it) }
            val paths = lines + phrases
            assertEquals(4, paths.size)
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val sections = testCourse(context).pilot(context.assets.open(PILOT_ASSET)
                .bufferedReader().use { it.readText() })
            val clips = sections.flatMap { it.variants }.flatMap { it.exercises }.flatMap { task ->
                when (val data = task.content) {
                    is Question -> data.dialogue.indices.map { clip(data.audioId ?: task.id, it) }
                    is Writing -> if (data.dictation != null) listOf(clip(task.id, 0)) else emptyList()
                    is Phonetics -> data.phrases.indices.map { clip(task.id, it) }
                    else -> emptyList()
                }
            }.distinct()
            assertEquals(42, clips.size)
            val pathsInRoot = context.assets.list("audio")!!.toList() - setOf("words", "grammar")
            val allClips = pathsInRoot.map { "audio/$it" }
            assertEquals(clips.toSet(), allClips.filter { it.startsWith("audio/A0.") || it.startsWith("audio/A1.01.") }.toSet())
            assertEquals(221, allClips.size)
            val words = context.assets.list("audio/words")!!.map { "audio/words/$it" }
            val pilotWords = words.filterNot { it.substringAfterLast('/').matches(Regex("(a1|a2|b1)_.*")) }
            assertEquals(20, pilotWords.size)
            assertEquals(168, words.size)
            val grammar = context.assets.list("audio/grammar")!!.map { "audio/grammar/$it" }
            assertEquals(60, grammar.size)
            val lengths = (allClips + words + grammar).associateWith { path ->
                val player = MediaPlayer()
                try {
                    context.assets.openFd(path).use { player.setDataSource(it) }
                    player.prepare()
                    assertTrue(player.duration > 500)
                    player.duration
                } finally {
                    player.release()
                }
            }
            fun play(group: List<String>) {
                val duration = group.sumOf { lengths.getValue(it) }
                val start = SystemClock.elapsedRealtime()
                scenario.onActivity {
                    audio.play(group)
                    assertTrue(audio.playing)
                }
                while (audio.playing && SystemClock.elapsedRealtime() - start < duration + 5000) SystemClock.sleep(50)
                assertFalse(audio.playing)
                assertFalse(audio.failed)
                assertTrue(SystemClock.elapsedRealtime() - start >= duration - 400)
            }
            scenario.onActivity { audio.play(lines) }
            SystemClock.sleep(500)
            play(lines)
            phrases.forEach { play(listOf(it)) }
            val scene = clips.filter { it.startsWith("audio/A0.check.nora") }
            play(scene)
            pilotWords.forEach { play(listOf(it)) }
            // Check the retakes in the lesson and dictionary through the app player, too.
            listOf("audio/A1.08.03_1.wav", "audio/A1.11.01_1.wav", "audio/words/a1_throat.wav")
                .forEach { play(listOf(it)) }
            play(listOf("audio/A1.check_0.wav"))
            for (key in listOf("A2.check", "A2.check.garten", "B1.check", "B1.check.werkstatt")) {
                val starts = java.util.concurrent.atomic.AtomicInteger()
                scenario.onActivity { audio.play(listOf(clip(key, 0)), onStart = { starts.incrementAndGet() }) }
                val deadline = SystemClock.elapsedRealtime() + 5000
                while (starts.get() == 0 && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(50)
                scenario.onActivity {
                    assertEquals(1, starts.get())
                    assertTrue(audio.playing)
                    audio.stop()
                }
            }
            // Focus passes to another listener while the first player is active.
            lateinit var other: LessonAudio
            scenario.onActivity { activity ->
                other = LessonAudio(activity)
                audio.play(scene)
            }
            SystemClock.sleep(400)
            scenario.onActivity { other.play(lines) }
            SystemClock.sleep(600)
            scenario.onActivity {
                assertFalse(audio.playing)
                assertTrue(other.playing)
                other.stop()
            }
            scenario.onActivity {
                var failed = false
                audio.play(listOf("audio/missing.wav")) { failed = true }
                assertTrue(failed && audio.failed)
                audio.play(scene)
                audio.play(lines)
                audio.stop()
                assertFalse(audio.playing)
            }
        }
    }
}

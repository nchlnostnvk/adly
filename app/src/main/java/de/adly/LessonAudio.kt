package de.adly

import android.content.Context
import android.media.*
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalContext
import java.io.File

fun clip(taskId: String, index: Int) = "audio/${taskId}_$index.wav"
fun voiceFile(context: Context) = File(context.noBackupFilesDir, "self-check.m4a")

class LessonAudio(private val context: Context) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var focus: AudioFocusRequest? = null
    private var generation = 0
    private var player: MediaPlayer? = null
    var playing by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var selectedClip by mutableStateOf<PronunciationClip?>(null)
        private set

    fun toggle(clip: PronunciationClip) {
        if (playing && selectedClip?.controlId == clip.controlId) {
            stop()
            return
        }
        play(listOf(clip.path), onFailure = { selectedClip = clip })
        if (playing) selectedClip = clip
    }

    fun play(paths: List<String>, onStart: () -> Unit = {}, onFailure: () -> Unit = {}) {
        stop()
        failed = false
        val token = generation
        fun fail() {
            stop()
            failed = true
            onFailure()
        }
        fun start(index: Int) {
            if (token != generation) return
            if (index == paths.size) {
                stop()
                return
            }
            try {
                val media = MediaPlayer()
                player = media
                media.setAudioAttributes(attributes)
                context.assets.openFd(paths[index]).use { media.setDataSource(it) }
                media.setOnErrorListener { source, _, _ ->
                    if (source === player) fail()
                    true
                }
                media.setOnPreparedListener { source ->
                    if (source === player) runCatching {
                        source.start()
                        if (index == 0) onStart()
                    }.onFailure { fail() }
                }
                media.setOnCompletionListener { source ->
                    if (source === player) {
                        source.release()
                        player = null
                        if (index == paths.lastIndex) stop()
                        else handler.postDelayed({ start(index + 1) }, 330)
                    }
                }
                media.prepareAsync()
            } catch (_: Exception) {
                fail()
            }
        }
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes).setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener { if (token == generation && it < 0) stop() }.build()
        if (manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            focus = request
            playing = true
            start(0)
        } else fail()
    }

    fun stop() {
        generation++
        selectedClip = null
        handler.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        focus?.let { manager.abandonAudioFocusRequest(it) }
        focus = null
        playing = false
    }
}

@Composable
fun rememberLessonAudio(): LessonAudio {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val audio = remember(context) { LessonAudio(context) }
    DisposableEffect(owner, audio) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) audio.stop()
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            audio.stop()
        }
    }
    return audio
}

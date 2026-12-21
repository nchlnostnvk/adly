package de.adly

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

sealed interface Screen {
    data object Loading : Screen
    data class Failure(val location: String?, val history: List<Completion> = emptyList()) : Screen
    data class Ready(val pilot: PilotState) : Screen
}

// Reject commands from an earlier screen while allowing queued edits on the same form.
val Session.commandKey: String
    get() = "$missionId-$runId-$taskId-" + when {
        !inExercise -> "home"
        summary -> "summary"
        else -> with(current) { "$attemptId-$formVersion-$result-$revealed-${ratings.size}" }
    }

class LessonViewModel(application: Application) : AndroidViewModel(application) {
    private val mutableScreen = MutableStateFlow<Screen>(Screen.Loading)
    val screen = mutableScreen.asStateFlow()
    private val commands = Channel<Pair<String, Action>>(Channel.UNLIMITED)

    init { load() }

    fun reload() {
        if (screen.value is Screen.Failure) load()
    }

    private fun load() {
        mutableScreen.value = Screen.Loading
        viewModelScope.launch {
            try {
                val repo = withContext(Dispatchers.IO) {
                    voiceFile(getApplication()).delete()
                    val course = readCourse(asset(COURSE_ASSET)).revised(asset(REVISION_ASSET))
                    val catalog = course.catalog(::asset)
                    val app = getApplication<AdlyApplication>()
                    PilotRepository(catalog.sections, app.database.progress(), catalog.practice,
                        catalog.practiceIssue, catalog.game, catalog.issue, app::clock)
                }
                var session = withContext(Dispatchers.IO) { repo.resume() }
                mutableScreen.value = Screen.Ready(session)
                for ((key, action) in commands) {
                    if (session.commandKey != key) continue
                    session = withContext(Dispatchers.IO) { repo.apply(session, action) }
                    mutableScreen.value = Screen.Ready(session)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CourseError) {
                val history = withContext(Dispatchers.IO) {
                    runCatching { getApplication<AdlyApplication>().database.progress().history() }
                        .getOrDefault(emptyList())
                }
                mutableScreen.value = Screen.Failure(e.location, history)
            } catch (_: Exception) {
                mutableScreen.value = Screen.Failure(null)
            }
        }
    }

    private fun asset(path: String) = try {
        getApplication<Application>().assets.open(path).bufferedReader().use { it.readText() }
    } catch (_: IOException) {
        throw CourseError(path)
    }

    fun dispatch(key: String, action: Action) {
        commands.trySend(key to action)
    }
}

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
    data class Failure(val location: String?) : Screen
    data class Ready(val lesson: Lesson, val session: Session) : Screen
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
                    val lesson = readCourse(applicationCourse()).preview()
                    LessonRepository(lesson, getApplication<AdlyApplication>().database.progress())
                }
                var session = withContext(Dispatchers.IO) { repo.resume() }
                mutableScreen.value = Screen.Ready(repo.lesson, session)
                for ((attemptId, action) in commands) {
                    if (session.attemptId != attemptId) continue
                    session = withContext(Dispatchers.IO) { repo.apply(session, action) }
                    mutableScreen.value = Screen.Ready(repo.lesson, session)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CourseError) {
                mutableScreen.value = Screen.Failure(e.location)
            } catch (_: Exception) {
                mutableScreen.value = Screen.Failure(null)
            }
        }
    }

    private fun applicationCourse() = try {
        getApplication<Application>().assets.open(COURSE_ASSET).bufferedReader().use { it.readText() }
    } catch (_: IOException) {
        throw CourseError(COURSE_ASSET)
    }

    fun dispatch(attemptId: String, action: Action) {
        commands.trySend(attemptId to action)
    }
}

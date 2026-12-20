package de.adly

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay

private val ink = Color(0xFF192C32)
private val teal = Color(0xFF006658)
private val mint = Color(0xFFE0F4EB)
private val paper = Color(0xFFFDFAF4)
private val rounded = RoundedCornerShape(18.dp)

class MainActivity : ComponentActivity() {
    private val model by viewModels<LessonViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val screen by model.screen.collectAsStateWithLifecycle()
            MaterialTheme(colorScheme = lightColorScheme(primary = teal, onPrimary = Color.White)) {
                Surface(Modifier.fillMaxSize(), color = paper, contentColor = ink) {
                    Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                        when (val state = screen) {
                            Screen.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                            is Screen.Failure -> Failure(state.location, model::reload)
                            is Screen.Ready -> {
                                val session = state.session
                                val send: (Action) -> Unit = { model.dispatch(session.attemptId, it) }
                                if (session.inExercise) {
                                    BackHandler { send(Action.Back) }
                                    key(session.attemptId, session.correct) {
                                        Exercise(state.lesson, session, send)
                                    }
                                } else {
                                    Today(state.lesson.mission) { send(Action.Open) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Page(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.widthIn(max = 520.dp).fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content
    )
}

@Composable
private fun PrimaryButton(label: Int, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick, Modifier.fillMaxWidth().heightIn(min = 60.dp), enabled = enabled,
        shape = rounded, contentPadding = PaddingValues(16.dp)
    ) {
        Text(stringResource(label), style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Today(mission: Mission, start: () -> Unit) = Page {
    Text(stringResource(R.string.today), Modifier.align(Alignment.Start).semantics { heading() },
        style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    Spacer(Modifier.weight(1f))
    Spacer(Modifier.height(24.dp))
    Image(painterResource(R.drawable.eagle), stringResource(R.string.eagle),
        Modifier.widthIn(max = 248.dp).fillMaxWidth().aspectRatio(212f / 184))
    Spacer(Modifier.height(24.dp))
    Text(mission.id, Modifier.background(mint, RoundedCornerShape(50)).padding(14.dp, 5.dp),
        color = teal, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(12.dp))
    Text(mission.title, style = MaterialTheme.typography.headlineLarge,
        textAlign = TextAlign.Center, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(12.dp))
    Text(mission.goal, Modifier.widthIn(max = 320.dp), textAlign = TextAlign.Center,
        style = MaterialTheme.typography.titleMedium, color = Color(0xFF46595C))
    Spacer(Modifier.weight(1.3f))
    Spacer(Modifier.height(36.dp))
    PrimaryButton(R.string.start, onClick = start)
}

@Composable
private fun Exercise(lesson: Lesson, state: Session, send: (Action) -> Unit) = Page {
    val question = lesson.question
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { send(Action.Back) }) {
            Icon(painterResource(R.drawable.back), stringResource(R.string.back))
        }
        Text(lesson.mission.title, style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() })
    }
    Spacer(Modifier.weight(0.6f))
    Spacer(Modifier.height(24.dp))
    Text(if (state.correct == null) lesson.instruction else stringResource(R.string.your_answer),
        style = MaterialTheme.typography.titleMedium,
        textAlign = TextAlign.Center, color = Color(0xFF46595C))
    Spacer(Modifier.height(24.dp))
    val answer = state.selectedIndex?.let { question.choices[it] }
    val spoken = question.prompt.replace("___", answer ?: stringResource(R.string.blank))
    Text(
        buildAnnotatedString {
            append(question.prompt.substringBefore("___"))
            withStyle(SpanStyle(color = if (state.correct == false) Color(0xFF8F3A0E) else teal)) {
                append(answer ?: "___")
            }
            append(question.prompt.substringAfter("___"))
        },
        Modifier.clearAndSetSemantics { contentDescription = spoken },
        style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center,
        fontWeight = FontWeight.Bold
    )
    Spacer(Modifier.height(36.dp))
    if (state.correct == null) {
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (index in state.optionOrder) {
                Choice(question.choices[index], state.selectedIndex == index) { send(Action.Select(index)) }
            }
        }
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.height(28.dp))
        PrimaryButton(R.string.submit, answer != null) { send(Action.Submit) }
    } else {
        Feedback(state.correct, question)
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.height(28.dp))
        // The retry button may occupy the same position as the preceding submit button.
        val doubleTapTimeout = LocalViewConfiguration.current.doubleTapTimeoutMillis
        var retryEnabled by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            delay(doubleTapTimeout)
            retryEnabled = true
        }
        PrimaryButton(R.string.again, retryEnabled) { send(Action.Retry) }
    }
}

@Composable
private fun Choice(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(rounded)
            .background(if (selected) mint else Color.White)
            .border(if (selected) 2.dp else 1.dp, if (selected) teal else Color(0xFFCED8D4), rounded)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected, onClick = null)
        Spacer(Modifier.width(16.dp))
        Text(text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Feedback(correct: Boolean, question: Cloze) {
    Column(
        Modifier.fillMaxWidth().background(if (correct) mint else Color(0xFFFFE9CF), rounded)
            .padding(20.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(stringResource(if (correct) R.string.correct else R.string.incorrect),
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            color = if (correct) teal else Color(0xFF8F3A0E))
        if (!correct) {
            Text(stringResource(R.string.solution, question.choices[question.correctIndex]),
                fontWeight = FontWeight.Bold)
        }
        Text(question.explanation, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Failure(location: String?, retry: () -> Unit) = Page {
    Text(if (location == null) stringResource(R.string.error_progress)
        else stringResource(R.string.error_course, location))
    Spacer(Modifier.height(24.dp))
    PrimaryButton(R.string.retry, onClick = retry)
}

package de.adly

import android.os.Bundle
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay

val ink = Color(0xFF192C32)
val teal = Color(0xFF006658)
val mint = Color(0xFFE0F4EB)
val warm = Color(0xFFFFE9CF)
val paper = Color(0xFFFDFAF4)
val rounded = RoundedCornerShape(18.dp)
typealias Send = (Action) -> Unit

class MainActivity : ComponentActivity() {
    private val model by viewModels<LessonViewModel>()

    private var lastUp = 0L
    private var lastX = 0f
    private var lastY = 0f
    private var downKey: String? = null
    private var ignoreGesture = false

    // A second tap can land on a different control after navigation (e.g. a self-rating).
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val current = (model.screen.value as? Screen.Ready)?.pilot?.commandKey
            val radius = ViewConfiguration.get(this).scaledDoubleTapSlop
            ignoreGesture = current != downKey && lastUp > 0 &&
                event.eventTime - lastUp in 0..ViewConfiguration.getDoubleTapTimeout().toLong() &&
                kotlin.math.hypot(event.x - lastX, event.y - lastY) <= radius
            if (!ignoreGesture) downKey = current
        }
        if (ignoreGesture) return true
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            lastUp = event.eventTime
            lastX = event.x
            lastY = event.y
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val light = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.DKGRAY)
        enableEdgeToEdge(statusBarStyle = light, navigationBarStyle = light)
        setContent {
            val screen by model.screen.collectAsStateWithLifecycle()
            MaterialTheme(colorScheme = lightColorScheme(primary = teal, onPrimary = Color.White,
                onSurface = ink, surface = paper, secondaryContainer = mint)) {
                Surface(Modifier.fillMaxSize(), color = paper, contentColor = ink) {
                    Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                        when (val state = screen) {
                            Screen.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                            is Screen.Failure -> Failure(state, model::reload)
                            is Screen.Ready -> {
                                val pilot = state.pilot
                                DailyApp(pilot) { model.dispatch(pilot.commandKey, it) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun Page(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.widthIn(max = 520.dp).fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
        content = content
    )
}

@Composable
fun PrimaryButton(label: Int, enabled: Boolean = true, guard: Boolean = false, onClick: () -> Unit) {
    // Don't let the second tap activate a new button in the same position.
    var ready by remember(label) { mutableStateOf(!guard) }
    val timeout = LocalViewConfiguration.current.doubleTapTimeoutMillis
    LaunchedEffect(label) {
        if (!ready) {
            delay(timeout)
            ready = true
        }
    }
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = enabled && ready,
        shape = rounded, contentPadding = PaddingValues(14.dp)) {
        Text(stringResource(label), style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

@Composable
fun Secondary(label: Int, onClick: () -> Unit) {
    OutlinedButton(onClick, Modifier.fillMaxWidth().heightIn(min = 50.dp), shape = rounded) {
        Text(stringResource(label), textAlign = TextAlign.Center)
    }
}

@Composable
fun Title(value: String) {
    Text(value, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall,
        textAlign = TextAlign.Center, fontWeight = FontWeight.Bold)
}

@Composable
fun Panel(color: Color = Color.White, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(color, rounded).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
fun Header(title: String, send: Send) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { send(Action.Back) }) {
            Icon(painterResource(R.drawable.back), stringResource(R.string.back))
        }
        Text(title, style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() })
    }
}

@Composable
fun Today(pilot: PilotState, send: Send, all: () -> Unit) = Page {
    val main = pilot.primary
    val current = main ?: pilot.items.last()
    val lesson = current.lesson
    val mission = lesson.mission
    val state = current.run
    val recent = pilot.items.find { it.id == pilot.recent && !it.continuing }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.today), Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.route_count, pilot.uniqueCount, pilot.total),
            color = teal, fontWeight = FontWeight.Bold)
    }
    Progress(pilot.uniqueCount, pilot.total)
    pilot.daily?.let { Text(stringResource(R.string.streak_days, streak(it.schedule.days, it.day).current), color = teal) }
    Eagle(Modifier.size(112.dp, 94.dp), if (main == null) R.drawable.eagle_success else null)
    if (main == null) {
        Title(stringResource(when (mission.id) {
            "B1.check" -> R.string.course_done
            "A1.check" -> R.string.city_done
            else -> R.string.pilot_done
        }))
        if (mission.id == "B1.check") Text(stringResource(R.string.course_level), textAlign = TextAlign.Center)
        if (mission.id == "A1.check") Text(stringResource(R.string.no_certificate), textAlign = TextAlign.Center)
        Text(stringResource(R.string.repeat_available), textAlign = TextAlign.Center)
    } else {
        Text(if (lesson.checkpoint) stringResource(lesson.checkLabel(), mission.id.substringBefore('.')) else mission.id,
            Modifier.background(mint, RoundedCornerShape(50)).padding(14.dp, 5.dp),
            color = teal, fontWeight = FontWeight.Bold)
        Title(mission.title)
        Text(mission.goal, textAlign = TextAlign.Center, color = Color(0xFF46595C))
        if (state.started) Text(current.positionText(), color = teal, fontWeight = FontWeight.Bold)
        PrimaryButton(when {
            state.started -> R.string.resume
            lesson.checkpoint -> R.string.start_check
            else -> R.string.start
        }, guard = recent != null) { send(Action.Enter(current.id)) }
    }
    pilot.issue?.let { Text(stringResource(R.string.pack_issue, it)) }
    pilot.bonus?.let { GameOffer(it, send) }
    pilot.dailyError?.let { Text(stringResource(R.string.daily_error, it)) }
    pilot.daily?.let { ReviewOffer(it, send, all) }
    if (recent != null) {
        Text(stringResource(R.string.last_completed, recent.lesson.mission.title), color = teal)
        Secondary(R.string.restart) { send(Action.Enter(recent.id)) }
    }
    Text(stringResource(R.string.all_missions), Modifier.align(Alignment.Start).semantics { heading() },
        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        pilot.items.forEachIndexed { index, item ->
            val status = when {
                !item.unlocked -> stringResource(R.string.locked, pilot.items[index - 1].lesson.mission.title)
                item.continuing && item.completed -> stringResource(R.string.repeat_progress, item.positionText())
                item.continuing -> item.positionText()
                item.completed -> stringResource(R.string.repeat_section)
                else -> stringResource(R.string.available)
            }
            val label = if (item.lesson.checkpoint) stringResource(item.lesson.checkLabel(), item.id.substringBefore('.')) else item.id
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp)
                .background(if (item == main) mint else Color.White, rounded)
                .then(if (item.unlocked) Modifier.clickable(role = Role.Button) {
                    send(Action.Enter(item.id))
                } else Modifier.semantics(mergeDescendants = true) { disabled() })
                .padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text((index + 1).toString(), Modifier.padding(end = 14.dp), fontWeight = FontWeight.Bold)
                Column {
                    Text(stringResource(R.string.line, label, item.lesson.mission.title), fontWeight = FontWeight.Bold)
                    Text(status, style = MaterialTheme.typography.bodyMedium,
                        color = if (item.unlocked) teal else Color(0xFF46595C))
                }
            }
        }
    }
}

@Composable
private fun RouteItem.positionText(): String {
    if (run.summary) return stringResource(lesson.summaryLabel(), lesson.mission.id.substringBefore('.'))
    val task = lesson.exercise(run.taskId)
    return stringResource(R.string.line, stringResource(task.label()),
        stringResource(R.string.progress, lesson.position(task.id) + 1, lesson.exercises.size))
}

@Composable
private fun Progress(count: Int, total: Int) {
    LinearProgressIndicator(progress = { count.toFloat() / total },
        modifier = Modifier.fillMaxWidth(), trackColor = Color(0xFFDCE7E1))
}

@Composable
fun Exercise(lesson: Lesson, state: Session, send: Send, daily: DailyState?) {
    val task = lesson.exercise(state.taskId)
    val index = lesson.position(task.id)
    val step = state.current
    val training = daily?.training
    key(state.commandKey) {
        val audio = rememberLessonAudio()
        Page {
            if (training == null) {
                Header(stringResource(R.string.progress, index + 1, lesson.exercises.size), send)
                Progress(state.finishedCount, lesson.exercises.size)
            } else {
                Header(stringResource(R.string.training, training.index + 1, training.queue.size), send)
                ReviewReason(training.item, task)
                if (lesson.checkpoint) Text(lesson.mission.title, color = teal)
            }
            when {
                step.result -> Result(task, step, audio, lesson.checkpoint && step.done && training == null &&
                    lesson.exercises.filter { it.type == "listen" }.all { state.steps[it.id]?.done == true })
                task.content is Question -> Choices(task, task.content, step, audio, send, state.plays, lesson.sceneLimit)
                task.content is Correction -> CorrectionForm(task.content, step, send)
                task.content is Matching -> Pairs(task, task.content, step, send)
                task.content is Phonetics -> Sounds(task, task.content, step, audio, send)
                task.content is Recall -> RecallCard(task.content, step, send)
                task.content is ReplyTiles -> {
                    if (state.legacySteps != null && step.errors == 0) Text(stringResource(R.string.updated))
                    ReplyForm(task.content, step, send, task.instruction.takeIf { task.type == "order" })
                }
                task.content is Writing -> WritingForm(task.id, task.content, step, audio, send, training != null)
            }
            val mismatch = step.pairs.lastOrNull()?.takeUnless { it.correct }
            if (daily != null && (step.wrong || mismatch != null)) {
                val rule = mismatch?.let { daily.content.word(lesson, task, it.left)?.rule }
                    ?: daily.content.links.getValue(task.id).topics.first()
                Secondary(R.string.study_rule) { send(DailyAction.Rule(rule)) }
            }
            if (step.result) {
                val last = lesson.exercises.drop(index + 1).all { state.steps[it.id]?.done == true }
                val boundary = step.done && !last && (index + 1) % lesson.blockSize == 0
                Spacer(Modifier.weight(1f))
                if (boundary) Text(stringResource(R.string.break_point), textAlign = TextAlign.Center)
                val label = when {
                    step.wrong && (task.content is ReplyTiles || task.content is Correction) -> R.string.edit_reply
                    step.wrong -> R.string.again
                    training != null -> R.string.complete_review
                    last -> R.string.to_results
                    else -> R.string.next
                }
                PrimaryButton(label, guard = true) { send(if (step.wrong) Action.Retry else Action.Next) }
                if (training != null && step.wrong) Secondary(R.string.later_review) { send(DailyAction.SkipWrong) }
                if (step.done && training == null && (!lesson.checkpoint || boundary) &&
                    daily != null && daily.due.any { it.debt?.remaining == 0 }) {
                    val due = daily.due.first { it.debt?.remaining == 0 }
                    if (daily.schedule.training == null) Secondary(R.string.review_error) {
                        send(DailyAction.Start(listOf(due.key)))
                    } else Secondary(R.string.continue_training) { send(DailyAction.Resume) }
                }
                if (boundary) Secondary(R.string.go_home) { send(Action.Back) }
            }
        }
    }
}

@Composable
fun Announcement(value: String) {
    val focus = remember { FocusRequester() }
    Text(value, Modifier.focusRequester(focus).focusable().semantics {
        heading()
        liveRegion = LiveRegionMode.Polite
    }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable
private fun Failure(state: Screen.Failure, retry: () -> Unit) = Page {
    val location = state.location
    Text(if (location == null) stringResource(R.string.error_progress)
        else stringResource(R.string.error_course, location))
    PrimaryButton(R.string.retry, onClick = retry)
    if (state.history.isNotEmpty()) Panel {
        Text(stringResource(R.string.history), fontWeight = FontWeight.Bold)
        state.history.forEach {
            Text(stringResource(R.string.history_item, it.missionId, it.courseVersion,
                it.revision.orEmpty(), java.text.DateFormat.getDateInstance().format(java.util.Date(it.completedAt))))
        }
    }
}

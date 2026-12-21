package de.adly

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
fun DailyApp(pilot: PilotState, send: Send) {
    val daily = pilot.daily
    val currentSend by rememberUpdatedState(send)
    LifecycleResumeEffect(Unit) {
        currentSend(DailyAction.Refresh)
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000 - System.currentTimeMillis() % 60_000)
            currentSend(DailyAction.Refresh)
        }
    }
    val holder = rememberSaveableStateHolder()
    val active = pilot.active
    val training = daily?.training
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var all by rememberSaveable { mutableStateOf(false) }
    val bonus = pilot.bonus?.takeIf { it.progress.active }
    if (active != null || training != null || daily?.topic != null || bonus != null)
        BackHandler { send(Action.Back) }
    when {
        bonus != null -> GamePage(bonus, send)
        daily?.topic != null -> Article(daily.topic, daily.mini, send)
        training != null -> key(training.key) {
            val session = training.session
            if (session != null) Exercise(checkNotNull(daily.lesson), session, send, daily)
            else Flashcard(daily, training, send)
        }
        active != null -> {
            val session = active.run
            if (session.summary) Summary(active.lesson, session, send)
            else key(session.runId, session.current.attemptId) {
                Exercise(active.lesson, session, send, daily)
            }
        }
        daily == null -> Today(pilot, send) {}
        else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            BackHandler(all || tab != 0) { all = false; tab = 0 }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                holder.SaveableStateProvider(if (all) 4 else tab) {
                    when {
                        all -> Reviews(daily, send) { all = false }
                        tab == 1 -> Words(daily, send)
                        tab == 2 -> Grammar(daily.content, send)
                        tab == 3 -> Statistics(pilot, daily)
                        else -> Today(pilot, send) { all = true }
                    }
                }
            }
            Tabs(tab) { tab = it; all = false }
        }
    }
}

@Composable
private fun Tabs(active: Int, change: (Int) -> Unit) {
    val labels = listOf(R.string.today, R.string.words, R.string.grammar, R.string.statistics)
    BoxWithConstraints(Modifier.widthIn(max = 560.dp).fillMaxWidth().background(Color.White)) {
        val columns = if (maxWidth.value / LocalDensity.current.fontScale < 346) 2 else 4
        Column(Modifier.padding(4.dp)) {
            labels.indices.chunked(columns).forEach { group ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    group.forEach { index ->
                        val selected = index == active
                        Box(Modifier.weight(if (index == 2 && columns == 4) 1.28f else 1f)
                            .heightIn(min = 50.dp).clip(rounded).background(if (selected) mint else Color.White)
                            .selectable(selected, role = Role.Tab) { change(index) },
                            contentAlignment = Alignment.Center) {
                            Text(stringResource(labels[index]), style = MaterialTheme.typography.labelLarge,
                                color = if (selected) teal else ink,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ReviewOffer(daily: DailyState, send: Send, all: () -> Unit) {
    val due = daily.due
    val training = daily.schedule.training
    Panel(mint) {
        Text(stringResource(R.string.due_today, due.size), color = teal, fontWeight = FontWeight.Bold)
        if (training != null) {
            Text(stringResource(R.string.training, training.index + 1, training.queue.size))
            Secondary(R.string.continue_training) { send(DailyAction.Resume) }
        } else if (due.isNotEmpty()) {
            val first = due.take(3)
            OutlinedButton({ send(DailyAction.Start(first.map { it.key })) },
                Modifier.fillMaxWidth().heightIn(min = 50.dp), shape = rounded) {
                Text(stringResource(R.string.short_review, first.size))
            }
        } else {
            val count = daily.schedule.due(daily.day + 1).size
            Text(if (count > 0) stringResource(R.string.tomorrow, count) else stringResource(R.string.empty_review))
        }
        TextButton(all, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.all_reviews)) }
    }
}

@Composable
private fun Reviews(daily: DailyState, send: Send, back: () -> Unit) = Page {
    Header(stringResource(R.string.all_reviews)) { back() }
    val due = daily.due
    val paused = daily.schedule.training != null
    if (paused) PrimaryButton(R.string.continue_training) { send(DailyAction.Resume) }
    else if (due.isNotEmpty()) PrimaryButton(R.string.train) { send(DailyAction.Start(due.map { it.key })) }
    Text(stringResource(R.string.due_today, due.size), color = teal)
    if (due.isEmpty()) Text(stringResource(R.string.empty_review))
    for (item in due) {
        val card = item.card
        val title = if (card == null) item.debt!!.task else {
            val word = daily.content.words.getValue(card.word)
            if (card.direction == Direction.DE_RU) word.text.de else word.text.ru
        }
        Panel {
            Text(title, fontWeight = FontWeight.Bold)
            if (item.debt?.variant != null) {
                val section = daily.content.scenes[item.debt.variant to item.debt.task.substringBeforeLast('.')]
                if (section != null) Text(section, color = teal)
            }
            ReviewReason(item, null)
            if (!paused) TextButton({ send(DailyAction.Start(listOf(item.key))) }) {
                Text(stringResource(R.string.train))
            }
        }
    }
    val tomorrow = daily.schedule.due(daily.day + 1).filterNot { it in due }
    if (tomorrow.isNotEmpty()) {
        Title(stringResource(R.string.tomorrow, tomorrow.size))
        tomorrow.mapNotNull { it.debt }.forEach { Text(it.task, color = teal) }
    }
}

@Composable
fun ReviewReason(review: Review, task: Exercise?) {
    val debt = review.debt
    val reasons = buildList {
        if (debt?.error == true) add(stringResource(R.string.after_error))
        if (debt?.hint == true) add(stringResource(R.string.after_support))
        if (debt?.self == true) add(stringResource(R.string.after_self))
        review.card?.let { add(stringResource(it.direction.label())) }
    }
    if (reasons.isNotEmpty()) Text(reasons.joinToString(" · "), color = teal)
    (task?.content as? Writing)?.checks?.filter { it.key in debt?.checks.orEmpty() }
        ?.forEach { Text(it.question, fontWeight = FontWeight.Medium) }
}

private fun Direction.label() = if (this == Direction.DE_RU) R.string.direction_de else R.string.direction_ru

@Composable
private fun Search(label: Int, query: String, onChange: (String) -> Unit) {
    OutlinedTextField(query, onChange, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(stringResource(label)) }, shape = rounded)
}

@Composable
private fun Filter(options: List<String>, index: Int, select: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ open = true }, Modifier.heightIn(min = 48.dp), shape = rounded) {
            Text(options[index] + "  ▾")
        }
        DropdownMenu(open, { open = false }) {
            options.forEachIndexed { i, label ->
                DropdownMenuItem({ Text(label) }, { select(i); open = false })
            }
        }
    }
}

@Composable
private fun Words(daily: DailyState, send: Send) = Page {
    val cards = daily.schedule.cards.values
    val words = daily.content.words.values.filter { w -> cards.any { it.word == w.id } }
    Title(stringResource(R.string.words))
    Text(stringResource(R.string.words_count, words.size, daily.content.words.size), color = teal)
    if (words.isEmpty()) {
        Eagle(Modifier.size(118.dp), null)
        Text(stringResource(R.string.empty_words), textAlign = TextAlign.Center)
        return@Page
    }
    var query by rememberSaveable { mutableStateOf("") }
    var module by rememberSaveable { mutableIntStateOf(0) }
    var direction by rememberSaveable { mutableIntStateOf(0) }
    val modules = listOf(stringResource(R.string.all_missions)) + words.map { it.module }.distinct()
    Search(R.string.search_words, query) { query = it }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Filter(modules, module) { module = it }
        Filter(Direction.entries.map { stringResource(it.label()) }, direction) { direction = it }
    }
    val shown = words.filter { (module == 0 || it.module == modules[module]) &&
        (query.searchable() in it.text.de.searchable() || query.searchable() in it.text.ru.searchable()) }
    val training = cards.filter { c -> c.direction.ordinal == direction && shown.any { it.id == c.word } }
    if (daily.schedule.training != null) PrimaryButton(R.string.continue_training) { send(DailyAction.Resume) }
    else if (shown.isNotEmpty()) PrimaryButton(R.string.cards_start) {
        send(DailyAction.Start(training.sortedBy { it.due }.map { it.key }))
    }
    if (shown.isEmpty()) Text(stringResource(R.string.no_results))
    val audio = rememberLessonAudio()
    for (word in shown) Panel {
        Text(word.module, color = teal, style = MaterialTheme.typography.labelLarge)
        Text(word.text.de, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(word.text.ru)
        HorizontalDivider()
        Example(word.example)
        WordSound(audio, word)
        val card = training.single { it.word == word.id }
        val debt = daily.schedule.debts[card.key]
        val due = when {
            debt == null -> card.due
            debt.ready(daily.day) -> daily.day
            else -> minOf(card.due, debt.due)
        }
        Text(stringResource(R.string.next_date, date(due)), color = teal)
    }
}

@Composable
private fun Example(value: Expression) {
    Text(value.de, fontWeight = FontWeight.Medium)
    Text(value.ru, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun WordSound(audio: LessonAudio, word: Word) {
    TextButton({ audio.play(listOf(word.audio)) }, Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(R.string.word_audio))
    }
    if (audio.failed) Text(stringResource(R.string.sound_unavailable))
}

@Composable
fun Flashcard(daily: DailyState, training: Training, send: Send) = Page {
    Header(stringResource(R.string.training, training.index + 1, training.queue.size), send)
    val card = checkNotNull(training.item.card)
    val word = daily.content.words.getValue(card.word)
    val de = card.direction == Direction.DE_RU
    ReviewReason(training.item, null)
    Text(stringResource(if (de) R.string.think_ru else R.string.think_de))
    Panel(mint) {
        Text(if (de) word.text.de else word.text.ru, style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold)
        if (training.flipped) Text(if (de) word.text.ru else word.text.de, style = MaterialTheme.typography.titleLarge)
    }
    if (!training.flipped) {
        Eagle(Modifier.size(116.dp), null)
        PrimaryButton(R.string.show_answer, guard = true) { send(Action.Reveal) }
    } else {
        val audio = rememberLessonAudio()
        Panel {
            Example(word.example)
            WordSound(audio, word)
        }
        Text(stringResource(R.string.rate_card), fontWeight = FontWeight.Bold)
        val labels = listOf(R.string.grade_again, R.string.grade_hard, R.string.grade_good, R.string.grade_easy)
        Grade.entries.chunked(2).forEach { group ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                group.forEach { grade ->
                    Box(Modifier.weight(1f)) {
                        Secondary(labels[grade.ordinal]) { send(DailyAction.Rate(grade)) }
                    }
                }
            }
        }
        Text(stringResource(R.string.grade_help), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Grammar(content: DailyContent, send: Send) = Page {
    Title(stringResource(R.string.grammar))
    var query by rememberSaveable { mutableStateOf("") }
    var level by rememberSaveable { mutableIntStateOf(0) }
    var group by rememberSaveable { mutableIntStateOf(0) }
    val topics = content.topics.values
    val levels = listOf(stringResource(R.string.all_levels)) + topics.map { it.level }.distinct()
    val categories = listOf("", "grammar", "communication", "phonetics")
    val names = listOf(R.string.all_categories, R.string.grammar, R.string.communication,
        R.string.phonetic_topics).map { stringResource(it) }
    Search(R.string.search_topics, query) { query = it }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Filter(levels, level) { level = it }
        Filter(names, group) { group = it }
    }
    val results = topics.filter { it.matches(query) && (level == 0 || it.level == levels[level]) &&
        (group == 0 || categories[group] == it.category) }
    if (results.isEmpty()) Text(stringResource(R.string.no_results))
    results.forEach { topic ->
        Column(Modifier.fillMaxWidth().clip(rounded).background(Color.White)
            .clickable(role = Role.Button) { send(DailyAction.Rule(topic.id)) }.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.line, topic.module, names[categories.indexOf(topic.category)]),
                style = MaterialTheme.typography.labelLarge, color = teal)
            Text(topic.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun Article(topic: Topic, mini: Step?, send: Send) = key(topic.id) {
    val pages = rememberSaveableStateHolder()
    if (mini == null) pages.SaveableStateProvider("article") { ArticlePage(topic, null, send) }
    else key(mini.result) { ArticlePage(topic, mini, send) }
}

@Composable
private fun ArticlePage(topic: Topic, mini: Step?, send: Send) {
    Page {
        Header(topic.title, send)
        when {
            mini == null -> {
                if (topic.pronunciation != null) Pronunciation(topic, topic.pronunciation)
                else {
                    Panel(mint) { Text(topic.body, style = MaterialTheme.typography.bodyLarge) }
                    topic.examples.forEach { Panel { Example(it) } }
                }
                PrimaryButton(R.string.train) { send(DailyAction.Practice) }
            }
            else -> {
                val audio = rememberLessonAudio()
                val task = Exercise(topic.practiceId, "practice", "key", "", topic.question)
                if (mini.result) {
                    Result(task, mini, audio, false)
                    PrimaryButton(R.string.back_article, guard = true) { send(Action.Next) }
                } else Choices(task, topic.question, mini, audio, send)
            }
        }
    }
}

private fun date(day: Long) = LocalDate.ofEpochDay(day).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))

@Composable
private fun Metric(label: Int, count: Int, total: Int) {
    val value = if (total == 0) stringResource(R.string.empty_stats)
        else stringResource(R.string.route_count, count, total)
    Text(stringResource(R.string.line, stringResource(label), value))
}

@Composable
private fun Statistics(pilot: PilotState, daily: DailyState) = Page {
    Title(stringResource(R.string.statistics))
    val stats = daily.stats
    val days = daily.schedule.days
    val streak = streak(days, daily.day)
    Panel(mint) {
        Text(stringResource(R.string.streak_days, streak.current), fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.best_days, streak.best))
        if (days.isEmpty()) Text(stringResource(R.string.day_help))
    }
    Calendar(days, daily.day)
    val tasks = pilot.items.flatMap { it.lesson.exercises }
    val missions = pilot.items.filterNot { it.lesson.checkpoint }
    Panel {
        Metric(R.string.missions_done, missions.count { it.completed }, missions.size)
        Metric(R.string.checks_total, pilot.items.count { it.lesson.checkpoint && it.completed }, pilot.items.size - missions.size)
        Metric(R.string.steps_done, pilot.uniqueCount, pilot.total)
        if (pilot.primary == null && pilot.items.last().id == "B1.check") {
            Text(stringResource(R.string.course_done), fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.course_level))
        }
        Metric(R.string.supported, stats.supported, stats.finished)
        Metric(R.string.fixed_errors, stats.first.count { it.corrected }, stats.first.count { it.error })
        Metric(R.string.due_cards, daily.due.count { it.card != null }, daily.schedule.cards.size)
    }
    Panel {
        Text(stringResource(R.string.first_try), color = teal, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.first_help), style = MaterialTheme.typography.bodyMedium)
        listOf(R.string.all_keys to "", R.string.skill_listen to "listening", R.string.skill_read to "reading",
            R.string.skill_dialogue to "dialogue").forEach { (label, skill) ->
            val answers = stats.first.filter { skill.isEmpty() || it.skill == skill }
            Metric(label, answers.count { it.passed }, answers.size)
        }
    }
    Panel {
        Metric(R.string.skill_practice, stats.self, tasks.count { it.grading == "self" })
        Metric(R.string.skill_write, stats.written, tasks.count { it.grading == "writing" })
        HorizontalDivider()
        Text(stringResource(R.string.activity_totals), color = teal, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.card_total, stats.cards))
        Text(stringResource(R.string.task_total, stats.reviews))
        Text(stringResource(R.string.rule_total, stats.mini))
    }
}

@Composable
private fun Calendar(days: Set<Long>, today: Long) = Panel {
    var offset by rememberSaveable { mutableLongStateOf(0) }
    val month = LocalDate.ofEpochDay(today).withDayOfMonth(1).plusMonths(offset)
    val locale = Locale.forLanguageTag("ru")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ offset-- }) {
            Icon(androidx.compose.ui.res.painterResource(R.drawable.back), stringResource(R.string.previous_month))
        }
        Text(month.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale)), Modifier.weight(1f),
            textAlign = TextAlign.Center, fontWeight = FontWeight.Bold)
        IconButton({ offset++ }) {
            Icon(androidx.compose.ui.res.painterResource(R.drawable.back), stringResource(R.string.next_month),
                Modifier.graphicsLayer(rotationZ = 180f))
        }
    }
    val first = month.dayOfWeek.value - 1
    val large = LocalDensity.current.fontScale > 1.4
    if (large) {
        val dates = days.sorted().filter { LocalDate.ofEpochDay(it).withDayOfMonth(1) == month }
        if (dates.isEmpty()) Text(stringResource(R.string.empty_stats))
        dates.forEach { Text(stringResource(R.string.line, date(it), stringResource(R.string.day_done))) }
    } else {
        Row {
            java.time.DayOfWeek.values().forEach {
                Text(it.getDisplayName(java.time.format.TextStyle.SHORT, locale), Modifier.weight(1f),
                    textAlign = TextAlign.Center, color = teal)
            }
        }
        for (week in 0..(first + month.lengthOfMonth() - 1) / 7) Row {
            for (i in 0..6) {
                val n = week * 7 + i - first + 1
                val day = month.plusDays(n - 1L).toEpochDay()
                val done = day in days
                val description = date(day) + if (done) " · " + stringResource(R.string.day_done) else ""
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    if (n in 1..month.lengthOfMonth()) Text(n.toString(),
                        Modifier.background(if (done) teal else if (day == today) mint else Color.White, rounded)
                            .clearAndSetSemantics { contentDescription = description }.padding(4.dp),
                        color = if (done) Color.White else ink, textDecoration = if (done)
                            androidx.compose.ui.text.style.TextDecoration.Underline else null)
                }
            }
        }
    }
}

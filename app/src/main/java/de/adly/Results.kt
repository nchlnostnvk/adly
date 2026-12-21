package de.adly

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun Eagle(modifier: Modifier, reaction: Int?) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Image(painterResource(R.drawable.eagle), if (reaction == null) stringResource(R.string.eagle) else null,
            Modifier.fillMaxSize().rotate(when (reaction) {
                R.drawable.eagle_support -> 10f
                R.drawable.eagle_success -> -9f
                else -> 0f
            }))
        if (reaction != null) Image(painterResource(reaction), null, Modifier.fillMaxSize())
    }
}

@Composable
fun Result(task: Exercise, step: Step, audio: LessonAudio, pairDone: Boolean) {
    val practice = step.wrong || false in step.ratings
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Eagle(Modifier.size(88.dp), if (practice) R.drawable.eagle_support else R.drawable.eagle_success)
        Announcement(stringResource(when {
            step.wrong -> R.string.incorrect
            task.grading == "self" -> R.string.self_check
            else -> R.string.correct
        }))
    }
    Panel(if (practice) warm else mint) {
        when (val data = task.content) {
            is Question -> ChoiceFeedback(task, data, step)
            is Correction -> {
                val range = checkNotNull(step.fragment)
                Text(data.draft)
                Title(data.draft.replaceRange(range.start, range.end, data.choices[checkNotNull(step.selected)]))
                Text(when {
                    !data.located(range) -> stringResource(R.string.wrong_place)
                    step.wrong -> stringResource(R.string.wrong_replacement)
                    else -> data.explanation
                })
            }
            is Matching -> step.solved.forEach {
                Text(stringResource(R.string.line, data.left[it.left], data.right[it.right]))
            }
            is Phonetics -> Text(stringResource(if (step.ratings.single()) R.string.yes else R.string.practice))
            is Recall -> data.cards.forEachIndexed { index, card ->
                Text(stringResource(R.string.line, card.de,
                    stringResource(if (step.ratings[index]) R.string.remembered else R.string.repeat_card)))
            }
            is ReplyTiles -> {
                if (task.type == "order") {
                    Text(data.prompt)
                    step.sequence.forEachIndexed { i, index ->
                        Text(stringResource(R.string.numbered_step, i + 1, data.tiles[index]))
                    }
                } else Title((listOfNotNull(data.prefix) + step.sequence.map { data.tiles[it] }).joinToString(" "))
                Text(when {
                    !step.wrong -> data.explanation
                    data.prefix != null && data.orders.none { it.first() == step.sequence.first() } ->
                        stringResource(R.string.verb_second, data.prefix, data.tiles[data.orders.first().first()])
                    else -> data.reason(step.sequence)
                })
            }
            is Writing -> Text(step.draft)
        }
        if (step.supported) Text(stringResource(if (task.type == "listen" || task.type == "phonetics")
            R.string.support else R.string.supported), color = teal)
    }
    val question = task.content as? Question
    if (question != null && question.dialogue.isNotEmpty() && (question.audioId == null || pairDone)) {
        Dialogue(question.dialogue)
        if (question.audioId == null) Secondary(R.string.replay) {
            audio.play(question.dialogue.indices.map { clip(task.id, it) })
        }
        if (audio.failed) Text(stringResource(R.string.sound_unavailable))
    }
}

@Composable
private fun ChoiceFeedback(task: Exercise, data: Question, step: Step) {
    val selected = data.choices[checkNotNull(step.selected)]
    val correct = data.choices[data.correctIndex]
    val cloze = task.type == "cloze"
    fun phrase(answer: String) = if (cloze) data.prompt.replace("___", answer) else answer
    Title(phrase(correct))
    if (step.wrong) Text(stringResource(R.string.your_answer, phrase(selected)))
    if (step.wrong && task.type == "decide") {
        val reason = when (task.id) {
            "A1.04.05" -> if (step.selected == 0) R.string.too_expensive else R.string.too_light
            "A1.05.05" -> if (step.selected == 0) R.string.wrong_friday else R.string.too_late
            "A1.11.05" -> if (step.selected == 1) R.string.too_early else R.string.wrong_wednesday
            "A2.03.05" -> if (step.selected == 0) R.string.viewing_time else R.string.unfurnished
            "A2.06.05" -> if (step.selected == 0) R.string.jacket_size else R.string.jacket_color
            "A2.09.05" -> if (step.selected == 0) R.string.shift_start else R.string.shift_day
            "A2.14.05" -> if (step.selected == 0) R.string.group_early else R.string.group_late
            "B1.04.05" -> if (step.selected == 0) R.string.transfer else R.string.departure
            "B1.15.05" -> if (step.selected == 0) R.string.hall_time else R.string.hall_capacity
            else -> null
        }
        Text(if (reason == null) data.explanation else stringResource(reason))
    } else if (cloze) {
        if (step.wrong) Text(when (selected) {
            "bist" -> stringResource(R.string.bist)
            "ist" -> stringResource(R.string.ist)
            else -> data.explanation
        }, style = MaterialTheme.typography.titleMedium)
        var details by remember { mutableStateOf(false) }
        TextButton({ details = !details }) {
            Text(stringResource(if (details) R.string.hide else R.string.details))
        }
        if (details) Text(data.explanation)
    } else if (data.explanation.isNotBlank()) Text(data.explanation)
    else Text(stringResource(when (task.id) {
        "A1.check.1" -> R.string.club_time
        "A1.check.2" -> R.string.club_room
        "A1.check.3" -> R.string.club_date
        "A1.check.4" -> R.string.club_phone
        "A0.check.1" -> R.string.check_name
        "A0.check.2" -> R.string.check_code
        "A0.check.3" -> R.string.check_surname
        else -> R.string.check_drink
    }))
}

fun Lesson.checkLabel() = R.string.check_level
fun Lesson.summaryLabel() = when {
    checkpoint -> R.string.summary_level
    else -> R.string.summary
}

fun Exercise.label() = when (type) {
    "listen" -> when (id) {
        "A1.check.1" -> R.string.listen_time
        "A1.check.2" -> R.string.listen_room
        "A0.check.1" -> R.string.listen_name
        "A0.check.2" -> R.string.listen_code
        "A2.check.1", "B1.check.1" -> R.string.listen_first
        "A2.check.2", "B1.check.2" -> R.string.listen_second
        else -> R.string.listening
    }
    "edit" -> R.string.find_error
    "build" -> R.string.build
    "order" -> R.string.order
    "decide" -> R.string.decide
    "read" -> when (id) {
        "A1.check.3" -> R.string.read_date
        "A1.check.4" -> R.string.read_phone
        "A0.check.3" -> R.string.read_name
        "A0.check.4" -> R.string.read_drink
        "A2.check.3", "B1.check.3" -> R.string.read_first
        else -> R.string.read_second
    }
    "match" -> R.string.matching
    "cloze" -> R.string.cloze
    "chat" -> if (id == "A0.01.05") R.string.chat else R.string.choose_reply
    "phonetics" -> R.string.sounds
    "recall" -> R.string.recall
    "reply_tiles" -> if (id == "A0.01.07") R.string.reply else R.string.reply_tiles
    "write" -> if ((content as Writing).dictation == null) R.string.writing else R.string.dictation
    else -> throw CourseError("$id · type")
}

@Composable
fun Summary(lesson: Lesson, state: Session, send: Send) = Page {
    Header(stringResource(lesson.summaryLabel(), lesson.mission.id.substringBefore('.')), send)
    Title(lesson.mission.title)
    val review = lesson.exercises.filter { state.steps.getValue(it.id).needsPractice }
    Panel(mint) {
        Text(stringResource(R.string.key_results), fontWeight = FontWeight.Bold)
        lesson.exercises.filter { it.grading == "key" }.forEach { task ->
            val step = state.steps.getValue(task.id)
            val status = mutableListOf<String>()
            if (step.supported) status += stringResource(if (task.type == "listen") R.string.text_support else R.string.supported)
            if (task.type == "listen" && lesson.checkpoint && !step.supported && step.heard == false)
                status += stringResource(R.string.no_audio)
            if (step.errors > 0) status += stringResource(R.string.corrected)
            else if (status.isEmpty()) status += stringResource(R.string.independent)
            else status += stringResource(R.string.first_correct)
            Text(stringResource(R.string.line, stringResource(task.label()), status.joinToString(" · ")))
        }
    }
    if (lesson.exercises.any { it.grading == "self" }) Panel {
        Text(stringResource(R.string.self_results), fontWeight = FontWeight.Bold)
        lesson.exercises.forEach { task ->
            val step = state.steps.getValue(task.id)
            when (val data = task.content) {
                is Phonetics -> {
                    Text(stringResource(R.string.sounds))
                    if (data.question != null) Text(data.question)
                    Text(stringResource(when {
                        !step.ratings.single() -> R.string.practice
                        data.question != null -> R.string.yes
                        else -> R.string.said_both
                    }))
                    if (step.supported) Text(stringResource(R.string.text_support))
                }
                is Recall -> Text(stringResource(R.string.recalled, step.ratings.count { it }, data.cards.size))
                else -> Unit
            }
        }
    }
    lesson.exercises.forEach { task ->
        val data = task.content as? Writing ?: return@forEach
        val marks = state.steps.getValue(task.id).checks
        Panel {
            Text(stringResource(R.string.writing), fontWeight = FontWeight.Bold)
            if (state.steps.getValue(task.id).supported) Text(stringResource(R.string.text_support), color = teal)
            data.checks.forEach { check ->
                val mark = marks.getValue(check.key)
                Text(stringResource(R.string.line, check.question, stringResource(mark.label())))
                if (mark != Mark.YES) Text(check.tip, color = teal)
            }
            if (task.id == "A0.01.08" && marks.values.all { it == Mark.YES }) Text(stringResource(R.string.both_yes), color = teal)
        }
    }
    if (review.isNotEmpty()) {
        Panel(warm) {
            Text(stringResource(R.string.recommended), fontWeight = FontWeight.Bold)
            review.forEach { task ->
                val data = task.content
                val step = state.steps.getValue(task.id)
                val items = when (data) {
                    is Recall -> data.cards.filterIndexed { i, _ -> !step.ratings[i] }.map { it.de }
                    is Matching -> step.pairs.filterNot { it.correct }.map { data.left[it.left] }.distinct()
                    else -> emptyList()
                }
                val name = stringResource(task.label())
                Text(if (items.isEmpty()) name else stringResource(R.string.line, name, items.joinToString(", ")))
            }
        }
    }
    if (lesson.mission.id == "B1.check") Text(stringResource(R.string.course_level))
    if (lesson.mission.id == "A1.check") Text(stringResource(R.string.no_certificate))
    PrimaryButton(if (lesson.checkpoint) R.string.finish_check else R.string.finish, guard = true) { send(Action.Finish) }
}

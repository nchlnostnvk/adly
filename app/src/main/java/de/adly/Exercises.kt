package de.adly

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first

@Composable
fun Dialogue(lines: List<Line>) = Panel {
    lines.forEach { Text(stringResource(R.string.line, it.speaker, it.text)) }
}

@Composable
private fun Listening(paths: List<String>, step: Step, audio: LessonAudio, send: Send,
    plays: Int? = null, limit: Int = SCENE_LIMIT, label: Int? = null,
    transcript: @Composable () -> Unit) {
    var played by remember { mutableStateOf(false) }
    if (plays != null) Text(stringResource(R.string.remaining, limit - plays, limit),
        color = teal, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    if (plays == null || plays < limit || audio.playing) {
        OutlinedButton({
            if (!audio.playing) {
                var charged = false
                audio.play(paths, onStart = {
                    played = true
                    if (plays != null) {
                        charged = true
                        send(Action.Playback(plays))
                    }
                }) {
                    if (charged && plays != null) send(Action.Playback(plays + 1, refund = true))
                    send(Action.Hint)
                }
            }
        }, Modifier.fillMaxWidth().heightIn(min = 50.dp), enabled = !audio.playing, shape = rounded) {
            Text(stringResource(when {
                audio.playing -> R.string.playing
                played || (plays ?: 0) > 0 -> R.string.replay
                label != null -> label
                plays != null && paths.size == 1 -> R.string.play_lina
                paths.size == 1 -> R.string.play_dictation
                else -> R.string.play
            }))
        }
    }
    if (audio.failed) Text(stringResource(R.string.sound_unavailable))
    if (step.hintUsed) {
        Text(stringResource(R.string.support), color = teal)
        transcript()
    } else TextButton({ send(Action.Hint) }) { Text(stringResource(R.string.transcript)) }
}

@Composable
fun ColumnScope.Choices(task: Exercise, data: Question, step: Step, audio: LessonAudio, send: Send,
    plays: Int = 0, limit: Int = sceneLimit(data.audioId)) {
    if (task.instruction.isNotBlank()) Text(task.instruction, textAlign = TextAlign.Center)
    data.reading?.let {
        if (task.id.startsWith("A2.check.")) Text(stringResource(R.string.old_notice), color = teal)
        ReadingCard(it)
    }
    if (data.dialogue.isNotEmpty()) {
        Listening(data.dialogue.indices.map { clip(data.audioId ?: task.id, it) }, step, audio, send,
            plays.takeIf { data.audioId != null }, limit,
            R.string.play_scene.takeIf { task.id.startsWith("A2.") || task.id.startsWith("B1.") }) { Dialogue(data.dialogue) }
    }
    if (task.type == "cloze") {
        val answer = step.selected?.let { data.choices[it] }
        val spoken = data.prompt.replace("___", answer ?: stringResource(R.string.blank))
        Text(buildAnnotatedString {
            append(data.prompt.substringBefore("___"))
            withStyle(SpanStyle(color = teal)) { append(answer ?: "___") }
            append(data.prompt.substringAfter("___"))
        }, Modifier.clearAndSetSemantics { contentDescription = spoken },
            style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center,
            fontWeight = FontWeight.Bold)
    } else Title(data.prompt)
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        step.order.forEach { index ->
            val selected = step.selected == index
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(rounded)
                .background(if (selected) mint else Color.White)
                .border(if (selected) 2.dp else 1.dp, if (selected) teal else Color(0xFFCED8D4), rounded)
                .selectable(selected, role = Role.RadioButton) { send(Action.Select(index)) }
                .padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected, onClick = null)
                Spacer(Modifier.width(14.dp))
                Text(data.choices[index], style = MaterialTheme.typography.titleLarge)
            }
        }
    }
    Spacer(Modifier.weight(1f))
    PrimaryButton(R.string.submit, step.selected != null) {
        audio.stop()
        send(Action.Submit)
    }
}

@Composable
fun Pairs(task: Exercise, data: Matching, step: Step, send: Send) {
    Title(task.instruction)
    val solved = step.solved
    Text(stringResource(R.string.matched, solved.size, data.left.size),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = teal)
    val last = step.pairs.lastOrNull()
    if (last != null && !last.correct && step.selected == null && step.right == null) {
        Panel(warm) {
            Text(stringResource(R.string.mismatch, data.left[last.left], data.right[last.right]),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (step.hintUsed) Text(stringResource(R.string.pair_example,
                data.left[last.left], data.right[data.keys[last.left]]))
        }
    }
    val left = step.order.filter { i -> solved.none { it.left == i } }
    val right = step.rightOrder.filter { i -> solved.none { it.right == i } }
    left.indices.forEach { i ->
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Tile(data.left[left[i]], step.selected == left[i]) { send(Action.Select(left[i])) }
            Tile(data.right[right[i]], step.right == right[i]) { send(Action.Select(right[i], right = true)) }
        }
    }
    if (step.selected != null || step.right != null) Secondary(R.string.clear) { send(Action.Clear) }
    if (solved.isNotEmpty()) Panel(mint) {
        solved.forEach { Text(stringResource(R.string.line, data.left[it.left], data.right[it.right])) }
    }
}

@Composable
private fun RowScope.Tile(label: String, selected: Boolean, click: () -> Unit) {
    val description = stringResource(R.string.tile_selected)
    Box(Modifier.weight(1f).fillMaxHeight().heightIn(min = 68.dp).clip(rounded)
        .background(if (selected) mint else Color.White)
        .border(if (selected) 2.dp else 1.dp, if (selected) teal else Color(0xFFCED8D4), rounded)
        .clickable(role = Role.Button, onClick = click)
        .semantics { if (selected) stateDescription = description }.padding(9.dp),
        contentAlignment = Alignment.Center) {
        Text(if (selected) "✓ $label" else label, textAlign = TextAlign.Center, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun ColumnScope.Sounds(task: Exercise, data: Phonetics, step: Step, audio: LessonAudio, send: Send) {
    Title(data.prompt)
    if (!task.id.startsWith("A0.")) Text(stringResource(R.string.optional_repeat))
    data.phrases.forEachIndexed { index, phrase ->
        Panel {
            Text(phrase, style = MaterialTheme.typography.titleLarge)
            Secondary(R.string.play_phrase) {
                audio.play(listOf(clip(task.id, index))) { send(Action.Hint) }
            }
        }
    }
    if (audio.failed) Text(stringResource(R.string.sound_unavailable))
    Spacer(Modifier.weight(1f))
    if (data.comparePairs) {
        if (!step.revealed) {
            PrimaryButton(R.string.compare_pairs) { audio.stop(); send(Action.Reveal) }
            return
        }
        Panel(mint) { Announcement(stringResource(R.string.sound_pairs)) }
    }
    Text(data.question ?: stringResource(R.string.phonetics_question), fontWeight = FontWeight.Bold)
    PrimaryButton(R.string.yes, guard = true) { audio.stop(); send(Action.Rate(true)) }
    Secondary(R.string.practice) { audio.stop(); send(Action.Rate(false)) }
}

@Composable
fun ColumnScope.RecallCard(data: Recall, step: Step, send: Send) {
    val card = data.cards[step.ratings.size]
    Text(stringResource(R.string.card, step.ratings.size + 1, data.cards.size), color = teal)
    Text(data.prompt, textAlign = TextAlign.Center)
    Panel {
        Text(stringResource(R.string.recall_prompt))
        Title(card.ru)
        if (step.revealed) Announcement(card.de)
    }
    Spacer(Modifier.weight(1f))
    if (step.revealed) {
        Text(stringResource(R.string.recall_question), fontWeight = FontWeight.Bold)
        PrimaryButton(R.string.remembered, guard = true) { send(Action.Rate(true)) }
        Secondary(R.string.repeat_card) { send(Action.Rate(false)) }
    } else PrimaryButton(R.string.show_answer, guard = true) { send(Action.Reveal) }
}

@Composable
fun ColumnScope.ReplyForm(data: ReplyTiles, step: Step, send: Send, orderPrompt: String? = null) {
    data.line?.let { line ->
        Panel(mint) {
            Text(line.speaker, color = teal, fontWeight = FontWeight.Bold)
            Text(line.text, style = MaterialTheme.typography.titleLarge)
        }
    }
    if (orderPrompt == null) Title(data.prompt) else {
        Title(orderPrompt)
        Panel(mint) { Text(data.prompt, style = MaterialTheme.typography.titleLarge) }
    }
    val full = step.sequence.size == data.pick
    Panel {
        Text(stringResource(R.string.picked, step.sequence.size, data.pick),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = teal, fontWeight = FontWeight.Bold)
        if (orderPrompt != null) {
            step.sequence.forEachIndexed { pos, index ->
                val word = data.tiles[index]
                Word(stringResource(R.string.numbered_step, pos + 1, word), true, true,
                    stringResource(R.string.remove_word, pos + 1, word)) { send(Action.Remove(index)) }
            }
        } else FlowRow(Modifier.fillMaxWidth().heightIn(min = 52.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            data.prefix?.let {
                Text(it, Modifier.padding(12.dp), style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold)
            }
            step.sequence.forEachIndexed { pos, index ->
                val word = data.tiles[index]
                val remove = stringResource(R.string.remove_word, pos + 1, word)
                Word(word, true, true, remove) { send(Action.Remove(index)) }
            }
        }
        if (step.sequence.isNotEmpty()) {
            TextButton({ send(Action.Clear) }, Modifier.align(Alignment.End).heightIn(min = 48.dp)) {
                Text(stringResource(R.string.clear_answer))
            }
        } else Text(stringResource(R.string.add_words), style = MaterialTheme.typography.bodyMedium)
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        step.order.forEach { index ->
            val used = index in step.sequence
            Word(data.tiles[index], false, !used && !full,
                if (used) stringResource(R.string.tile_selected) else null) { send(Action.Select(index)) }
        }
    }
    Spacer(Modifier.weight(1f))
    PrimaryButton(R.string.submit, full) { send(Action.Submit) }
}

@Composable
private fun Word(word: String, answer: Boolean, enabled: Boolean, description: String?,
    selected: Boolean? = null, click: () -> Unit) {
    Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 52.dp).clip(rounded)
        .background(if (answer) mint else if (enabled) Color.White else Color(0xFFE7ECEA))
        .border(1.dp, if (enabled) teal else Color(0xFFCED8D4), rounded)
        .clickable(enabled = enabled, role = Role.Button, onClick = click)
        .semantics {
            if (selected != null) this.selected = selected
            if (description != null) {
                if (answer || enabled) contentDescription = description else stateDescription = description
            }
        }.padding(14.dp, 10.dp), contentAlignment = Alignment.Center) {
        Text(if (!answer && !enabled && description != null) "✓ $word" else word,
            style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}

fun Mark.label() = when (this) {
    Mark.YES -> R.string.yes
    Mark.NO -> R.string.no
    Mark.UNSURE -> R.string.unsure
}

@Composable
fun WritingForm(taskId: String, data: Writing, step: Step, audio: LessonAudio, send: Send) =
    WritingForm(taskId, data, step, audio, send, false)

@Composable
fun WritingForm(taskId: String, data: Writing, step: Step, audio: LessonAudio, send: Send, review: Boolean) {
    data.reading?.let { ReadingCard(it) }
    if (!step.revealed) {
        Title(data.prompt)
        if (taskId == "A1.check.6") Text(stringResource(R.string.registration_goal))
        data.scene?.let { scene ->
            Listening(scene.lines.indices.map { clip(scene.audioId, it) }, step, audio, send,
                label = R.string.play_scene) { Dialogue(scene.lines) }
        }
        data.dictation?.let { text ->
            Listening(listOf(clip(taskId, 0)), step, audio, send) { Panel { Text(text) } }
        }
        if (data.form != null) {
            WritingInputs(data.form, step, send)
            return
        }
        step.previousDraft?.let { previous ->
            Panel {
                Text(stringResource(R.string.previous_draft), color = teal)
                SelectionContainer { Text(previous) }
            }
        }
        var input by rememberSaveable(stateSaver = TextFieldValue.Saver) {
            val selection = if (step.focusedField == "draft") TextRange(step.cursorStart, step.cursorEnd)
                else TextRange(step.draft.length)
            mutableStateOf(TextFieldValue(step.draft, selection))
        }
        val draft = input.text
        val visible = remember { BringIntoViewRequester() }
        var focused by remember { mutableStateOf(false) }
        var fieldHeight by remember { mutableIntStateOf(0) }
        val imeHeight = WindowInsets.ime.getBottom(LocalDensity.current)
        LaunchedEffect(focused, fieldHeight, imeHeight) {
            if (focused && fieldHeight > 0) visible.bringIntoView()
        }
        OutlinedTextField(input, {
            if (input.text != it.text) send(Action.Draft(it.text))
            if (input.selection != it.selection)
                send(Action.Cursor("draft", it.selection.start, it.selection.end))
            input = it
        }, Modifier.fillMaxWidth().bringIntoViewRequester(visible)
            .onFocusChanged { focused = it.isFocused }
            .onSizeChanged { fieldHeight = it.height },
            minLines = 3, maxLines = 6, shape = rounded,
            label = { Text(stringResource(R.string.message)) })
        data.target?.let { WordCounter(draft, it) }
        PrimaryButton(R.string.compare, draft.isNotBlank()) { audio.stop(); send(Action.Reveal) }
        return
    }
    if (step.supported) Text(stringResource(R.string.support), color = teal)
    Panel {
        Text(stringResource(R.string.answer), color = teal, fontWeight = FontWeight.Bold)
        Text(step.draft)
        data.target?.let { WordCounter(step.draft, it) }
    }
    Panel(mint) {
        Text(stringResource(if (data.examples.size == 1) R.string.example else R.string.examples), color = teal, fontWeight = FontWeight.Bold)
        data.examples.forEach { Text(it) }
    }
    Text(stringResource(R.string.assess_prompt), fontWeight = FontWeight.Medium)
    var help by remember { mutableStateOf(false) }
    TextButton({ help = !help }) {
        Text(stringResource(if (help) R.string.hide else R.string.help))
    }
    if (help) Panel { Text(stringResource(R.string.help_text)) }
    data.checks.forEach { check ->
        Panel {
            Text(check.question, fontWeight = FontWeight.Bold)
            val mark = step.checks[check.key]
            FlowRow(Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Mark.entries.forEach { option ->
                    val selected = option == mark
                    val text = stringResource(option.label())
                    val label = stringResource(R.string.line, check.question, text)
                    Box(Modifier.sizeIn(minWidth = 52.dp, minHeight = 48.dp).clip(rounded)
                        .background(if (selected) teal else paper).border(1.dp, teal, rounded)
                        .selectable(selected, role = Role.RadioButton) { send(Action.Assess(check.key, option)) }
                        .semantics { contentDescription = label }.padding(10.dp, 8.dp),
                        contentAlignment = Alignment.Center) {
                        Text(if (selected) "✓ $text" else text, color = if (selected) Color.White else teal)
                    }
                }
            }
            if (mark != null && mark != Mark.YES) Text(check.tip,
                Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = teal)
        }
    }
    Secondary(if (data.form == null) R.string.edit_letter else R.string.edit_form) { send(Action.Edit) }
    PrimaryButton(if (review) R.string.complete_review else R.string.to_results, data.checks.all { it.key in step.checks }) { send(Action.Submit) }
}

@Composable
private fun WordCounter(draft: String, target: IntRange) {
    val count = wordCount(draft)
    Text(stringResource(R.string.word_count, count, target.first, target.last),
        color = teal, fontWeight = FontWeight.Bold)
    if (count !in target) Text(stringResource(if (count < target.first) R.string.add_detail else R.string.shorten))
    Text(stringResource(R.string.count_rule), style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun WritingInputs(form: WritingFields, step: Step, send: Send) {
    step.previousDraft?.let { text ->
        Panel {
            Text(stringResource(R.string.previous_draft), color = teal, fontWeight = FontWeight.Bold)
            SelectionContainer { Text(text) }
        }
    }
    // Echo edits immediately while the ViewModel serializes pending Room writes.
    val inputs = form.fields.associate { field ->
        field.key to rememberSaveable(stateSaver = TextFieldValue.Saver) {
            val selection = if (field.key == step.focusedField)
                TextRange(step.cursorStart, step.cursorEnd) else TextRange.Zero
            mutableStateOf(TextFieldValue(step.values[field.key].orEmpty(), selection))
        }
    }
    val focus = remember { form.fields.map { FocusRequester() } }
    val manager = LocalFocusManager.current
    var active by rememberSaveable {
        mutableIntStateOf(form.fields.indexOfFirst { it.key == step.focusedField })
    }
    val window = LocalWindowInfo.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        val restored = focus.getOrNull(active) ?: return@LaunchedEffect
        snapshotFlow { window.isWindowFocused }.first { it }
        restored.requestFocus()
        withFrameNanos { }
        keyboard?.show()
    }
    val imeHeight = WindowInsets.ime.getBottom(LocalDensity.current)
    form.fields.forEachIndexed { index, field ->
        val next = focus.getOrNull(index + 1)
        val visible = remember { BringIntoViewRequester() }
        LaunchedEffect(active, imeHeight) {
            if (active == index) visible.bringIntoView()
        }
        Column(Modifier.fillMaxWidth().bringIntoViewRequester(visible),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(field.label, Modifier.clearAndSetSemantics {}, color = teal, fontWeight = FontWeight.Medium)
            var input by inputs.getValue(field.key)
            OutlinedTextField(input, { value ->
                if (input.text != value.text) send(Action.Field(field.key, value.text))
                if (input.selection != value.selection)
                    send(Action.Cursor(field.key, value.selection.start, value.selection.end))
                input = value
            }, Modifier.fillMaxWidth().focusRequester(focus[index])
                .onFocusChanged {
                    if (it.isFocused && active != index) {
                        active = index
                        send(Action.Cursor(field.key, input.selection.start, input.selection.end))
                    }
                }
                .semantics { contentDescription = field.label },
                shape = rounded, singleLine = true,
                keyboardOptions = KeyboardOptions(
                    autoCorrectEnabled = false,
                    keyboardType = if (field.numeric) KeyboardType.Number else KeyboardType.Text,
                    imeAction = if (next != null) ImeAction.Next else ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onNext = { next?.requestFocus() },
                    onDone = {
                        send(Action.Cursor(null))
                        active = -1
                        manager.clearFocus()
                    }))
        }
    }
    val complete = form.complete(inputs.mapValues { (_, input) -> input.value.text })
    PrimaryButton(R.string.compare, complete) { send(Action.Reveal) }
}


@Composable
private fun ReadingCard(text: String) = Panel(mint) {
    Text(stringResource(R.string.read_card), color = teal, fontWeight = FontWeight.Bold)
    Text(text, style = MaterialTheme.typography.titleLarge)
}

@Composable
fun ColumnScope.CorrectionForm(data: Correction, step: Step, send: Send) {
    Title(stringResource(R.string.find_error))
    Panel(mint) {
        Text(stringResource(R.string.source), color = teal)
        Text(data.source, style = MaterialTheme.typography.titleLarge)
    }
    Panel {
        Text(stringResource(R.string.draft))
        Text(data.draft, style = MaterialTheme.typography.titleLarge)
    }
    Text(stringResource(R.string.choose_fragment), fontWeight = FontWeight.Bold)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        data.fragments.forEachIndexed { index, range ->
            val part = data.draft.substring(range.start, range.end)
            val chosen = step.fragment == range
            Word(if (chosen) "✓ $part" else part, chosen, true,
                stringResource(R.string.fragment, index + 1, part), chosen) { send(Action.Locate(range)) }
        }
    }
    if (step.fragment != null) {
        Text(stringResource(R.string.choose_replacement), fontWeight = FontWeight.Bold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            step.order.forEach { index ->
                val chosen = step.selected == index
                val label = data.choices[index]
                Word(if (chosen) "✓ $label" else label, chosen, true, null, chosen) { send(Action.Select(index)) }
            }
        }
        Secondary(R.string.clear) { send(Action.Clear) }
    }
    Spacer(Modifier.weight(1f))
    PrimaryButton(R.string.submit, step.fragment != null && step.selected != null) { send(Action.Submit) }
}

package de.adly

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun Pronunciation(topic: Topic, article: PronunciationArticle, audio: LessonAudio = rememberLessonAudio()) {
    val failed = audio.selectedClip?.takeIf { audio.failed }
    Panel(mint) {
        Text(topic.body, style = MaterialTheme.typography.bodyLarge)
        val groups = if (topic.id == "ie_ei") article.words.chunked(2) else listOf(article.words)
        for (group in groups) if (group.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (clip in group) PronunciationButton(clip, audio, word = true)
            }
        }
        if (failed != null && failed in article.words) ClipError(failed)
        article.issue?.let { Text(stringResource(R.string.clip_invalid, it)) }
    }
    for (example in topic.examples) Panel {
        val clip = article.examples[example.de]
        if (clip == null) Text(example.de, fontWeight = FontWeight.Medium)
        else PronunciationButton(clip, audio, word = false)
        Text(example.ru, style = MaterialTheme.typography.bodyMedium)
        if (failed != null && failed == clip) ClipError(failed)
    }
}

@Composable
private fun ClipError(clip: PronunciationClip) {
    Text(stringResource(R.string.clip_failed, clip.textDe),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun PronunciationButton(clip: PronunciationClip, audio: LessonAudio, word: Boolean) {
    val playing = audio.playing && audio.selectedClip?.controlId == clip.controlId
    val label = stringResource(when {
        word && playing -> R.string.stop_word
        word -> R.string.play_word
        playing -> R.string.stop_example
        else -> R.string.play_example
    }, clip.textDe)
    val modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
        .semantics { contentDescription = label }
    val content: @Composable RowScope.() -> Unit = {
        PronunciationIcon(playing)
        Spacer(Modifier.width(6.dp))
        Text(clip.textDe, modifier = Modifier.clearAndSetSemantics {},
            style = if (word) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium, color = if (word) teal else ink)
    }
    if (word) OutlinedButton({ audio.toggle(clip) }, modifier, contentPadding = PaddingValues(12.dp, 6.dp),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White, contentColor = teal), content = content)
    else TextButton({ audio.toggle(clip) }, modifier, contentPadding = PaddingValues(0.dp), content = content)
}

@Composable
private fun PronunciationIcon(playing: Boolean) {
    val tint = LocalContentColor.current
    Canvas(Modifier.size(20.dp)) {
        val u = size.minDimension / 20f
        if (playing) drawRect(tint, Offset(4*u, 4*u), Size(12*u, 12*u))
        else drawPath(Path().apply {
            moveTo(5*u, 2*u)
            lineTo(17*u, 10*u)
            lineTo(5*u, 18*u)
            close()
        }, tint)
    }
}

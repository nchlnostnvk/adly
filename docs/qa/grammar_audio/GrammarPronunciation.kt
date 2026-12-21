package de.adly

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

/** The UI uses a stable control ID because "zehn" appears twice in one article. */
internal data class PronunciationClip(val controlId: String, val textDe: String, val path: String)
internal data class PronunciationArticle(
    val words: List<PronunciationClip>,
    val examples: List<PronunciationClip>
)

/** Read the asset off the main thread. Match examples with the current article before displaying them. */
internal fun parsePronunciationArticles(
    json: String,
    dailyVersion: String,
    phoneticExamples: Map<String, List<String>>
): Map<String, PronunciationArticle> {
    val root = JSONObject(json)
    require(root.getString("daily_version") == dailyVersion)
    require(root.getString("version") == "04R.1")
    val rows = root.getJSONArray("rules")
    val articles = mutableMapOf<String, PronunciationArticle>()
    val safePath = Regex("""audio/(?:grammar/|words/)?[A-Za-z0-9._-]+\.wav""")
    for (i in 0 until rows.length()) {
        val row = rows.getJSONObject(i)
        val id = row.getString("rule_id")
        require(id in phoneticExamples && id !in articles) { "Invalid rule_id: $id" }
        fun read(group: String): List<PronunciationClip> {
            val items: JSONArray = row.getJSONArray(group)
            return List(items.length()) { j ->
                val item = items.getJSONObject(j)
                val path = item.getString("path")
                val text = item.getString("text_de")
                require(safePath.matches(path) && text.isNotBlank()) { "$id/$group/$j" }
                PronunciationClip("$id/$group/$j", text, path)
            }
        }
        val words = read("words")
        val examples = read("examples")
        require(words.isNotEmpty() && examples.map { it.textDe } == phoneticExamples[id]) { id }
        articles[id] = PronunciationArticle(words, examples)
    }
    require(articles.keys == phoneticExamples.keys)
    return articles.toMap()
}

/** One shared player is owned by the host. This button keeps no player or business state. */
@Composable
internal fun PronunciationButton(
    clip: PronunciationClip,
    activeControlId: String?,
    showText: Boolean,
    actionDescription: String,
    onToggle: (PronunciationClip) -> Unit,
    modifier: Modifier = Modifier
) {
    val playing = clip.controlId == activeControlId
    val accessible = modifier.semantics { contentDescription = actionDescription }
    if (showText) {
        OutlinedButton(onClick = { onToggle(clip) }, modifier = accessible) {
            PronunciationIcon(playing)
            Spacer(Modifier.width(6.dp))
            Text(clip.textDe)
        }
    } else {
        IconButton(onClick = { onToggle(clip) }, modifier = accessible.size(48.dp)) {
            PronunciationIcon(playing)
        }
    }
}

@Composable
private fun PronunciationIcon(playing: Boolean) {
    val tint = LocalContentColor.current
    Canvas(Modifier.size(20.dp)) {
        val u = size.minDimension / 20f
        if (playing) {
            drawRect(tint, Offset(4*u, 4*u), Size(12*u, 12*u))
        } else {
            val triangle = Path().apply {
                moveTo(5*u, 2*u)
                lineTo(17*u, 10*u)
                lineTo(5*u, 18*u)
                close()
            }
            drawPath(triangle, tint)
        }
    }
}

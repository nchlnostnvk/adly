package de.adly

import kotlinx.serialization.json.*

const val PRONUNCIATION_ASSET = "course/Adly_04R_audio.json"

data class PronunciationClip(val controlId: String, val textDe: String, val path: String)
data class PronunciationArticle(
    val words: List<PronunciationClip> = emptyList(),
    val examples: Map<String, PronunciationClip> = emptyMap(),
    val issue: String? = null
)

private val grammarPath = Regex("""audio/grammar/[A-Za-z0-9_-]+\.wav""")

// Audio is optional. A broken map must never disable the dictionary, practice or lessons.
fun DailyContent.withPronunciation(sections: List<Section>, asset: (String) -> String): DailyContent {
    val rows = try {
        val root = Json.parseToJsonElement(asset(PRONUNCIATION_ASSET)).jsonObject
        root.checkField(root.string("version") == "04R.1" &&
            root.string("daily_version") == DAILY_VERSION, "version")
        root.array("rules").filterIsInstance<JsonObject>().groupBy {
            (it["rule_id"] as? JsonPrimitive)?.content
        }
    } catch (_: Exception) {
        null
    }
    return attachPronunciation(sections, rows, topics.keys)
}

internal fun DailyContent.withCityAudio(sections: List<Section>, pack: JsonObject, ids: Set<String>): DailyContent {
    val rows = (pack["pronunciation"] as? JsonArray)?.filterIsInstance<JsonObject>()?.groupBy {
        (it["rule_id"] as? JsonPrimitive)?.content
    }
    return attachPronunciation(sections, rows, ids)
}

private fun DailyContent.attachPronunciation(sections: List<Section>, rows: Map<String?, List<JsonObject>>?,
    ids: Set<String>): DailyContent {
    // Only reuse a lesson or dictionary recording if the entire utterance matches.
    val spoken = buildMap {
        words.values.forEach { put(it.audio, it.spoken) }
        for (section in sections) for (task in section.first.exercises) {
            val sounds = task.content as? Phonetics ?: continue
            sounds.phrases.forEachIndexed { index, text -> put(clip(task.id, index), text) }
        }
    }
    return copy(topics = topics.mapValues { (id, topic) ->
        if (id !in ids || topic.category != "phonetics") return@mapValues topic
        val row = rows?.get(id)?.singleOrNull()
        val article = when {
            rows == null -> PronunciationArticle(issue = "$id · pronunciation")
            row == null -> PronunciationArticle(issue = "$id · rule_id")
            else -> topic.readPronunciation(row, spoken)
        }
        topic.copy(pronunciation = article)
    })
}

private fun Topic.readPronunciation(row: JsonObject, spoken: Map<String, String>): PronunciationArticle {
    var issue: String? = null
    fun read(group: String): List<PronunciationClip> {
        val items = row[group] as? JsonArray
        if (items.isNullOrEmpty()) {
            issue = "$id · $group"
            return emptyList()
        }
        val seen = mutableSetOf<String>()
        return items.mapIndexedNotNull { index, item ->
            val controlId = "$id/$group/$index"
            fun field(key: String) = ((item as? JsonObject)?.get(key) as? JsonPrimitive)
                ?.takeIf { it.isString }?.content
            val text = field("text_de")
            val path = field("path")
            if (text.isNullOrBlank() || !seen.add(text)) {
                issue = "$controlId · text_de"
                return@mapIndexedNotNull null
            }
            val grammarFile = path != null && grammarPath.matches(path) && (if (level == "A2" || level == "B1")
                group == "examples" && path == "audio/grammar/${id}_$index.wav"
            else !id.startsWith("sound_") ||
                if (group == "examples") path == "audio/grammar/${id}_$index.wav"
                else path == "audio/grammar/$text.wav")
            if (path == null || (!grammarFile && spoken[path] != text)) {
                issue = "$controlId · path"
                return@mapIndexedNotNull null
            }
            PronunciationClip(controlId, text, path)
        }
    }
    val words = read("words")
    val expected = examples.map { it.de }
    val clips = read("examples").associateBy { it.textDe }
    if (clips.keys.toList() != expected && issue == null) issue = "$id · examples.text_de"
    return PronunciationArticle(words, clips.filterKeys { it in expected }, issue)
}

package de.adly

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

const val PILOT_ASSET = "course/Adly_03.json"

data class Section(val variants: List<Lesson>) {
    val first get() = variants.first()
    val id get() = first.mission.id

    fun lessonFor(run: Session?): Lesson {
        if (run == null) return first
        val index = variants.indexOfFirst { it.variantId == run.variantId }
        if (index < 0) invalid(id, "variantId")
        return if (run.completedAt == null) variants[index] else variants[(index + 1) % variants.size]
    }
}

fun Course.pilot(source: String): List<Section> {
    val pack = try {
        Json.parseToJsonElement(source) as? JsonObject ?: invalid(PILOT_ASSET, "JSON")
    } catch (_: SerializationException) {
        invalid(PILOT_ASSET, "JSON")
    }
    pack.checkField(pack.string("base_version") == version, "base_version")
    pack.checkField(pack.string("addon_revision") == revision, "addon_revision")
    val pilotRevision = pack.string("pilot_revision")
    val route = pack.strings("route")
    val check = pack.obj("checkpoint")
    val checkId = check.string("id")
    pack.checkField(checkId in route && route.distinct() == route, "route")
    val modules = stages.flatMap { it.modules }.associateBy { it.id }
    val questions = pack.obj("phonetics_questions_ru")
    val dictations = pack.obj("dictations")
    val sections = route.map { id ->
        if (id == checkId) {
            val base = checkpoints.singleOrNull { it.stage + ".check" == id } ?: invalid(id, "stage")
            val variants = listOf(null) + check.objects("variants")
            val lessons = variants.map { variant ->
                val key = variant?.string("variant_id") ?: check.string("base_variant_id")
                val lines = (variant ?: base.sources).objects("listening_de").map {
                    Line(it.string("speaker"), it.string("text_de"))
                }
                val reading = base.sources.string("reading_de")
                val overrides = check.obj("base_prompt_overrides_ru")
                val updates = variant?.obj("tasks")
                val tasks = base.tasks.map { task ->
                    when (task.type) {
                        "listen" -> {
                            val data = if (updates == null) task.source
                                else JsonObject(task.source + updates.obj(task.id))
                            data.parseTask(task.id, null)
                        }
                        "write" -> {
                            val original = task.revisedContent as Writing
                            val update = updates?.obj(task.id)
                            val writing = if (update == null) original.copy(
                                prompt = overrides.string(task.id), reading = reading)
                            else original.copy(prompt = update.string("prompt_ru"),
                                examples = listOf(update.string("example_de")),
                                checks = update.writingChecks(), reading = reading)
                            if (writing.checks.map { it.key } != original.checks.map { it.key })
                                invalid(task.id, "checks")
                            task.copy(revisedContent = writing)
                        }
                        else -> task
                    }
                }
                val mission = Mission(id, base.sources.string("title_ru"),
                    base.sources.string("instructions_ru"), tasks, emptyList())
                lesson(mission, pilotRevision, key, lines, reading, if (variant == null) id else "$id.$key")
            }
            check.checkField(lessons.distinctBy { it.variantId }.size == lessons.size, "variant_id")
            Section(lessons)
        } else {
            val mission = modules[id] ?: invalid(id, "modules")
            val tasks = mission.tasks.map { task ->
                when {
                    task.id in dictations -> {
                        val spec = dictations.obj(task.id)
                        val original = task.revisedContent as? Writing ?: invalid(task.id, "dictations")
                        val prompt = spec.string("prompt_ru")
                        val text = spec.string("transcript_de")
                        if (text in prompt || text !in task.source.string("prompt_ru")) invalid(task.id, "transcript_de")
                        task.copy(revisedContent = original.copy(prompt = prompt, dictation = text))
                    }
                    task.type == "phonetics" && task.id in questions -> {
                        val split = task.id == "A0.02.03"
                        val prompt = task.source.string("prompt_ru")
                        task.copy(revisedContent = Phonetics(if (split) prompt.substringBefore('.') + "." else prompt,
                            task.source.strings("script_de"), questions.string(task.id), split))
                    }
                    else -> task
                }
            }
            Section(listOf(lesson(mission.copy(tasks = tasks), pilotRevision)))
        }
    }
    val all = sections.flatMap { it.first.exercises }.associateBy { it.id }
    for (id in dictations.keys + setOf("A0.02.08", "A0.03.08")) {
        if ((all[id]?.content as? Writing)?.dictation == null) invalid(id, "dictations")
    }
    for (task in all.values) if (task.content is Phonetics && task.id != "A0.01.03" &&
        task.content.question == null) invalid(task.id, "phonetics_questions_ru")
    return sections
}

@kotlinx.serialization.Serializable
data class Fragment(val start: Int, val end: Int) {
    fun validIn(text: String) = start >= 0 && start < end && end <= text.length &&
        !text[start].isLowSurrogate() && !text[end - 1].isHighSurrogate()
}

data class Correction(
    val source: String, val draft: String, val error: Fragment, val errorText: String,
    val choices: List<String>, val correctIndex: Int, val corrected: String, val explanation: String,
) : Content {
    // Match positions in the original UTF-16 string, including repeated tokens.
    val fragments = Regex("""\d{1,2}\. (?:Januar|Februar|März|April|Mai|Juni|Juli|August|September|Oktober|November|Dezember)\b|[\p{L}\p{M}]+|\d+""").findAll(draft)
        .filter { !errorText.all(Char::isDigit) || it.value.all(Char::isDigit) }
        .map { Fragment(it.range.first, it.range.last + 1) }.toList()

    fun located(range: Fragment) = range.validIn(draft) && range == error &&
        draft.substring(range.start, range.end) == errorText

    fun grade(range: Fragment, index: Int) = located(range) && index in choices.indices &&
        index == correctIndex && draft.replaceRange(range.start, range.end, choices[index]) == corrected

    companion object {
        fun from(data: JsonObject): Correction {
            val (start, end) = data.numbers("error_range_utf16")
            val item = Correction(data.string("prompt"), data.string("draft"), Fragment(start, end),
                data.string("error_text"), data.strings("choices"), data.number(data["correct_index"], "correct_index"),
                data.string("corrected"), data.string("explanation_ru"))
            data.checkField(item.error in item.fragments && item.grade(item.error, item.correctIndex), "error_range_utf16")
            return item
        }
    }
}

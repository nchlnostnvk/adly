package de.adly

import kotlinx.serialization.json.*

const val DAILY_ASSET = "course/Adly_04.json"
const val DAILY_VERSION = "04.1"

data class Word(val id: String, val module: String, val index: Int, val text: Expression,
    val example: Expression, val audio: String, val spoken: String, val rule: String)

data class Topic(val id: String, val module: String, val category: String, val title: String,
    val body: String, val examples: List<Expression>, val practiceId: String, val question: Question,
    val pronunciation: PronunciationArticle? = null) {
    val level get() = module.substringBefore('.')
    fun matches(query: String) = listOf(title, body).plus(examples.flatMap { listOf(it.de, it.ru) })
        .any { it.searchable().contains(query.searchable()) }
}

fun String.searchable() = trim().lowercase().replace("ß", "ss").replace("ä", "ae")
    .replace("ö", "oe").replace("ü", "ue").replace("ё", "е")

data class Link(val task: String, val skill: String, val topics: List<String>, val words: List<String>)

data class DailyContent(val words: Map<String, Word>, val topics: Map<String, Topic>,
    val links: Map<String, Link>, val intervals: List<Int>,
    val scenes: Map<Pair<String, String>, String> = emptyMap()) {
    fun word(lesson: Lesson, task: Exercise, position: Int): Word? {
        val index = when (val data = task.content) {
            is Matching -> lesson.mission.lexicon.indexOf(
                Expression(data.left[position], data.right[data.keys[position]]))
            is Recall -> lesson.mission.tasks.single { it.id == task.id }.source.numbers("lexicon_indices")[position]
            else -> return null
        }
        return words.values.singleOrNull { it.module == lesson.mission.id && it.index == index }
    }
}

fun readDaily(source: String, course: Course, sections: List<Section>,
    extension: JsonObject? = null, advanced: JsonObject? = null): DailyContent {
    val base = Json.parseToJsonElement(source) as? JsonObject ?: invalid(DAILY_ASSET, "JSON")
    base.checkField(base.string("version") == DAILY_VERSION && base.string("base_version") == course.version &&
        base.string("addon_revision") == course.revision && base.string("pilot_revision") == "03.1" &&
        sections.all { it.first.revision == "03.1" || (extension != null && it.first.revision == CITY_VERSION) ||
            (advanced != null && it.first.revision == FULL_VERSION) }, "version")
    base.checkField(base.objects("rules").size == 15, "rules")
    val root = if (extension == null) base else JsonObject(base +
        listOf("rules", "words", "task_links").associateWith { JsonArray(base.array(it) + extension.array(it) + advanced?.array(it).orEmpty()) })
    val clips = listOfNotNull(extension, advanced).flatMap { it.obj("lesson_audio").values }.flatMap { it.jsonArray }
        .associate { it.jsonObject.string("path") to it.jsonObject.string("text_de") }
    val missions = sections.map { it.first.mission }
    val tasks = missions.flatMap { it.tasks }
    fun JsonObject.expression() = Expression(string("de"), string("ru"))
    fun unique(ids: List<String>, field: String) {
        val seen = mutableSetOf<String>()
        ids.forEach { if (!seen.add(it)) invalid(it, field) }
    }
    val rules = root.objects("rules").map { r ->
        val id = r.string("id")
        val p = r.obj("practice")
        val options = p.strings("choices")
        val correct = p.number(p["correct_index"], "correct_index")
        val examples = r.objects("examples").map { it.expression() }
        val category = r.string("category")
        r.checkField(category in setOf("grammar", "communication", "phonetics"), "category")
        r.checkField(examples.size == 2, "examples")
        r.checkField(missions.any { it.id == r.string("module_id") }, "module_id")
        r.checkField(p.string("id") == "practice.$id" && tasks.none { it.id == p.string("id") }, "practice.id")
        r.checkField(options.size > 1 && correct in options.indices && options.distinct() == options, "correct_index")
        Topic(id, r.string("module_id"), category, r.string("title_ru"), r.string("body_ru"),
            examples, p.string("id"), Question(p.string("prompt"), options, correct,
                p.string("explanation_ru"), emptyList()))
    }
    unique(rules.map { it.id }, "rules")
    val shared = mutableMapOf<String, String>()
    val words = root.objects("words").map { w ->
        val id = w.string("id")
        val module = w.string("module_id")
        val index = w.number(w["lexicon_index"], "lexicon_index")
        val original = missions.singleOrNull { it.id == module }?.lexicon?.getOrNull(index)
        w.checkField(original == w.expression(), "lexicon_index")
        w.checkField(rules.any { it.id == w.string("rule_id") }, "rule_id")
        val path = w.string("audio_path")
        val german = w.string("de")
        val spoken = w.string("spoken_de")
        w.checkField(if ("…" in german) spoken.startsWith(german.substringBefore("…")) &&
            spoken.endsWith(german.substringAfter("…")) else german == spoken, "spoken_de")
        w.checkField(id.matches(Regex("[a-zA-Z0-9_-]+")), "id")
        w.checkField(path == "audio/words/$id.wav" || clips[path] == spoken || shared[path] == spoken, "audio_path")
        shared[path] = spoken
        Word(id, module, index, w.expression(), Expression(w.string("example_de"), w.string("example_ru")),
            path, spoken, w.string("rule_id"))
    }
    unique(words.map { it.id }, "words")
    unique(words.map { "${it.module}/${it.index}" }, "lexicon_index")
    root.checkField(words.size == missions.sumOf { it.lexicon.size }, "words")
    val links = root.objects("task_links").map {
        Link(it.string("task_id"), it.string("skill"), it.strings("rule_ids"), it.strings("word_ids"))
    }
    unique(links.map { it.task }, "task_id")
    root.checkField(links.map { it.task }.toSet() == tasks.map { it.id }.toSet(), "task_links")
    for (link in links) {
        val task = tasks.single { it.id == link.task }
        if (link.skill !in setOf("writing", "grammar", "reading", "listening", "phonetics", "recall",
                "recognition", "dialogue")) invalid(task.id, "skill")
        unique(link.topics, "rule_ids")
        unique(link.words, "word_ids")
        if (link.topics.isEmpty() || link.topics.any { id -> rules.none { it.id == id } }) invalid(task.id, "rule_ids")
        if (link.words.any { id -> words.none { it.id == id } }) invalid(task.id, "word_ids")
        if (task.type in setOf("match", "recall")) {
            val module = missions.single { task in it.tasks }
            if (link.words.toSet() != words.filter { it.module == module.id }.map { it.id }.toSet())
                invalid(task.id, "word_ids")
        }
    }
    root.checkField(links.flatMap { it.topics }.toSet() == rules.map { it.id }.toSet(), "rule_ids")
    return DailyContent(words.associateBy { it.id }, rules.associateBy { it.id },
        links.associateBy { it.task }, course.intervals,
        sections.flatMap { it.variants }.filter { it.checkpoint }.associate {
            (checkNotNull(it.variantId) to it.mission.id) to it.mission.title
        })
}

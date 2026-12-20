package de.adly

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

const val COURSE_ASSET = "course/Adly_course_ru_de.json"
const val PREVIEW_TASK = "A0.01.04"

data class Course(
    val version: String,
    val stages: List<Stage>,
    val checkpoints: List<Checkpoint>,
    val intervals: List<Int>,
    val games: JsonObject,
    val bonus: JsonObject,
) {
    fun preview(): Lesson {
        val module = stages.flatMap { it.modules }.singleOrNull { module ->
            module.tasks.any { it.id == PREVIEW_TASK }
        } ?: invalid(PREVIEW_TASK, "modules")
        val task = module.tasks.single { it.id == PREVIEW_TASK }
        return Lesson(
            version, module, task.cloze ?: invalid(task.id, "type"),
            games.obj("cloze").string("instruction_ru")
        )
    }
}

data class Stage(val id: String, val modules: List<Mission>)
data class Mission(val id: String, val title: String, val goal: String, val tasks: List<Task>)
data class Checkpoint(val stage: String, val tasks: List<Task>, val sources: JsonObject)
data class Task(val id: String, val type: String, val grading: String, val cloze: Cloze?)
data class Lesson(val version: String, val mission: Mission, val question: Cloze, val instruction: String)
data class Cloze(
    val id: String,
    val prompt: String,
    val choices: List<String>,
    val correctIndex: Int,
    val explanation: String,
    val grading: String,
) {
    fun grade(originalIndex: Int): Boolean {
        require(originalIndex in choices.indices)
        return originalIndex == correctIndex
    }
}

class CourseError(val location: String) : Exception(location)

private fun invalid(id: String, field: String): Nothing = throw CourseError("$id · $field")

private val JsonObject.label: String
    get() = ((get("id") ?: get("stage")) as? JsonPrimitive)?.content ?: "course"

private fun JsonObject.checkField(valid: Boolean, field: String) {
    if (!valid) invalid(label, field)
}

private fun JsonObject.string(key: String) = text(get(key), key)
private fun JsonObject.text(value: JsonElement?, key: String) =
    (value as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content
        ?: invalid(label, key)

private fun JsonObject.number(value: JsonElement?, key: String) =
    (value as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: invalid(label, key)

private fun JsonObject.obj(key: String) = get(key) as? JsonObject ?: invalid(label, key)
private fun JsonObject.array(key: String) = get(key) as? JsonArray ?: invalid(label, key)
private fun JsonObject.objects(key: String) = array(key).map {
    it as? JsonObject ?: invalid(label, key)
}.also { checkField(it.isNotEmpty(), key) }

private fun JsonObject.strings(key: String) = array(key).map { text(it, key) }
private fun JsonObject.numbers(key: String) = array(key).map { number(it, key) }

private fun List<JsonObject>.byId() = buildMap {
    for (item in this@byId) {
        val id = item.string("id")
        if (put(id, item) != null) invalid(id, "id")
    }
}

fun readCourse(source: String): Course {
    val root = try {
        Json.parseToJsonElement(source) as? JsonObject ?: invalid("course", "JSON")
    } catch (_: SerializationException) {
        invalid("course", "JSON")
    }
    val modules = root.objects("modules").byId()
    val stages = root.objects("stages").byId()
    val assigned = mutableSetOf<String>()
    val taskIds = mutableSetOf<String>()
    fun tasks(parent: JsonObject, lexiconSize: Int? = null) = parent.objects("tasks").map {
        val id = it.string("id")
        if (!taskIds.add(id)) invalid(id, "id")
        it.parseTask(id, lexiconSize)
    }

    val ordered = stages.map { (stageId, stage) ->
        Stage(stageId, stage.strings("modules").map { id ->
            val module = modules[id] ?: invalid(stageId, "modules.$id")
            module.checkField(assigned.add(id) && module.string("stage") == stageId, "stage")
            for (ref in module.strings("review_candidates")) {
                module.checkField(ref in modules, "review_candidates.$ref")
            }
            Mission(id, module.string("title_ru"), module.string("goal_ru"),
                tasks(module, module.objects("lexicon").size))
        })
    }
    (modules.keys - assigned).firstOrNull()?.let { invalid(it, "stages.modules") }

    val checkpoints = root.objects("checkpoints").map {
        val stage = it.string("stage")
        it.checkField(stage in stages, "stage")
        it.dialogue("listening_de")
        it.string("reading_de")
        Checkpoint(stage, tasks(it), it)
    }
    val intervals = root.obj("review").numbers("intervals_days")
    root.checkField(intervals.isNotEmpty() && intervals.all { it > 0 }, "review.intervals_days")
    val bonus = root.obj("bonus_game")
    bonus.validateBonus(modules.keys)
    return Course(root.string("version"), ordered, checkpoints, intervals, root.obj("games"), bonus)
}

private fun JsonObject.dialogue(field: String) = objects(field).forEach {
    it.string("speaker")
    it.string("text_de")
}

private fun JsonObject.parseTask(id: String, lexiconSize: Int?): Task {
    val type = string("type")
    val grading = string("grading")
    val expected = when (type) {
        "speak", "write" -> "rubric"
        "phonetics", "recall" -> "self"
        else -> "key"
    }
    checkField(grading == expected, "grading")
    var cloze: Cloze? = null
    when (type) {
        "listen", "read", "chat", "decide", "cloze", "edit" -> {
            val choices = strings("choices")
            checkField(choices.size >= 2 && choices.distinct().size == choices.size, "choices")
            val key = number(get("correct_index"), "correct_index")
            checkField(key in choices.indices, "correct_index")
            when (type) {
                "listen" -> if (lexiconSize != null) dialogue("script_de")
                "edit" -> validateEdit(choices[key])
                "cloze" -> {
                    val prompt = string("prompt")
                    checkField("___" in prompt, "prompt")
                    cloze = Cloze(id, prompt, choices, key, string("explanation_ru"), grading)
                }
            }
        }
        "match" -> {
            val left = strings("left_de")
            val right = strings("right_ru")
            checkField(left.isNotEmpty() && left.size == right.size, "right_ru")
            checkField(numbers("correct_right_indices").sorted() == right.indices.toList(),
                "correct_right_indices")
        }
        "build", "order" -> {
            if (type == "build") string("fixed_prefix") else checkField(get("fixed_prefix") == JsonNull, "fixed_prefix")
            val tiles = strings("tiles").sorted()
            checkField(tiles.isNotEmpty(), "tiles")
            val orders = array("accepted_orders")
            checkField(orders.isNotEmpty() && orders.all { order ->
                order is JsonArray && order.map { text(it, "accepted_orders") }.sorted() == tiles
            }, "accepted_orders")
        }
        "recall" -> {
            val indices = numbers("lexicon_indices")
            checkField(indices.isNotEmpty() && indices.all { it in 0 until (lexiconSize ?: 0) }, "lexicon_indices")
        }
        "phonetics" -> checkField(strings("script_de").isNotEmpty(), "script_de")
        "speak", "write" -> {
            string("example_de")
            checkField(strings("criteria_ru").isNotEmpty(), "criteria_ru")
        }
        else -> invalid(id, "type")
    }
    return Task(id, type, grading, cloze)
}

private fun JsonObject.validateEdit(replacement: String) {
    val draft = string("draft")
    val range = numbers("error_range_utf16")
    checkField(range.size == 2, "error_range_utf16")
    val (start, end) = range
    // Kotlin/JVM string offsets count UTF-16 code units, with an exclusive end.
    checkField(start >= 0 && start < end && end <= draft.length &&
        draft.substring(start, end) == string("error_text"), "error_range_utf16")
    checkField(draft.replaceRange(start, end, replacement) == string("corrected"), "corrected")
}

private fun JsonObject.validateBonus(modules: Set<String>) {
    checkField(string("after_module") in modules, "after_module")
    val nodes = objects("nodes").byId()
    val finish = obj("finish")
    val end = finish.string("id")
    val entry = string("entry")
    checkField(entry in nodes, "entry")
    finish.checkField(end !in nodes && finish.string("target") == entry, "target")
    val edges = mutableMapOf<String, List<String>>()
    for ((id, node) in nodes) {
        val targets = node.objects("actions").map { it.string("target") }
        edges[id] = targets
        if ("retry" in node) {
            val retry = node.obj("retry")
            val hint = retry.string("id")
            retry.checkField(hint !in nodes && hint !in edges && hint != end, "id")
            retry.checkField(retry.string("target") == id && hint in targets, "target")
            edges[hint] = listOf(id)
        }
    }
    edges[end] = listOf(entry)
    for ((from, targets) in edges) {
        for (to in targets) if (to !in edges) invalid(from, "target.$to")
    }
    fun reachable(start: String, graph: Map<String, List<String>>): Set<String> {
        val seen = mutableSetOf<String>()
        fun visit(id: String) {
            if (seen.add(id)) graph[id].orEmpty().forEach(::visit)
        }
        visit(start)
        return seen
    }
    val reverse = edges.flatMap { (from, targets) -> targets.map { it to from } }
        .groupBy({ it.first }, { it.second })
    val playable = reachable(entry, edges) intersect reachable(end, reverse)
    (edges.keys - playable).firstOrNull()?.let { invalid(it, "target") }
}

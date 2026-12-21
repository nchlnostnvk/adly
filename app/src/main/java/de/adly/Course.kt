package de.adly

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

const val COURSE_ASSET = "course/Adly_course_ru_de.json"

data class Course(
    val version: String,
    val stages: List<Stage>,
    val checkpoints: List<Checkpoint>,
    val intervals: List<Int>,
    val games: JsonObject,
    val bonus: JsonObject,
    val rubric: Rubric,
    val revision: String? = null,
) {
    val tasks get() = stages.flatMap { it.modules }.flatMap { it.tasks } + checkpoints.flatMap { it.tasks }

    fun firstMission(): Lesson {
        val mission = stages.flatMap { it.modules }.singleOrNull { it.id == "A0.01" }
            ?: invalid("A0.01", "modules")
        return lesson(mission, checkNotNull(revision))
    }

    internal fun lesson(mission: Mission, revision: String, variant: String? = null,
        scene: List<Line> = emptyList(), reading: String? = null, audioId: String? = null): Lesson {
        val exercises = mission.tasks.map { task ->
            val data = task.source
            val instruction = if (task.type in games) games.obj(task.type).string("instruction_ru") else ""
            val content = task.revisedContent ?: when (task.type) {
                "listen", "read", "chat", "cloze", "decide" -> {
                    val lines = if (task.type == "listen" && scene.isNotEmpty()) scene
                    else if (task.type == "listen") data.objects("script_de").map {
                        Line(it.string("speaker"), it.string("text_de"))
                    } else emptyList()
                    Question(data.string(if (task.type == "listen" || task.type == "read") "prompt_ru" else "prompt"),
                        data.strings("choices"), data.number(data["correct_index"], "correct_index"),
                        if (variant != null && "explanation_ru" !in data) "" else data.string("explanation_ru"),
                        lines, if (task.type == "read") reading else null, audioId)
                }
                "edit" -> Correction.from(data)
                "build", "order" -> {
                    val tiles = data.strings("tiles")
                    val orders = data.array("accepted_orders").map { row ->
                        val remaining = tiles.indices.toMutableList()
                        row.jsonArray.map { word ->
                            val index = remaining.first { tiles[it] == word.jsonPrimitive.content }
                            remaining.remove(index)
                            index
                        }
                    }
                    ReplyTiles(data.string("prompt"), tiles, tiles.size, orders,
                        data.string("explanation_ru"), emptyList(), null,
                        if (task.type == "build") data.string("fixed_prefix") else null)
                }
                "match" -> Matching(data.strings("left_de"), data.strings("right_ru"),
                    data.numbers("correct_right_indices"))
                "phonetics" -> Phonetics(data.string("prompt_ru"), data.strings("script_de"))
                "recall" -> Recall(data.string("prompt_ru"), data.numbers("lexicon_indices").map {
                    mission.lexicon[it]
                })
                else -> invalid(task.id, "type")
            }
            Exercise(task.id, task.type, task.grading, instruction,
                if (content is Writing) content.withForm(task.id) else content)
        }
        return Lesson(version, mission, exercises, revision, variant)
    }
}

data class Stage(val id: String, val modules: List<Mission>)
data class Mission(val id: String, val title: String, val goal: String, val tasks: List<Task>,
    val lexicon: List<Expression>)
data class Checkpoint(val stage: String, val tasks: List<Task>, val sources: JsonObject)
data class Task(val id: String, val type: String, val grading: String, val source: JsonObject,
    val revisedContent: Content? = null)
data class Lesson(val version: String, val mission: Mission, val exercises: List<Exercise>, val revision: String,
    val variantId: String? = null, val playLimit: Int = sceneLimit(mission.id)) {
    val checkpoint get() = variantId != null
    val sceneLimit get() = playLimit
    val blockSize get() = if (checkpoint) 2 else 3
    fun exercise(id: String) = exercises.singleOrNull { it.id == id } ?: invalid(id, "tasks")
    fun position(id: String) = exercises.indexOf(exercise(id))
}
data class Exercise(val id: String, val type: String, val grading: String, val instruction: String,
    val content: Content)
data class Expression(val de: String, val ru: String)
data class Line(val speaker: String, val text: String)
data class Rubric(val dimensions: List<String>, val scale: List<String>, val sumMin: Int,
    val eachMin: Int, val firstMin: Int) {
    fun meetsTarget(scores: List<Int>) = scores.size == dimensions.size &&
        scores.sum() >= sumMin && scores.all { it >= eachMin } && scores.first() >= firstMin
}
sealed interface Content
data class Matching(val left: List<String>, val right: List<String>, val keys: List<Int>) : Content
data class Phonetics(val prompt: String, val phrases: List<String>, val question: String? = null, val comparePairs: Boolean = false) : Content
data class Recall(val prompt: String, val cards: List<Expression>) : Content
data class WritingCheck(val key: String, val question: String, val tip: String)
data class Writing(val prompt: String, val examples: List<String>, val checks: List<WritingCheck>,
    val dictation: String? = null, val reading: String? = null, val form: WritingFields? = null,
    val scene: WritingScene? = null, val target: IntRange? = null) : Content
data class WritingScene(val audioId: String, val lines: List<Line>)
data class Feedback(val contains: Int?, val position: Int?, val expected: Int?, val message: String) {
    fun matches(answer: List<Int>) = if (contains != null) contains in answer
        else answer[checkNotNull(position)] != expected
}
data class ReplyTiles(
    val prompt: String,
    val tiles: List<String>,
    val pick: Int,
    val orders: List<List<Int>>,
    val explanation: String,
    val feedback: List<Feedback>,
    val line: Line?,
    val prefix: String? = null,
) : Content {
    fun grade(answer: List<Int>) = answer.size == pick && answer.distinct().size == pick &&
        answer.all { it in tiles.indices } && orders.any { order ->
            order.indices.all { tiles[order[it]] == tiles[answer[it]] }
        }
    fun reason(answer: List<Int>) = feedback.firstOrNull { it.matches(answer) }?.message ?: explanation
}
data class Question(
    val prompt: String,
    val choices: List<String>,
    val correctIndex: Int,
    val explanation: String,
    val dialogue: List<Line>,
    val reading: String? = null,
    val audioId: String? = null,
) : Content {
    fun grade(originalIndex: Int): Boolean {
        require(originalIndex in choices.indices)
        return originalIndex == correctIndex
    }
}

class CourseError(val location: String) : Exception(location)

internal fun invalid(id: String, field: String): Nothing = throw CourseError("$id · $field")

private val JsonObject.label: String
    get() = ((get("id") ?: get("stage")) as? JsonPrimitive)?.content ?: "course"

internal fun JsonObject.checkField(valid: Boolean, field: String) {
    if (!valid) invalid(label, field)
}

internal fun JsonObject.string(key: String) = text(get(key), key)
internal fun JsonObject.text(value: JsonElement?, key: String) =
    (value as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content
        ?: invalid(label, key)

internal fun JsonObject.number(value: JsonElement?, key: String) =
    (value as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: invalid(label, key)

internal fun JsonObject.obj(key: String) = get(key) as? JsonObject ?: invalid(label, key)
internal fun JsonObject.array(key: String) = get(key) as? JsonArray ?: invalid(label, key)
internal fun JsonObject.objects(key: String) = array(key).map {
    it as? JsonObject ?: invalid(label, key)
}.also { checkField(it.isNotEmpty(), key) }

internal fun JsonObject.strings(key: String) = array(key).map { text(it, key) }
internal fun JsonObject.numbers(key: String) = array(key).map { number(it, key) }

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
            val lexicon = module.objects("lexicon").map { Expression(it.string("de"), it.string("ru")) }
            Mission(id, module.string("title_ru"), module.string("goal_ru"), tasks(module, lexicon.size), lexicon)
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
    val rubric = root.obj("rubric")
    val target = rubric.obj("practice_target")
    val dimensions = rubric.strings("dimensions_ru")
    val scale = rubric.strings("scale_ru")
    rubric.checkField(dimensions.isNotEmpty(), "rubric.dimensions_ru")
    rubric.checkField(scale.size == 3, "rubric.scale_ru")
    return Course(root.string("version"), ordered, checkpoints, intervals, root.obj("games"), bonus,
        Rubric(dimensions, scale, target.number(target["sum_min"], "sum_min"),
            target.number(target["each_min"], "each_min"),
            target.number(target["first_dimension_min"], "first_dimension_min")))
}

private fun JsonObject.dialogue(field: String) = objects(field).forEach {
    it.string("speaker")
    it.string("text_de")
}

internal fun JsonObject.parseTask(id: String, lexiconSize: Int?): Task {
    val type = string("type")
    val grading = string("grading")
    val expected = when (type) {
        "speak", "write" -> "rubric"
        "phonetics", "recall" -> "self"
        else -> "key"
    }
    checkField(grading == expected, "grading")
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
                    string("explanation_ru")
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
    return Task(id, type, grading, this)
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

const val REVISION_ASSET = "course/Adly_02R.json"

fun Course.revised(source: String): Course {
    val patch = try {
        Json.parseToJsonElement(source) as? JsonObject ?: invalid(REVISION_ASSET, "JSON")
    } catch (_: SerializationException) {
        invalid(REVISION_ASSET, "JSON")
    }
    patch.checkField(patch.string("base_version") == version, "base_version")
    val revision = patch.string("revision")
    val original = tasks.associateBy { it.id }
    fun entries(field: String, type: String): Map<String, JsonObject> {
        val entries = patch.objects(field).byId()
        for (id in entries.keys) if (original[id]?.type != type) invalid(id, "$field.id")
        original.values.firstOrNull { it.type == type && it.id !in entries }?.let { invalid(it.id, field) }
        return entries
    }
    val replacements = entries("replacements", "speak")
    val writing = entries("writing", "write")
    fun update(task: Task): Task = when (task.type) {
        "speak" -> replacements.getValue(task.id).replacement()
        "write" -> {
            val item = writing.getValue(task.id)
            val prompt = if ("prompt_ru" in item) item.string("prompt_ru") else task.source.string("prompt_ru")
            val examples = if ("examples_de" in item) item.strings("examples_de")
                else listOf(task.source.string("example_de"))
            item.checkField(examples.isNotEmpty(), "examples_de")
            val checks = item.writingChecks()
            val data = JsonObject(task.source - "criteria_ru" - "example_de" + item + mapOf(
                "grading" to JsonPrimitive("writing"), "examples_de" to JsonArray(examples.map(::JsonPrimitive))))
            Task(task.id, task.type, "writing", data, Writing(prompt, examples, checks))
        }
        else -> task
    }
    return copy(revision = revision, stages = stages.map { stage ->
        stage.copy(modules = stage.modules.map { it.copy(tasks = it.tasks.map(::update)) })
    }, checkpoints = checkpoints.map { checkpoint ->
        val tasks = checkpoint.tasks.map(::update)
        checkpoint.copy(tasks = tasks, sources = JsonObject(checkpoint.sources +
            ("tasks" to JsonArray(tasks.map { it.source }))))
    })
}

internal fun JsonObject.writingChecks(): List<WritingCheck> {
    val keys = mutableSetOf<String>()
    return objects("checks").mapIndexed { i, check ->
        fun value(field: String) = text(check[field], "checks[$i].$field")
        val key = value("key")
        checkField(keys.add(key), "checks[$i].key")
        WritingCheck(key, value("question_ru"), value("tip_ru"))
    }
}

internal fun JsonObject.replacement(): Task {
    val id = string("id")
    checkField(string("grading") == "key", "grading")
    val explanation = string("explanation_ru")
    val content = when (string("type")) {
        "chat" -> {
            parseTask(id, null)
            Question(string("prompt"), strings("choices"), number(get("correct_index"), "correct_index"),
                explanation, emptyList())
        }
        "reply_tiles" -> {
            val tiles = strings("tiles")
            checkField(tiles.distinct().size == tiles.size, "tiles")
            val pick = number(get("pick"), "pick")
            checkField(pick in 1..tiles.size, "pick")
            fun index(value: JsonElement?, field: String) = tiles.indexOf(text(value, field)).also {
                checkField(it >= 0, field)
            }
            val orders = array("accepted_orders").map { order ->
                if (order !is JsonArray) invalid(id, "accepted_orders")
                val indices = order.map { index(it, "accepted_orders") }
                checkField(indices.size == pick && indices.distinct().size == pick, "accepted_orders")
                indices
            }
            checkField(orders.isNotEmpty(), "accepted_orders")
            val rules = if ("feedback" !in this) emptyList() else array("feedback").mapIndexed { i, rule ->
                val field = "feedback[$i]"
                if (rule !is JsonObject) invalid(id, field)
                val message = text(rule["message_ru"], "$field.message_ru")
                if ("contains" in rule) {
                    checkField("position" !in rule && "expected" !in rule, field)
                    Feedback(index(rule["contains"], "$field.contains"), null, null, message)
                } else {
                    val position = number(rule["position"], "$field.position")
                    checkField(position in 0 until pick, "$field.position")
                    Feedback(null, position, index(rule["expected"], "$field.expected"), message)
                }
            }
            val line = if ("speaker" in this) Line(string("speaker"), string("line_de")) else null
            ReplyTiles(string("prompt_ru"), tiles, pick, orders, explanation, rules, line)
        }
        else -> invalid(id, "type")
    }
    return Task(id, string("type"), "key", this, content)
}

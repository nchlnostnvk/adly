package de.adly

import kotlinx.serialization.json.*

const val FULL_ASSET = "course/Adly_06.json"
const val FULL_VERSION = "06.1"

fun Course.catalog(asset: (String) -> String): Catalog {
    val city = cityCatalog(asset)
    if (city.sections.last().first.revision != CITY_VERSION) return city
    return try {
        val pack = Json.parseToJsonElement(asset(FULL_ASSET)).jsonObject
        val sections = fullSections(city.sections, pack)
        val old = city.practice ?: return city.copy(sections = sections)
        val merged = readDaily(asset(DAILY_ASSET), this, sections,
            Json.parseToJsonElement(asset(CITY_ASSET)).jsonObject, pack)
        val added = merged.topics.keys - old.topics.keys
        val expected = added.filter { merged.topics.getValue(it).category == "phonetics" }
        val sounds = pack.objects("pronunciation").map { it.string("rule_id") }
        pack.checkField(sounds.sorted() == expected.sorted(), "pronunciation")
        val practice = merged.copy(topics = merged.topics + old.topics).withCityAudio(sections, pack, added)
        city.copy(sections = sections, practice = practice)
    } catch (e: Exception) {
        city.copy(issue = (e as? CourseError)?.location ?: FULL_ASSET)
    }
}

private fun Course.fullSections(previous: List<Section>, pack: JsonObject): List<Section> {
    pack.checkField(pack.string("version") == FULL_VERSION && pack.strings("requires") ==
        listOf(version, revision, "03.1", DAILY_VERSION, "04R.1", CITY_VERSION), "requires")
    val route = pack.strings("route")
    val expected = stages.flatMap { stage -> stage.modules.map { it.id } + "${stage.id}.check" }
    pack.checkField(route == expected && route.take(previous.size) == previous.map { it.id }, "route")
    val ids = route.drop(previous.size)
    val modules = stages.flatMap { it.modules }.filter { it.id in ids }.associateBy { it.id }
    val tasks = modules.values.flatMap { it.tasks }
    val overrides = pack.obj("task_overrides")
    val questions = pack.obj("phonetics_questions_ru")
    val forms = pack.objects("forms").associateBy { it.string("task_id") }
    val checks = pack.objects("checkpoints")
    pack.checkField(checks.map { it.string("id") } == ids - modules.keys, "checkpoints")
    pack.checkField(forms.size == pack.array("forms").size && forms.keys.all { id ->
        tasks.any { it.id == id && it.type == "write" }
    }, "forms")
    pack.checkField(questions.keys == tasks.filter { it.type == "phonetics" }.map { it.id }.toSet(),
        "phonetics_questions_ru")
    pack.checkField(overrides.keys.all { id -> tasks.any { it.id == id } }, "task_overrides")
    val clips = pack.obj("lesson_audio")
    val used = mutableSetOf<String>()
    fun verify(key: String, lines: List<String>) {
        val rows = clips.objects(key)
        if (!used.add(key) || rows.size != lines.size) invalid(key, "lesson_audio")
        rows.forEachIndexed { i, row ->
            if (row.string("text_de") != lines[i] || row.string("path") != clip(key, i))
                invalid(key, "lesson_audio[$i]")
        }
    }
    fun mission(module: Mission): Section {
        val listen = module.tasks.single { it.type == "listen" }
        val scene = WritingScene(listen.id, listen.source.lines("script_de"))
        verify(listen.id, scene.lines.map { it.text })
        val updated = module.tasks.map { task ->
            val changes = if (task.id in overrides) overrides.obj(task.id) else JsonObject(emptyMap())
            if (changes.keys.any { it !in setOf("prompt", "prompt_ru", "example_de") })
                invalid(task.id, "task_overrides")
            val data = JsonObject(task.source + changes)
            val revised = when (task.type) {
                "phonetics" -> {
                    val phrases = data.strings("script_de")
                    verify(task.id, phrases)
                    Phonetics(data.string("prompt_ru"), phrases, questions.string(task.id))
                }
                "write" -> {
                    val writing = task.revisedContent as Writing
                    val examples = if ("example_de" in changes) listOf(data.string("example_de")) else writing.examples
                    val form = forms[task.id]?.fields(task.id, examples.singleOrNull())
                    writing.copy(prompt = data.string("prompt_ru"), examples = examples, form = form,
                        scene = scene.takeIf { task.id in sceneReferences })
                }
                else -> task.revisedContent
            }
            task.copy(source = data, revisedContent = revised)
        }
        val lesson = lesson(module.copy(tasks = updated), FULL_VERSION)
        return Section(listOf(lesson.copy(exercises = lesson.exercises.map { task ->
            if (task.type != "order") task else {
                val tiles = task.content as ReplyTiles
                val parts = tiles.prompt.lines()
                if (parts.size < 2 || parts.any { it.isBlank() }) invalid(task.id, "prompt")
                task.copy(instruction = parts.first(), content = tiles.copy(prompt = parts.drop(1).joinToString("\n")))
            }
        })))
    }
    val added = ids.map { id ->
        modules[id]?.let { mission(it) } ?: run {
            val check = checks.single { it.string("id") == id }
            val base = checkpoints.single { it.stage + ".check" == id }
            val limit = check.number(check["play_limit"], "play_limit")
            check.checkField(limit == 2, "play_limit")
            val lessons = check.objects("variants").map { variant ->
                val key = variant.string("variant_id")
                val audio = variant.string("audio_key")
                val scene = variant.lines("listening_de")
                val reading = variant.string("reading_de")
                if (!key.matches(Regex("[a-z]+")) || audio != (if (key == "base") id else "$id.$key"))
                    invalid(id, "audio_key")
                verify(audio, scene.map { it.text })
                if (key == "base") check.checkField(scene == base.sources.lines("listening_de") &&
                    reading == base.sources.string("reading_de"), "base")
                val rows = variant.objects("tasks")
                check.checkField(rows.map { it.string("id") } == base.tasks.map { it.id }, "tasks")
                val effective = rows.zip(base.tasks) { row, original ->
                    row.checkField(row.string("type") == original.type, "type")
                    when (original.type) {
                        "reply_tiles", "chat" -> row.replacement()
                        "write" -> {
                            val target = when (base.stage) {
                                "A2" -> 30..45
                                "B1" -> 80..100
                                else -> invalid(id, "stage")
                            }
                            val writing = Writing(row.string("prompt_ru"), listOf(row.string("example_de")),
                                row.writingChecks(), target = target)
                            row.checkField(writing.checks.size == 4 && wordCount(writing.examples.single()) in target, "checks")
                            row.parseTask(original.id, null).copy(grading = "writing", revisedContent = writing)
                        }
                        else -> {
                            row.string("explanation_ru")
                            row.parseTask(original.id, null)
                        }
                    }
                }
                val mission = Mission(id, variant.string("title_ru"), base.sources.string("instructions_ru"),
                    effective, emptyList())
                lesson(mission, FULL_VERSION, key, scene, reading, audio).copy(playLimit = limit)
            }
            check.checkField(lessons.size == 2 && lessons.first().variantId == "base" &&
                lessons.distinctBy { it.variantId } == lessons, "variants")
            Section(lessons)
        }
    }
    pack.checkField(clips.keys == used, "lesson_audio")
    return previous + added
}

private val sceneReferences = setOf("A2.07.08", "A2.10.08", "B1.04.08", "B1.08.08", "B1.09.08")

private fun JsonObject.lines(field: String) = objects(field).map {
    Line(it.string("speaker"), it.string("text_de"))
}

private fun JsonObject.fields(id: String, example: String?): WritingFields {
    val rows = objects("fields")
    val fields = rows.map { WritingField(it.string("id"), it.string("label_de")) }
    val form = WritingFields(fields)
    if (fields.distinctBy { it.key } != fields ||
        form.format(rows.associate { it.string("id") to it.string("example_de") }) != example)
        invalid(id, "fields")
    return form
}

private val token = Regex("""[^\s\p{Z}]+""")
fun wordCount(text: String) = token.findAll(text).count { part -> part.value.any { it.isLetterOrDigit() } }

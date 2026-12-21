package de.adly

import kotlinx.serialization.json.*

const val CITY_ASSET = "course/Adly_05.json"
const val CITY_VERSION = "05.1"

data class Catalog(val sections: List<Section>, val practice: DailyContent?,
    val game: Courtyard? = null, val issue: String? = null, val practiceIssue: String? = null)

private fun Throwable.locationOr(path: String) = (this as? CourseError)?.location ?: path

internal fun Course.cityCatalog(asset: (String) -> String): Catalog {
    val pilot = pilot(asset(PILOT_ASSET))
    val original = runCatching {
        readDaily(asset(DAILY_ASSET), this, pilot).withPronunciation(pilot, asset)
    }
    val pack: JsonObject
    val sections: List<Section>
    try {
        pack = Json.parseToJsonElement(asset(CITY_ASSET)).jsonObject
        sections = citySections(pack, pilot)
    } catch (e: Exception) {
        return Catalog(pilot, original.getOrNull(), issue = e.locationOr(CITY_ASSET),
            practiceIssue = original.exceptionOrNull()?.locationOr(DAILY_ASSET))
    }
    val game = runCatching { courtyard(pack.obj("bonus_finish"), sections) }
    val practice = original.mapCatching { old ->
        val merged = readDaily(asset(DAILY_ASSET), this, sections, pack)
        val newIds = merged.topics.keys - old.topics.keys
        merged.copy(topics = merged.topics + old.topics).withCityAudio(sections, pack, newIds)
    }
    val phonetics = practice.getOrNull()?.topics?.values?.filter {
        it.category == "phonetics" && it.id !in original.getOrNull()?.topics.orEmpty()
    }
    val audioIssue = if (phonetics != null && runCatching {
        pack.objects("pronunciation").map { it.string("rule_id") }.sorted()
    }.getOrNull() != phonetics.map { it.id }.sorted()) "$CITY_ASSET · pronunciation" else null
    return Catalog(sections, practice.getOrNull(), game.getOrNull(),
        game.exceptionOrNull()?.locationOr("hof8") ?: audioIssue,
        practice.exceptionOrNull()?.locationOr(CITY_ASSET))
}

private fun Course.citySections(pack: JsonObject, pilot: List<Section>): List<Section> {
    pack.checkField(pack.string("version") == CITY_VERSION && pack.string("base_version") == version &&
        pack.string("addon_revision") == revision && pack.string("pilot_revision") == "03.1" &&
        pilot.all { it.first.revision == pack.string("pilot_revision") } &&
        pack.string("daily_version") == DAILY_VERSION && pack.string("grammar_audio_version") == "04R.1", "version")
    val route = pack.strings("route")
    val stagesOnRoute = listOf("A0", "A1").map { level -> stages.single { it.id == level } }
    val expected = stagesOnRoute.flatMap { stage -> stage.modules.map { it.id } + "${stage.id}.check" }
    pack.checkField(route == expected && route.take(pilot.size) == pilot.map { it.id }, "route")
    val modules = stagesOnRoute.flatMap { it.modules }.associateBy { it.id }
    val prompts = pack.obj("prompt_overrides_ru")
    val questions = pack.obj("phonetics_questions_ru")
    val clips = pack.obj("lesson_audio")
    val used = mutableSetOf<String>()
    fun verifyAudio(id: String, lines: List<String>) {
        val records = clips.objects(id)
        if (lines.size != records.size || !used.add(id)) invalid(id, "lesson_audio")
        records.forEachIndexed { index, row ->
            if (row.string("text_de") != lines[index] || row.string("path") != clip(id, index))
                invalid(id, "lesson_audio[$index]")
        }
    }
    val added = route.drop(pilot.size).map { id ->
        val lesson = if (id == "A1.check") {
            val check = checkpoints.single { it.stage == "A1" }
            val source = check.sources
            val scene = source.objects("listening_de").map { Line(it.string("speaker"), it.string("text_de")) }
            verifyAudio(id, scene.map { it.text })
            val mission = Mission(id, source.string("title_ru"), source.string("instructions_ru"),
                check.tasks, emptyList())
            lesson(mission, CITY_VERSION, "lina", scene, source.string("reading_de"), id)
        } else {
            val mission = modules[id] ?: invalid(id, "module")
            val tasks = mission.tasks.map { task ->
                val data = task.source
                when (task.type) {
                    "listen" -> {
                        verifyAudio(task.id, data.objects("script_de").map { it.string("text_de") })
                        task
                    }
                    "phonetics" -> {
                        val phrases = data.strings("script_de")
                        verifyAudio(task.id, phrases)
                        val prompt = if (task.id == "A1.10.03") prompts.string(task.id) else data.string("prompt_ru")
                        task.copy(revisedContent = Phonetics(prompt, phrases, questions.string(task.id)))
                    }
                    else -> task
                }
            }
            val base = lesson(mission.copy(tasks = tasks), CITY_VERSION)
            base.copy(exercises = base.exercises.map {
                if (it.type == "order") it.copy(instruction = prompts.string(it.id)) else it
            })
        }
        Section(listOf(lesson))
    }
    val tasks = added.flatMap { it.first.exercises }
    pack.checkField(used == clips.keys, "lesson_audio")
    pack.checkField(questions.keys == tasks.filter { it.type == "phonetics" }.map { it.id }.toSet(),
        "phonetics_questions_ru")
    pack.checkField(prompts.keys == tasks.filter { it.type == "order" }.map { it.id }.toSet() + "A1.10.03",
        "prompt_overrides_ru")
    return pilot + added
}

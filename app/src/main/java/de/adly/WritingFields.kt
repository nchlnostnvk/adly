package de.adly

data class WritingField(
    val key: String,
    val label: String,
    val numeric: Boolean = false,
    val required: Boolean = true,
    val includeLabel: Boolean = true,
)

// Order in this list is also the keyboard and comparison order.
data class WritingFields(val fields: List<WritingField>) {
    fun complete(values: Map<String, String>) = fields.all {
        !it.required || !values[it.key].isNullOrBlank()
    }

    fun format(values: Map<String, String>) = fields.joinToString("\n") { field ->
        val value = values[field.key].orEmpty().trim()
        if (field.includeLabel) field.label + " " + value.removePrefix(field.label).trimStart()
        else value
    }

    // Only course examples and pre-03R drafts use the old sentence format.
    fun parse(text: String): Map<String, String>? {
        if (fields.size == 1) {
            val field = fields.single()
            val value = if (text.startsWith(field.label)) text.removePrefix(field.label).trimStart() else text
            return mapOf(field.key to value)
        }
        val lines = text.trim().split(Regex("""\.\s+|\r?\n"""), limit = fields.size)
        if (lines.size != fields.size) return null
        return fields.zip(lines).associate { (field, line) ->
            val part = line.trim()
            if ('\n' in part || ':' in part.removePrefix(field.label)) return null
            val value = if (field.includeLabel) {
                if (!part.startsWith(field.label)) return null
                part.removePrefix(field.label).removeSuffix(".").trim()
            } else part
            if (value.isBlank()) return null
            field.key to value
        }
    }

    fun restore(step: Step): Step {
        if (step.done || step.values.isNotEmpty() || step.previousDraft != null || step.draft.isEmpty()) return step
        val values = parse(step.draft)
        return if (values != null && complete(values)) step.copy(values = values, draft = format(values))
        else step.copy(previousDraft = step.draft)
    }
}

internal fun Writing.withForm(taskId: String): Writing {
    val name = WritingField("name", "Name:")
    val fields = when (taskId) {
        "A1.01.08" -> listOf(name, WritingField("city", "Wohnort:"))
        "A0.check.6" -> listOf(name, WritingField("table", "Tisch:", numeric = true),
            WritingField("farewell", "Прощание", includeLabel = false))
        "A0.02.08" -> listOf(name)
        "A0.03.08" -> listOf(WritingField("code", "Code:"))
        else -> return this
    }
    val form = WritingFields(fields)
    val formatted = examples.map { form.format(form.parse(it) ?: invalid(taskId, "example_de")) }
    return copy(form = form, examples = formatted, prompt = if (taskId == "A1.01.08")
        "Ева родом из Вены и сейчас живёт в Кёльне. Заполни её анкету" else prompt)
}

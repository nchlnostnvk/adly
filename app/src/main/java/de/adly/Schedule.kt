package de.adly

import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import kotlinx.serialization.Serializable

fun Clock.day(): Long = LocalDate.now(this).toEpochDay()

data class Streak(val current: Int, val best: Int)

fun streak(days: Set<Long>, today: Long): Streak {
    var previous: Long? = null
    var length = 0
    var best = 0
    var current = 0
    for (date in days.sorted()) {
        length = if (previous == date - 1) length + 1 else 1
        best = maxOf(length, best)
        if (date in today - 1..today) current = length
        previous = date
    }
    return Streak(current, best)
}

@Serializable enum class Direction { DE_RU, RU_DE }
enum class Grade { AGAIN, HARD, GOOD, EASY }

@Serializable
data class Card(val word: String, val direction: Direction, val due: Long, val level: Int = 0) {
    val key get() = "$word/$direction"
    fun rate(grade: Grade, day: Long, intervals: List<Int>): Card {
        if (grade == Grade.AGAIN) return copy(level = 0, due = day + 1)
        if (day < due) return this
        val next = (level + when (grade) {
            Grade.EASY -> 2
            Grade.GOOD -> 1
            else -> 0
        }).coerceAtMost(intervals.lastIndex)
        return copy(level = next, due = day + intervals[next])
    }
}

@Serializable
data class Debt(val task: String, val variant: String?, val due: Long, val card: String? = null,
    val remaining: Int? = null, val error: Boolean = false, val hint: Boolean = false,
    val self: Boolean = false, val checks: Set<String> = emptySet()) {
    val key get() = card ?: "$task/${variant.orEmpty()}"
    fun ready(day: Long) = remaining == 0 || due <= day
}

@Serializable
data class Review(val key: String, val card: Card?, val debt: Debt?, val extra: Boolean = false)

@Serializable
data class Training(val queue: List<Review>, val index: Int = 0, val flipped: Boolean = false,
    val session: Session? = null, val id: String = UUID.randomUUID().toString()) {
    val item get() = queue[index]
    val key get() = "$id/$index/$flipped/${session?.commandKey}"
}

@Serializable
data class Schedule(
    val cards: Map<String, Card> = emptyMap(),
    val debts: Map<String, Debt> = emptyMap(),
    val days: Set<Long> = emptySet(),
    val training: Training? = null,
    val running: Boolean = false,
    val article: String? = null,
    val mini: Step? = null,
) {
    fun learn(word: String, due: Long): Schedule {
        val added = Direction.entries.map { Card(word, it, due) }.filter { it.key !in cards }
        return copy(cards = cards + added.associateBy { it.key })
    }

    fun assign(reason: Debt): Schedule {
        val prior = debts[reason.key]
        val merged = if (prior == null) reason else reason.copy(
            remaining = prior.remaining ?: reason.remaining,
            error = prior.error || reason.error, hint = prior.hint || reason.hint,
            self = prior.self || reason.self, checks = prior.checks + reason.checks)
        return copy(debts = debts + (reason.key to merged))
    }

    fun complete(task: String, block: Boolean, day: Long) = copy(
        days = if (block) days + day else days,
        debts = debts.mapValues { (_, d) ->
            if (task != d.task && (d.remaining ?: 0) > 0) d.copy(remaining = d.remaining!! - 1) else d
        })

    fun due(day: Long): List<Review> {
        val pending = debts.values.filter { it.ready(day) }
            .sortedWith(compareBy<Debt> { !it.error }.thenBy { it.due })
            .map { Review(it.key, cards[it.key], it) }
        return pending + cards.values.filter { it.due <= day && debts[it.key]?.ready(day) != true }
            .sortedBy { it.due }.map { Review(it.key, it, null) }
    }

    fun settle(key: String, day: Long, success: Boolean): Schedule {
        val debt = debts[key] ?: return this
        if (!debt.ready(day)) return this
        return copy(debts = if (success && day >= debt.due) debts - key
            else debts + (key to debt.copy(remaining = null, due = if (success) debt.due else day + 1)))
    }

    fun advance(day: Long): Schedule {
        val t = training ?: return this
        return if (t.index == t.queue.lastIndex) copy(training = null, running = false, days = days + day)
            else copy(training = t.copy(index = t.index + 1, flipped = false, session = null))
    }

    fun rate(expected: String, grade: Grade, day: Long, intervals: List<Int>): Schedule {
        val t = training ?: return this
        if (!running || !t.flipped || t.key != expected) return this
        val item = t.item
        val card = cards[item.key] ?: return this
        val again = grade == Grade.AGAIN
        val queue = if (again && !item.extra) t.queue + item.copy(extra = true) else t.queue
        val updated = if (item.extra && !again) card else card.rate(grade, day, intervals)
        return settle(item.key, day, !again).copy(cards = cards + (item.key to updated),
            training = t.copy(queue = queue)).advance(day)
    }
}

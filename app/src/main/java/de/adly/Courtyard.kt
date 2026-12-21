package de.adly

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.random.Random

data class Move(val label: String, val target: String)
data class Scene(val title: String, val source: String, val text: String, val goal: String, val actions: List<Move>)
data class Courtyard(val id: String, val title: String, val unlock: String, val entry: String,
    val scenes: Map<String, Scene>, val hints: Map<String, Move>, val finish: String, val replay: String,
    val puzzle: ReplyTiles, val example: String) {
    val branches get() = scenes.getValue("route").actions.associate { it.target to it.label }
}

// The base parser already checks reachability in both directions, including nested retries.
fun Course.courtyard(final: JsonObject, sections: List<Section>): Courtyard {
    val id = bonus.string("id")
    val unlock = bonus.string("after_module")
    val end = bonus.obj("finish")
    bonus.checkField(id == "hof8" && unlock == "A1.08" && sections.any { it.id == unlock }, "after_module")
    final.checkField(final.string("id") == "$id.${end.string("id")}", "id")
    val puzzle = final.replacement().revisedContent as? ReplyTiles ?: invalid(id, "bonus_finish")
    val example = end.string("example_de")
    final.checkField(puzzle.pick == 5 && puzzle.orders.any { order -> order.joinToString(" ") { puzzle.tiles[it] } == example },
        "accepted_orders")
    val hints = mutableMapOf<String, Move>()
    val nodes = bonus.objects("nodes").associateBy { it.string("id") }
    val scenes = nodes.mapValues { (key, node) ->
        val actions = node.objects("actions").map { Move(it.string("label"), it.string("target")) }
        node.checkField(actions.distinctBy { it.label } == actions, "actions")
        val retry = if ("retry" in node) node.obj("retry") else null
        if (retry != null) hints[retry.string("id")] = Move(retry.string("hint_ru"), retry.string("target"))
        val step = node.number(node["step"], "step")
        val forward = actions.filter { it.target != retry?.string("id") }
        node.checkField(forward.size == (if (key == "route") 2 else 1) && forward.all { action ->
            val next = nodes[action.target]
            if (next != null) next.number(next["step"], "step") == step + 1
            else action.target == end.string("id") && step == 5
        }, "target")
        Scene(node.string("title_ru"), node.string("source_ru"), node.string("stimulus_de"),
            node.string("goal_ru"), actions)
    }
    val game = Courtyard(id, bonus.string("title_ru"), unlock, bonus.string("entry"), scenes, hints,
        end.string("id"), end.string("target"), puzzle, example)
    bonus.checkField(game.entry == "time" && game.branches.keys == setOf("cafe", "garden"), "route")
    return game
}

sealed interface GameAction : Action {
    data object Enter : GameAction
    data object Replay : GameAction
    data object Return : GameAction
    data class Choose(val index: Int) : GameAction
}

@Serializable
data class GameProgress(val node: String, val active: Boolean = false, val branch: String? = null,
    val completed: Set<String> = emptySet(), val mistakes: Int = 0, val answer: Step? = null,
    val moves: Int = 0) {
    val won get() = answer?.done == true
}

data class GameState(val game: Courtyard, val progress: GameProgress, val saved: BonusRecord? = null)

fun Courtyard.play(p: GameProgress, action: Action, random: Random = Random.Default): GameProgress {
    if (!p.active) return if (action == GameAction.Enter) p.copy(active = true) else p
    if (action == Action.Back) return p.copy(active = false)
    if (p.won) return if (action == GameAction.Replay)
        GameProgress(replay, active = true, completed = p.completed) else p
    val hint = hints[p.node]
    if (hint != null) return if (action == GameAction.Return) p.copy(node = hint.target) else p
    if (p.node == finish) {
        val step = checkNotNull(p.answer)
        if (step.wrong) return if (action == Action.Retry) p.copy(answer = step.copy(wrong = false)) else p
        val updated = puzzle.changeTiles(step, action)
        return p.copy(answer = updated, mistakes = p.mistakes + if (updated.wrong) 1 else 0,
            completed = if (updated.done) p.completed + checkNotNull(p.branch) else p.completed)
    }
    if (action !is GameAction.Choose) return p
    val target = scenes.getValue(p.node).actions.getOrNull(action.index)?.target ?: return p
    return p.copy(node = target, branch = if (p.node == "route") target else p.branch,
        mistakes = p.mistakes + if (target in hints) 1 else 0,
        answer = if (target == finish) Step(order = puzzle.tiles.indices.shuffled(random)) else null)
}

fun Courtyard.restore(row: BonusRecord?): GameState {
    val p = row?.let { Json.decodeFromString<GameProgress>(it.payload) } ?: GameProgress(entry)
    if (p.node !in scenes && p.node !in hints && p.node != finish ||
        p.branch != null && p.branch !in branches || !branches.keys.containsAll(p.completed) ||
        (p.node == finish) != (p.answer != null)) invalid(id, "progress")
    p.answer?.let {
        if (p.branch == null || it.order.sorted() != puzzle.tiles.indices.toList() ||
            it.sequence.distinct() != it.sequence || it.sequence.any { i -> i !in it.order } ||
            it.sequence.size > puzzle.pick || it.insertAt != null && it.insertAt !in 0..it.sequence.size ||
            it.result && (it.sequence.size != puzzle.pick || puzzle.grade(it.sequence) != it.done))
            invalid(id, "answer")
    }
    return GameState(this, p, row)
}

fun GameState.apply(dao: ProgressDao, action: Action): GameState {
    val next = game.play(progress, action)
    if (next == progress) return this
    val row = BonusRecord(game.id, Json.encodeToString(next.copy(moves = progress.moves + 1)))
    return game.restore(dao.commitBonus(saved, row))
}

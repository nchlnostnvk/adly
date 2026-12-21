package de.adly

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun GameOffer(state: GameState, send: Send) = Panel(mint) {
    Text(stringResource(R.string.optional_game), color = teal, style = MaterialTheme.typography.labelLarge)
    Text(state.game.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    val p = state.progress
    Paths(state)
    Secondary(when {
        p.won -> R.string.view_game
        state.saved != null -> R.string.resume_game
        else -> R.string.start_game
    }) { send(GameAction.Enter) }
}

@Composable
private fun Paths(state: GameState) {
    val p = state.progress
    if (p.completed.isNotEmpty()) Text(stringResource(R.string.paths_done,
        p.completed.joinToString(", ") { state.game.branches.getValue(it) }))
    p.branch?.let { Text(stringResource(R.string.path_taken, state.game.branches.getValue(it)), color = teal) }
}

@Composable
fun GamePage(state: GameState, send: Send) {
    val game = state.game
    val p = state.progress
    val hint = game.hints[p.node]
    val answer = p.answer
    key(p.node, answer?.result) {
        Page {
            Header(game.title, send)
            when {
                p.won -> {
                    Eagle(Modifier.size(112.dp), R.drawable.eagle_success)
                    Title(stringResource(R.string.game_done))
                    Panel(mint) {
                        Text(game.example, style = MaterialTheme.typography.titleLarge)
                        Paths(state)
                        Text(stringResource(R.string.game_errors, p.mistakes))
                    }
                    if (p.completed.size < game.branches.size) Text(stringResource(R.string.other_path))
                    PrimaryButton(R.string.play_again, guard = true) { send(GameAction.Replay) }
                    Secondary(R.string.go_home) { send(Action.Back) }
                }
                hint != null -> {
                    Eagle(Modifier.size(96.dp), R.drawable.eagle_support)
                    Panel(warm) { Announcement(hint.label) }
                    PrimaryButton(R.string.return_to_move, guard = true) { send(GameAction.Return) }
                }
                answer != null && answer.wrong -> {
                    Title(stringResource(R.string.incorrect))
                    val selected = answer.sequence.map { game.puzzle.tiles[it] }
                    Panel(warm) {
                        Text(stringResource(R.string.your_answer, selected.joinToString(" ")))
                        val expected = game.puzzle.orders.first()
                        if (expected[2] !in answer.sequence) Text(stringResource(R.string.game_time))
                        if (expected[3] !in answer.sequence) Text(stringResource(R.string.game_owner))
                        Text(game.puzzle.explanation)
                    }
                    Panel(mint) {
                        Text(stringResource(R.string.example), color = teal)
                        Text(game.example)
                    }
                    PrimaryButton(R.string.edit_reply, guard = true) { send(Action.Retry) }
                }
                answer != null -> ReplyForm(game.puzzle, answer, send)
                else -> {
                    val scene = game.scenes.getValue(p.node)
                    Title(scene.title)
                    Panel(mint) {
                        Text(scene.source, color = teal, fontWeight = FontWeight.Bold)
                        Text(scene.text, style = MaterialTheme.typography.titleLarge)
                    }
                    Text(scene.goal)
                    scene.actions.forEachIndexed { index, move ->
                        OutlinedButton({ send(GameAction.Choose(index)) },
                            Modifier.fillMaxWidth().heightIn(min = 56.dp), shape = rounded) {
                            Text(move.label, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }
        }
    }
}

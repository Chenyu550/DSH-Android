package io.github.jackwener.dsh.core.session

import io.github.jackwener.dsh.core.capability.Card

/**
 * Where a turn's result cards show (docs/RESULT-CARDS.md §4). A run of calls about the same thing shows only its
 * last card (five screen reads, one card; the same setting changed twice, the final value). While the turn runs
 * every card sits under its call; once it ended, the outcome cards ([Card.isOutcome]) gather under the answer and
 * the process keeps the others.
 */
object CardRules {
    /** What a card is about: cards of one subject in a row collapse into the last. */
    private fun subject(t: Block.Tool): String = when (val c = t.card) {
        is Card.File -> "file:" + c.path
        is Card.Change -> "change:" + t.name + ":" + c.item
        // Each message, event or hand-off is its own outcome.
        is Card.Event, is Card.Message, is Card.Screen -> "call:" + t.callId
        else -> "tool:" + t.name
    }

    /** The calls of [tools] (a turn's, in order) whose card shows: the last of each run of the same subject. */
    fun shown(tools: List<Block.Tool>): List<Block.Tool> {
        val carded = tools.filter { it.card != null }
        return carded.filterIndexed { i, t -> i == carded.lastIndex || subject(carded[i + 1]) != subject(t) }
    }

    /** Calls whose card shows under their row in the process. */
    fun inline(turn: Turn): Set<String> {
        val running = turn.status == TurnStatus.Running
        return shown(turn.blocks.filterIsInstance<Block.Tool>()).filter { running || it.card?.isOutcome != true }.mapTo(HashSet()) { it.callId }
    }

    /**
     * The outcome cards gathered under a finished turn's answer: the last per subject over the whole turn
     * (a value changed twice shows once), in the order they happened.
     */
    fun outcomes(turn: Turn): List<Block.Tool> {
        if (turn.status == TurnStatus.Running) return emptyList()
        val tools = turn.blocks.filterIsInstance<Block.Tool>().filter { it.card?.isOutcome == true }
        val last = tools.associateBy(::subject)
        return tools.filter { last[subject(it)] === it }
    }
}

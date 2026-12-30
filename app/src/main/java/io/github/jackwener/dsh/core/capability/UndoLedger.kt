package io.github.jackwener.dsh.core.capability

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * How to put back what a Change card's call changed (docs/RESULT-CARDS.md §3), kept per call. The only
 * card action that changes the phone, so it is narrow: it restores the one item that same call changed,
 * only after its turn ended and for [WINDOW_MS] after that, and only while the item still holds the value
 * the call left (someone else changed it since → refused). In memory: after a restart there is nothing to undo.
 */
@Singleton
class UndoLedger @Inject constructor() {
    /**
     * [read]: the item's current value, comparable with [expected] (what the call left); [restore]: puts the
     * old value back. [label]: the item as the card names it, [from] / [to]: the old and new values shown.
     */
    class Entry(
        val tool: String,
        val label: String,
        val from: String,
        val to: String,
        val expected: String,
        val read: suspend () -> String?,
        val restore: suspend () -> Unit,
        val recordedAt: Long = System.currentTimeMillis(),
    )

    sealed interface Outcome {
        data class Done(val entry: Entry) : Outcome
        /** Nothing recorded for the call (another process, or too old). */
        data object Gone : Outcome
        /** The turn still runs: the model may still be acting on it. */
        data object TooEarly : Outcome
        data object Expired : Outcome
        /** The item no longer holds what the call left: [current]. */
        data class Changed(val current: String?) : Outcome
        data class Failed(val message: String) : Outcome
    }

    private val entries = ConcurrentHashMap<String, Entry>()
    private fun key(sessionId: String, callId: String) = "$sessionId\u0000$callId"

    fun record(call: CallContext, entry: Entry) {
        if (call.sessionId.isEmpty() || call.callId.isEmpty()) return
        prune(entry.recordedAt)
        entries[key(call.sessionId, call.callId)] = entry
    }

    fun has(sessionId: String, callId: String) = entries.containsKey(key(sessionId, callId))

    /**
     * Undoes [callId]'s change. [turnEnd]: when its turn ended (null while it runs). The entry is used up
     * by a successful undo; a refusal keeps it (the user may retry once the turn ends).
     */
    suspend fun undo(sessionId: String, callId: String, turnEnd: Long?, now: Long = System.currentTimeMillis()): Outcome {
        val k = key(sessionId, callId)
        val e = entries[k] ?: return Outcome.Gone
        when (window(turnEnd, now)) {
            Window.Running -> return Outcome.TooEarly
            Window.Closed -> { entries.remove(k); return Outcome.Expired }
            Window.Open -> {}
        }
        val current = runCatching { e.read() }.getOrElse { return Outcome.Failed(it.message ?: it.javaClass.simpleName) }
        if (current != e.expected) return Outcome.Changed(current)
        runCatching { e.restore() }.onFailure { return Outcome.Failed(it.message ?: it.javaClass.simpleName) }
        entries.remove(k)
        return Outcome.Done(e)
    }

    /** Drops entries no turn could still undo (a turn that ran for hours still gets its window). */
    private fun prune(now: Long) { entries.entries.removeIf { now - it.value.recordedAt > KEEP_MS } }

    enum class Window { Running, Open, Closed }

    companion object {
        /** How long after its turn ended a change can be undone. */
        const val WINDOW_MS = 10 * 60_000L
        private const val KEEP_MS = 6 * 60 * 60_000L

        fun window(turnEnd: Long?, now: Long): Window = when {
            turnEnd == null -> Window.Running
            now - turnEnd > WINDOW_MS -> Window.Closed
            else -> Window.Open
        }
    }
}

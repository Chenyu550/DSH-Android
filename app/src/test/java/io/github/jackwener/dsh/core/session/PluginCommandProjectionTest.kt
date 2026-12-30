package io.github.jackwener.dsh.core.session

import io.github.jackwener.dsh.core.engine.RpcJson
import io.github.jackwener.dsh.core.extensions.PluginCommand
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** #100: a plugin's "/" commands in the conversation, and what a rewind takes back from it. */
class PluginCommandProjectionTest {
    private fun ev(seq: Long, type: String, json: String, time: Long = seq * 1000) =
        LoggedEvent(seq, type, time, RpcJson.parseToJsonElement(json) as JsonObject)

    /** One prompt and its reply, as dsh logs them (inbox entry, turn, message, reply, end). */
    private fun turn(first: Long, n: Int, text: String) = listOf(
        ev(first, "agent/inbox/spliced", """{"target":"next-turn","inserted":[{"id":"m$n"}]}"""),
        ev(first + 1, "turn/start", """{"turn":$n}"""),
        ev(first + 2, "user/message", """{"id":"m$n","source":{"kind":"user"},"content":[{"type":"text","text":"$text"}]}"""),
        ev(first + 3, "assistant/message", """{"message":{"content":[{"type":"text","text":"reply $n"}]},"usage":{"inputTokens":100,"outputTokens":10}}"""),
        ev(first + 4, "turn/end", """{"turn":$n,"reason":{"kind":"completed"}}"""),
    )

    private fun run(seq: Long, id: String, name: String, args: String) =
        ev(seq, "command/run", """{"commandId":"$id","name":"$name","args":"$args","source":{"kind":"user"}}""")
    private fun done(seq: Long, id: String, kind: String, text: String) =
        ev(seq, "command/done", """{"commandId":"$id","kind":"$kind","text":"$text"}""")

    @Test fun `the command line and its answer are an entry of their own`() {
        val events = turn(0, 1, "hello") + run(5, "cmd-1", "rewind", "") + done(6, "cmd-1", "success", "1. hello")
        val conv = Projector.conversation(events, running = false)
        assertEquals(2, conv.turns.size)
        val cmd = conv.turns[1]
        assertEquals("/rewind", cmd.user?.text)
        assertNull("not a message of the conversation: no edit / retry / fork", cmd.user?.messageId)
        assertEquals(Block.Command("c5", "cmd-1", CommandState.Done, "1. hello"), cmd.command)
    }

    @Test fun `a command still running, a failed one, and one the engine never ran`() {
        val events = listOf(run(0, "a", "echo", " hi"), done(1, "a", "error", "nope"), run(2, "b", "slow", ""),
            ev(-5, "app/command", """{"line":"/echo x","error":"engine failed to start"}"""))
        val turns = Projector.conversation(events, running = false).turns
        assertEquals(listOf("/echo hi", "/slow", "/echo x"), turns.map { it.user?.text })
        assertEquals(listOf(CommandState.Failed, CommandState.Running, CommandState.Failed), turns.map { it.command?.state })
        assertEquals("engine failed to start", turns[2].command?.text)
    }

    @Test fun `a command sent while a turn runs is listed after that turn`() {
        val events = listOf(
            ev(0, "turn/start", """{"turn":1}"""),
            ev(1, "user/message", """{"id":"m1","source":{"kind":"user"},"content":[{"type":"text","text":"work"}]}"""),
            run(2, "c", "echo", " x"),
            done(3, "c", "success", "x"),
            ev(4, "assistant/message", """{"message":{"content":[{"type":"text","text":"done"}]}}"""),
            ev(5, "turn/end", """{"turn":1,"reason":{"kind":"completed"}}"""),
        )
        val turns = Projector.conversation(events, running = false).turns
        assertEquals(listOf("work", "/echo x"), turns.map { it.user?.text })
        assertEquals("done", turns[0].reply?.text)
        assertEquals(TurnStatus.Completed, turns[0].status)
    }

    @Test fun `a rewind's empty replacement takes its range out of the conversation`() {
        // Two exchanges, then /rewind 1: an empty marker replaces the second prompt through its reply.
        val events = turn(0, 1, "first") + turn(5, 2, "second") + run(10, "r", "rewind", " 1") +
            ev(11, "user/message", """{"id":"rewind-x","source":{"kind":"user"},"content":[],"$SURFACE_OP_KEY":{"op":"replace","startSeq":7,"endSeq":8}}""") +
            done(12, "r", "success", "rewound") + turn(13, 3, "third")
        val conv = Projector.conversation(events, running = false)
        assertEquals(listOf("first", "/rewind 1", "third"), conv.turns.map { it.user?.text })
        assertEquals(CommandState.Done, conv.turns[1].command?.state)
        // What the taken-back reply cost still counts.
        assertEquals(330L, conv.usage.input + conv.usage.output)
    }

    @Test fun `an empty assistant marker removes too, and a compaction (with content) removes nothing`() {
        val marker = ev(10, "assistant/message", """{"message":{"content":[]},"$SURFACE_OP_KEY":{"op":"replace","startSeq":2,"endSeq":8}}""")
        val removed = Projector.conversation(turn(0, 1, "first") + turn(5, 2, "second") + marker, running = false)
        assertEquals(emptyList<String?>(), removed.turns.map { it.user?.text })

        val summary = ev(10, "user/message", """{"source":{"kind":"compaction"},"content":[{"type":"text","text":"summary"}],"$SURFACE_OP_KEY":{"op":"replace","startSeq":2,"endSeq":8}}""")
        val kept = Projector.conversation(turn(0, 1, "first") + turn(5, 2, "second") + summary, running = false)
        assertEquals(listOf("first", "second"), kept.turns.map { it.user?.text })
    }

    @Test fun `rewind with step-start, runtime-context, unlogged boundary seqs, and partial purge leaves no ghost turn`() {
        // Real dsh turns emit runtime-context + step/start between turn/start and assistant/message,
        // and replace boundaries may point to seqs filtered out of the DB log.
        val realTurn1 = listOf(
            ev(0, "agent/inbox/spliced", """{"target":"next-turn","inserted":[{"id":"m1"}]}"""),
            ev(1, "turn/start", """{"turn":1}"""),
            ev(2, "user/message", """{"id":"ctx1","source":{"kind":"runtime-context"},"content":[{"type":"text","text":"tz"}]}"""),
            ev(3, "user/message", """{"id":"m1","source":{"kind":"user"},"content":[{"type":"text","text":"first"}]}"""),
            ev(4, "step/start", """{"turn":1,"step":1}"""),
            ev(5, "assistant/message", """{"message":{"content":[{"type":"text","text":"reply 1"}]}}"""),
            ev(6, "step/end", """{"turn":1,"step":1}"""),
            ev(7, "turn/end", """{"turn":1,"reason":{"kind":"completed"}}"""),
        )
        val realTurn2 = listOf(
            ev(10, "agent/inbox/spliced", """{"target":"next-turn","inserted":[{"id":"m2"}]}"""),
            ev(11, "turn/start", """{"turn":2}"""),
            ev(12, "user/message", """{"id":"ctx2","source":{"kind":"runtime-context"},"content":[{"type":"text","text":"tz"}]}"""),
            ev(13, "user/message", """{"id":"m2","source":{"kind":"user"},"content":[{"type":"text","text":"second"}]}"""),
            ev(14, "step/start", """{"turn":2,"step":1}"""),
            ev(15, "assistant/message", """{"message":{"content":[{"type":"text","text":"reply 2"}]}}"""),
            ev(16, "step/end", """{"turn":2,"step":1}"""),
            ev(17, "turn/end", """{"turn":2,"reason":{"kind":"completed"}}"""),
        )
        // Rewind turn 2: startSeq=13 (user/message), endSeq=15 (assistant/message). Turn 2's turn/start,
        // runtime-context, step/start, step/end, turn/end must all be absorbed without leaving a ghost turn.
        val rewind2 = listOf(
            run(20, "r1", "rewind", " 1"),
            ev(21, "user/message", """{"id":"rw1","source":{"kind":"user"},"content":[],"$SURFACE_OP_KEY":{"op":"replace","startSeq":13,"endSeq":15}}"""),
            done(22, "r1", "success", "rewound"),
        )
        val afterTailRewind = Projector.conversation(realTurn1 + realTurn2 + rewind2, running = false)
        assertEquals(listOf("first", "/rewind 1"), afterTailRewind.turns.map { it.user?.text })
        assertEquals(listOf(TurnStatus.Completed, TurnStatus.Completed), afterTailRewind.turns.map { it.status })

        // Non-tail partial purge with unlogged boundary seqs (startSeq=2..endSeq=6 where seq 2 is ctx and
        // seq 6 is step/end): must remove turn 1 cleanly while keeping turn 2 intact.
        val unloggedBoundaryPurge = ev(30, "user/message", """{"id":"rw2","source":{"kind":"user"},"content":[],"$SURFACE_OP_KEY":{"op":"replace","startSeq":2,"endSeq":6}}""")
        val afterPartial = Projector.conversation(
            realTurn1.filterNot { it.seq == 2L || it.seq == 6L } + realTurn2 + unloggedBoundaryPurge,
            running = false,
        )
        assertEquals(listOf("second"), afterPartial.turns.map { it.user?.text })
        assertEquals("reply 2", afterPartial.turns.single().reply?.text)
    }

    @Test fun `a marker's seqs follow the log's offset`() {
        val op = Surface.shifted(RpcJson.parseToJsonElement("""{"op":"replace","startSeq":3,"endSeq":9}""") as JsonObject, 20)
        assertEquals(JsonPrimitive(23L), op["startSeq"])
        assertEquals(JsonPrimitive(29L), op["endSeq"])
        assertEquals(JsonPrimitive("replace"), op["op"])
    }

    @Test fun `command names as dsh parses them`() {
        assertEquals("rewind", PluginCommand.nameOf("/rewind"))
        assertEquals("rewind", PluginCommand.nameOf("  /rewind 2 --code"))
        assertEquals("un-rewind_2", PluginCommand.nameOf("/un-rewind_2\nmore"))
        assertNull(PluginCommand.nameOf("/home/user/a.txt 看一下"))
        assertNull(PluginCommand.nameOf("/Rewind"))
        assertNull(PluginCommand.nameOf("rewind"))
        assertNull(PluginCommand.nameOf("/"))
    }
}

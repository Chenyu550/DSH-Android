package io.github.jackwener.dsh.core.session

import io.github.jackwener.dsh.core.capability.Card
import io.github.jackwener.dsh.core.capability.Cards
import io.github.jackwener.dsh.core.engine.RpcJson
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** docs/RESULT-CARDS.md: cards attach to their calls, the outcomes gather under the answer, undo notes reach the model only. */
class ResultCardsProjectionTest {
    private fun ev(seq: Long, type: String, json: String, time: Long = seq * 1000) = LoggedEvent(seq, type, time, RpcJson.parseToJsonElement(json) as JsonObject)
    private fun call(seq: Long, id: String, name: String, args: String = "{}") = ev(seq, "tool/call", """{"callId":"$id","name":"$name","arguments":${RpcJson.encodeToString(kotlinx.serialization.json.JsonPrimitive.serializer(), kotlinx.serialization.json.JsonPrimitive(args))}}""")
    private fun result(seq: Long, id: String, text: String = "ok", meta: String? = null) =
        ev(seq, "tool/result", """{"message":{"toolCallId":"$id","content":[{"type":"text","text":"$text"}]}${meta?.let { ""","meta":$it""" } ?: ""}}""")
    private fun card(seq: Long, id: String, c: Card) = ev(seq, CARD_EVENT, """{"callId":"$id","tool":"x","card":${Cards.encode(c)}}""")
    private fun user(seq: Long, text: String, note: String? = null) = ev(seq, "user/message",
        """{"source":{"kind":"user"},"content":[${note?.let { """{"type":"text","text":"$it"},""" } ?: ""}{"type":"text","text":"$text"}]}""")
    private val end = { seq: Long -> ev(seq, "turn/end", """{"turn":1,"reason":{"kind":"completed"}}""") }
    private val volume = Card.Change("媒体音量", "80%", "30%", undoable = true)

    @Test fun `a device card attaches to its call, even logged before the call (separate channels)`() {
        val events = listOf(
            ev(0, "turn/start", """{"turn":1}"""), user(1, "调大音量"),
            card(-5, "c1", volume), call(2, "c1", "volume_set"), result(3, "c1"),
            ev(4, "assistant/message", """{"message":{"content":[{"type":"text","text":"好了"}]}}"""), end(5),
        )
        val t = Projector.conversation(events, running = false).tool("c1")!!
        assertEquals(volume, t.card)
        assertFalse(t.undone)
    }

    @Test fun `an unknown card type leaves the plain row, and a stored card wins over a derived one`() {
        val events = listOf(
            ev(0, "turn/start", """{"turn":1}"""), call(1, "c1", "web_fetch", """{"url":"https://a.com"}"""),
            ev(-3, CARD_EVENT, """{"callId":"c1","tool":"web_fetch","card":{"type":"hologram"}}"""), result(2, "c1", "Fetched https://a.com (HTTP 200)"),
            call(3, "c2", "web_fetch", """{"url":"https://b.com"}"""), result(4, "c2", "Fetched https://b.com (HTTP 200)"), end(5),
        )
        val conv = Projector.conversation(events, running = false)
        assertNull(conv.tool("c1")!!.card)
        assertEquals("https://b.com", (conv.tool("c2")!!.card as Card.Link).url)
    }

    @Test fun `failed engine calls derive nothing`() {
        val events = listOf(ev(0, "turn/start", """{"turn":1}"""), call(1, "c1", "web_fetch", """{"url":"https://a.com"}"""),
            ev(2, "tool/result", """{"message":{"toolCallId":"c1","isError":true,"content":[{"type":"text","text":"HTTP 500"}]}}"""), end(3))
        assertNull(Projector.conversation(events, running = false).tool("c1")!!.card)
    }

    @Test fun `undo marks the card and its note goes in front of the next message only`() {
        val events = listOf(
            ev(0, "turn/start", """{"turn":1}"""), user(1, "调大音量"), call(2, "c1", "volume_set"), card(-9, "c1", volume), result(3, "c1"), end(4),
            ev(-8, UNDO_EVENT, """{"callId":"c1","tool":"volume_set","text":"已撤销","note":"volume_set: 媒体音量 was set back from 80% to 30%"}"""),
        )
        assertTrue(Projector.conversation(events, running = false).tool("c1")!!.undone)
        val note = CardNotes.pending(events)!!
        assertTrue(note.startsWith(CardNotes.PREFIX))
        assertTrue(note.contains("媒体音量 was set back from 80% to 30%"))
        // Once a message carried it, it is not pending any more — and the bubble shows only the user's words.
        val after = events + listOf(ev(5, "turn/start", """{"turn":2}"""), user(6, "谢谢", note = note))
        assertNull(CardNotes.pending(after))
        assertEquals("谢谢", Projector.conversation(after, running = true).turns.last().user!!.text)
    }

    @Test fun `outcomes gather under a finished answer, the rest stays with the process`() {
        val events = listOf(
            ev(0, "turn/start", """{"turn":1}"""), user(1, "x"),
            call(2, "r1", "device_status"), card(-20, "r1", Card.Facts("状态", emphasis = "80%")), result(3, "r1"),
            call(4, "r2", "device_status"), card(-19, "r2", Card.Facts("状态", emphasis = "79%")), result(5, "r2"),
            call(6, "v1", "volume_set"), card(-18, "v1", volume.copy(to = "50%")), result(7, "v1"),
            call(8, "v2", "volume_set"), card(-17, "v2", volume), result(9, "v2"),
            call(10, "a1", "alarm_set"), card(-16, "a1", Card.Event("起床", time = "07:30")), result(11, "a1"),
        )
        val running = Projector.conversation(events, running = true).turns.last()
        // Five screen reads, one card: a run of the same subject shows its last.
        assertEquals(setOf("r2", "v2", "a1"), CardRules.inline(running))
        assertTrue(CardRules.outcomes(running).isEmpty())
        val done = Projector.conversation(events + listOf(ev(12, "assistant/message", """{"message":{"content":[{"type":"text","text":"ok"}]}}"""), end(13)), running = false).turns.last()
        assertEquals(setOf("r2"), CardRules.inline(done))
        assertEquals(listOf("v2", "a1"), CardRules.outcomes(done).map { it.callId })
    }

    @Test fun `the inspector's record carries the card`() {
        val events = listOf(ev(0, "turn/start", """{"turn":1}"""), call(1, "c1", "volume_set"), card(-2, "c1", volume), result(2, "c1"), end(3))
        assertEquals(volume, Projector.trajectory(events, emptyList(), running = false).records.first { it.callId == "c1" }.card)
    }
}

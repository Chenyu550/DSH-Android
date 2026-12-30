package io.github.jackwener.dsh.core.capability

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * docs/RESULT-CARDS.md §6: a card never reaches the engine. The `capability/invoke` reply carries only what the
 * model reads; a regression that serialized the card would re-bill tokens and break the prompt cache.
 */
class CardIsolationTest {
    private val card = Card.Change("CARD-ITEM-媒体音量", "CARD-TO-80%", "CARD-FROM-30%", undoable = true, actions = listOf(CardAction.Undo))

    @Test fun `the bridge reply of a result with a card has no card data`() {
        val r = ToolResult.text("Volume music = 80% (12/15)", card)
        val json = CapabilityHub.encode(r)
        assertEquals(setOf("ok", "content"), json.keys)
        val wire = json.toString()
        listOf("card", "CARD-", "undo", "change").forEach { assertFalse("'$it' leaked into $wire", wire.contains(it, ignoreCase = true)) }
        assertEquals(CapabilityHub.encode(ToolResult.text("Volume music = 80% (12/15)")), json)
    }

    @Test fun `a card survives the result's own edits but stays out of failures and images on the wire`() {
        val failed = ToolResult.error("sms_failed", "SMS to 10086 failed").withCard(Card.Message("10086", "CARD-TEXT", "SMS", "failed"))
            .appendText("Do not retry blindly.").prependText("[screen: main]")
        assertEquals("CARD-TEXT", (failed.card as Card.Message).text)
        val json = CapabilityHub.encode(failed)
        assertEquals(setOf("ok", "content", "error"), json.keys)
        assertFalse(json.toString().contains("CARD-TEXT"))
        assertEquals(setOf("code", "message"), (json["error"] as JsonObject).keys)

        val image = ToolResult.image("image/jpeg", "AAAA", "caption", Card.Media("CARD-FILE.png"))
        assertFalse(CapabilityHub.encode(image).toString().contains("CARD-FILE"))
        assertEquals(image.card, image.withOutcome(null).card)
    }
}

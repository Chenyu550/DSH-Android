package io.github.jackwener.dsh.core.capability

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CardsTest {
    @Test fun `every type round-trips through the event json`() {
        val cards = listOf<Card>(
            Card.Facts("t", listOf(Card.Fact("a", "b")), "87%", listOf(CardAction.Copy("x"))),
            Card.Items("t", listOf(Card.Item("a", "b", CardAction.Open("tel:1"))), 3),
            Card.Media("c_0.png", width = 10, height = 20, actions = listOf(CardAction.Play, CardAction.Share())),
            Card.File("a.txt", "/sdcard/a.txt", 12, "text/plain", true, "+3", listOf(CardAction.Open("/sdcard/a.txt"), CardAction.Share(path = "/sdcard/a.txt"))),
            Card.Place(1.0, 2.0, "n", "addr", 5, listOf(CardAction.Navigate(1.0, 2.0, "addr"))),
            Card.Event("e", 1L, "07:30", "每天", "home", listOf(CardAction.Ask("about"))),
            Card.Change("vol", "80%", "30%", true, listOf(CardAction.Undo)),
            Card.Message("mom", "hi", "SMS", "sent"),
            Card.Link("https://www.example.com/a", "T", "S"),
            Card.Screen("did", "app", "f.png"),
        )
        cards.forEach { c ->
            val el = Cards.encode(c)
            assertEquals(c, Cards.decode(el))
        }
        assertEquals("example.com", (cards[8] as Card.Link).domain)
    }

    @Test fun `a card type this version does not know decodes to nothing (the tool row shows)`() {
        assertNull(Cards.decode(buildJsonObject { put("type", "hologram"); put("title", "x") }))
        assertNull(Cards.decode(JsonPrimitive("junk")))
        // A newer field on a known type is ignored, not fatal.
        assertNotNull(Cards.decode(buildJsonObject { put("type", "change"); put("item", "a"); put("to", "b"); put("color", "red") }))
    }

    @Test fun `lists keep 20 items and their total, actions at most three`() {
        val c = Cards.bounded(Card.Items("t", (1..50).map { Card.Item("item $it") }, total = 120,
            actions = List(5) { CardAction.Copy("$it") })) as Card.Items
        assertEquals(Cards.MAX_ITEMS, c.items.size)
        assertEquals(120, c.total)
        assertEquals(Cards.MAX_ACTIONS, c.actions.size)
        val small = Cards.bounded(Card.Items("t", (1..30).map { Card.Item("i$it") })) as Card.Items
        assertEquals(30, small.total)
    }

    @Test fun `an oversized card is cut to 16 KB, never dropped for long text alone`() {
        val big = Card.Items("t", (1..20).map { Card.Item("x".repeat(3000), "y".repeat(3000)) })
        val c = Cards.bounded(big)!!
        val bytes = Cards.json.encodeToString(Card.serializer(), c).toByteArray().size
        assertTrue("$bytes bytes", bytes <= Cards.MAX_BYTES)
        assertEquals(20, (c as Card.Items).items.size)
        val fits = Card.Message("a", "hi", "SMS")
        assertEquals(fits, Cards.bounded(fits))
    }
}

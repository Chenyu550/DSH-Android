package io.github.jackwener.dsh.feature.conversation

import io.github.jackwener.dsh.feature.conversation.cards.CardActions
import io.github.jackwener.dsh.feature.conversation.cards.CardHost
import io.github.jackwener.dsh.core.capability.UndoLedger
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a card's 打开 may start: a derived card's link comes from the web or the model. */
class CardActionsTest {
    @Test fun `only web, maps, dialer, messages, the app's own targets and files open`() {
        listOf("https://a.com", "HTTP://a.com", "tel:10086", "sms:10086", "geo:1,2", "mailto:a@b.c", "/storage/emulated/0/a.txt", "app:com.x",
            "action:android.intent.action.SHOW_ALARMS", "category:android.intent.category.APP_MESSAGING",
            "content://com.android.calendar/time/1", "content://call_log/calls").forEach { assertTrue(it, CardActions.allowed(it)) }
        listOf("file:///data/data/x", "content://evil/x", "intent://x#Intent;end", "javascript:alert(1)", "android-app://com.x", "weixin://x")
            .forEach { assertFalse(it, CardActions.allowed(it)) }
    }

    @Test fun `a remote conversation's paths are on its computer`() {
        val remote = CardHost("s", remote = true, ask = null, openAutomation = null, canUndo = { false }, undo = { UndoLedger.Outcome.Gone })
        assertFalse(CardActions.opens("/home/me/a.txt", remote))
        assertTrue(CardActions.opens("https://a.com", remote))
        assertFalse("no automation page there", CardActions.opens("dsh:automation", remote))
    }
}

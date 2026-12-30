package io.github.jackwener.dsh.feature.conversation.cards

import android.content.Context
import android.text.format.DateUtils
import io.github.jackwener.dsh.R
import io.github.jackwener.dsh.core.capability.Card

/** Words for cards: when an event is, the one-line summary (floating ball), the accessibility description. */
object CardText {
    fun whenOf(context: Context, e: Card.Event): String? = listOfNotNull(
        e.at?.let { DateUtils.formatDateTime(context, it, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL) },
        e.time?.takeIf { e.at == null || it.length > 5 },
    ).joinToString(" · ").ifEmpty { null }

    fun size(context: Context, bytes: Long): String = android.text.format.Formatter.formatShortFileSize(context, bytes)

    /** One line for the floating ball's capsule when a task ends (§4): 已设 07:30 闹钟. */
    fun summary(context: Context, card: Card): String = when (card) {
        is Card.Event -> context.getString(R.string.card_sum_event, card.title, card.time ?: card.at?.let { whenOf(context, card) } ?: "").trim()
        is Card.Change -> context.getString(R.string.card_sum_change, card.item, card.to)
        is Card.File -> context.getString(if (card.created) R.string.card_sum_file_new else R.string.card_sum_file, card.name)
        is Card.Message -> context.getString(if (card.status == "failed") R.string.card_sum_message_failed else R.string.card_sum_message, card.to)
        is Card.Media -> context.getString(R.string.card_sum_media)
        is Card.Place -> card.address ?: card.name ?: "%.5f, %.5f".format(card.lat, card.lng)
        is Card.Facts -> card.emphasis?.let { "${card.title} $it" } ?: card.title
        is Card.Items -> "${card.title} · ${card.total}"
        is Card.Link -> card.title ?: card.domain
        is Card.Screen -> card.did
    }

    /** What TalkBack reads for a card: its type, then everything it shows. */
    fun describe(context: Context, card: Card, undone: Boolean): String {
        val kind = context.getString(when (card) {
            is Card.Facts -> R.string.card_kind_facts; is Card.Items -> R.string.card_kind_list; is Card.Media -> R.string.card_kind_media
            is Card.File -> R.string.card_kind_file; is Card.Place -> R.string.card_kind_place; is Card.Event -> R.string.card_kind_event
            is Card.Change -> R.string.card_kind_change; is Card.Message -> R.string.card_kind_message; is Card.Link -> R.string.card_kind_link
            is Card.Screen -> R.string.card_kind_screen
        })
        val body = when (card) {
            is Card.Facts -> listOf(card.title) + listOfNotNull(card.emphasis) + card.rows.map { "${it.label}: ${it.value}" }
            is Card.Items -> listOf(card.title, context.getString(R.string.card_items_n, card.total)) +
                card.items.map { listOfNotNull(it.title, it.subtitle).joinToString(", ") }
            is Card.Media -> listOfNotNull(card.caption)
            is Card.File -> listOfNotNull(card.name, card.size?.let { size(context, it) }, card.detail, card.path)
            is Card.Place -> listOfNotNull(card.name, card.address, card.accuracyM?.let { context.getString(R.string.card_accuracy, it) })
            is Card.Event -> listOfNotNull(card.title, whenOf(context, card), card.repeat, card.location)
            is Card.Change -> listOf(card.item, context.getString(R.string.card_change_desc, card.from ?: "—", card.to)) +
                listOfNotNull(if (undone) context.getString(R.string.card_undone) else null)
            is Card.Message -> listOf(context.getString(R.string.card_message_desc, card.channel, card.to), card.text, status(context, card.status))
            is Card.Link -> listOfNotNull(card.title, card.domain, card.summary)
            is Card.Screen -> listOfNotNull(card.app, card.did)
        }
        return (listOf(kind) + body).joinToString("; ")
    }

    fun status(context: Context, status: String): String = context.getString(when (status) {
        "failed" -> R.string.card_msg_failed; "draft" -> R.string.card_msg_draft; "shared" -> R.string.card_msg_shared; else -> R.string.card_msg_sent
    })
}

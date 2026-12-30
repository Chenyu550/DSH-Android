package io.github.jackwener.dsh.core.capability

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.net.URI

/**
 * A tool result's card for the user (docs/RESULT-CARDS.md): typed data the app draws, never shown to the
 * model. Stored as an `app/card` local event; types are only ever added, never changed, so a card of a
 * type this version does not know decodes to null and the plain tool row shows instead.
 */
@Serializable
sealed interface Card {
    val actions: List<CardAction>

    /** Key-value rows: device state, a setting, the clipboard. */
    @Serializable @SerialName("facts")
    data class Facts(
        val title: String,
        val rows: List<Fact> = emptyList(),
        /** The one value that matters most (e.g. 87 %), drawn large. */
        val emphasis: String? = null,
        override val actions: List<CardAction> = emptyList(),
    ) : Card

    /** Contacts, messages, notifications, events, files, search results… [total]: how many there are in all. */
    @Serializable @SerialName("list")
    data class Items(
        val title: String,
        val items: List<Item>,
        val total: Int = items.size,
        override val actions: List<CardAction> = emptyList(),
    ) : Card

    /** An image (video, audio) the call produced. [file]: its name in the conversation's card files ([ShotStore]). */
    @Serializable @SerialName("media")
    data class Media(
        val file: String,
        val kind: String = "image",
        val width: Int = 0,
        val height: Int = 0,
        val durationMs: Long? = null,
        val caption: String? = null,
        override val actions: List<CardAction> = emptyList(),
    ) : Card

    /** A file written, moved, extracted or packed. [path]: where it is (on the phone, or the computer of a remote conversation). */
    @Serializable @SerialName("file")
    data class File(
        val name: String,
        val path: String,
        val size: Long? = null,
        val mime: String? = null,
        val created: Boolean = false,
        /** E.g. how many lines an edit changed. */
        val detail: String? = null,
        override val actions: List<CardAction> = emptyList(),
    ) : Card

    @Serializable @SerialName("place")
    data class Place(
        val lat: Double,
        val lng: Double,
        val name: String? = null,
        val address: String? = null,
        val accuracyM: Int? = null,
        override val actions: List<CardAction> = emptyList(),
    ) : Card

    /** An alarm, timer, calendar event or automation. [at]: when (epoch ms), [time]: how to say it when there is no instant. */
    @Serializable @SerialName("event")
    data class Event(
        val title: String,
        val at: Long? = null,
        val time: String? = null,
        val repeat: String? = null,
        val location: String? = null,
        override val actions: List<CardAction> = emptyList(),
    ) : Card

    /** A setting the call changed, [from] → [to]. [undoable]: the app recorded how to put it back (UndoLedger). */
    @Serializable @SerialName("change")
    data class Change(
        val item: String,
        val to: String,
        val from: String? = null,
        val undoable: Boolean = false,
        override val actions: List<CardAction> = emptyList(),
    ) : Card

    /** A message sent (or drafted, or shared). [status]: sent | draft | failed | shared. */
    @Serializable @SerialName("message")
    data class Message(
        val to: String,
        val text: String,
        val channel: String,
        val status: String = "sent",
        override val actions: List<CardAction> = emptyList(),
    ) : Card

    @Serializable @SerialName("link")
    data class Link(
        val url: String,
        val title: String? = null,
        val summary: String? = null,
        override val actions: List<CardAction> = emptyList(),
    ) : Card {
        val domain: String get() = domainOf(url)
    }

    /** A key moment on a screen: a takeover, a hand-off. [file]: a thumbnail in the card files, when there is one. */
    @Serializable @SerialName("screen")
    data class Screen(
        val did: String,
        val app: String? = null,
        val file: String? = null,
        override val actions: List<CardAction> = emptyList(),
    ) : Card

    /** Outcome cards: what the user most often comes back for, gathered under the turn's answer (§4). */
    val isOutcome: Boolean get() = this is File || this is Media || this is Event || this is Message || this is Change || this is Place

    @Serializable
    data class Fact(val label: String, val value: String)

    @Serializable
    data class Item(val title: String, val subtitle: String? = null, val action: CardAction? = null)
}

/**
 * What a card offers (§3): local operations that never go through the model. Only [Undo] changes the
 * phone, and only back to what the same call found; anything new goes back to the conversation ([Ask]).
 */
@Serializable
sealed interface CardAction {
    /**
     * Opens [target]: an http(s)/tel/geo/content URI, a file path (FileProvider), `app:<package>`,
     * `action:<intent action>` or `dsh:automation` (the app's automation page).
     */
    @Serializable @SerialName("open")
    data class Open(val target: String) : CardAction

    @Serializable @SerialName("copy")
    data class Copy(val text: String) : CardAction

    /** The system share sheet with a file ([path]) or [text]. */
    @Serializable @SerialName("share")
    data class Share(val path: String? = null, val text: String? = null) : CardAction

    /** Views the card's media full size. */
    @Serializable @SerialName("play")
    data object Play : CardAction

    @Serializable @SerialName("navigate")
    data class Navigate(val lat: Double, val lng: Double, val label: String? = null) : CardAction

    @Serializable @SerialName("undo")
    data object Undo : CardAction

    /** Puts [prompt] in the composer for the user to finish and send. */
    @Serializable @SerialName("ask")
    data class Ask(val prompt: String) : CardAction
}

fun domainOf(url: String): String = runCatching { URI(url.trim()).host }.getOrNull()?.removePrefix("www.") ?: url.substringAfter("://").substringBefore('/')

/** Encoding, decoding and the size limits of cards (§1). */
object Cards {
    /** One card's serialized size limit. */
    const val MAX_BYTES = 16 * 1024
    /** Items a list keeps; the rest is "还有 N 项". */
    const val MAX_ITEMS = 20
    const val MAX_ACTIONS = 3

    val json = Json { classDiscriminator = "type"; ignoreUnknownKeys = true; explicitNulls = false }

    fun encode(card: Card): JsonElement = json.encodeToJsonElement(Card.serializer(), card)

    /** Null for a type (or shape) this version does not know: the plain tool row shows instead. */
    fun decode(el: JsonElement?): Card? = el?.let { runCatching { json.decodeFromJsonElement(Card.serializer(), it) }.getOrNull() }

    /**
     * [card] within the limits: at most [MAX_ITEMS] list items (the total stays), [MAX_ACTIONS] actions, and
     * [MAX_BYTES] serialized (long texts are cut, then cut harder); null when even that does not fit.
     */
    fun bounded(card: Card): Card? {
        var c = card.limited()
        for (max in listOf(Int.MAX_VALUE, 400, 120, 40)) {
            val cut = if (max == Int.MAX_VALUE) c else c.shortened(max)
            if (json.encodeToString(Card.serializer(), cut).toByteArray().size <= MAX_BYTES) return cut
            c = cut
        }
        return null
    }

    private fun Card.limited(): Card = when (this) {
        is Card.Items -> copy(items = items.take(MAX_ITEMS), total = maxOf(total, items.size), actions = actions.take(MAX_ACTIONS))
        is Card.Facts -> copy(rows = rows.take(MAX_ITEMS * 2), actions = actions.take(MAX_ACTIONS))
        is Card.Media -> copy(actions = actions.take(MAX_ACTIONS))
        is Card.File -> copy(actions = actions.take(MAX_ACTIONS))
        is Card.Place -> copy(actions = actions.take(MAX_ACTIONS))
        is Card.Event -> copy(actions = actions.take(MAX_ACTIONS))
        is Card.Change -> copy(actions = actions.take(MAX_ACTIONS))
        is Card.Message -> copy(actions = actions.take(MAX_ACTIONS))
        is Card.Link -> copy(actions = actions.take(MAX_ACTIONS))
        is Card.Screen -> copy(actions = actions.take(MAX_ACTIONS))
    }

    private fun String.cut(max: Int) = if (length <= max) this else take(max) + "…"
    private fun String?.cutN(max: Int) = this?.cut(max)
    private fun CardAction.shortened(max: Int): CardAction = when (this) {
        is CardAction.Copy -> CardAction.Copy(text.cut(maxOf(max, 2000)))
        is CardAction.Share -> copy(text = text.cutN(maxOf(max, 2000)))
        is CardAction.Ask -> CardAction.Ask(prompt.cut(maxOf(max, 400)))
        else -> this
    }
    private fun List<CardAction>.shortened(max: Int) = map { it.shortened(max) }

    private fun Card.shortened(max: Int): Card = when (this) {
        is Card.Items -> copy(title = title.cut(max), items = items.map { it.copy(title = it.title.cut(max), subtitle = it.subtitle.cutN(max), action = it.action?.shortened(max)) },
            actions = actions.shortened(max))
        is Card.Facts -> copy(title = title.cut(max), rows = rows.map { Card.Fact(it.label.cut(max), it.value.cut(max)) }, emphasis = emphasis.cutN(max), actions = actions.shortened(max))
        is Card.Media -> copy(caption = caption.cutN(max))
        is Card.File -> copy(detail = detail.cutN(max), actions = actions.shortened(max))
        is Card.Place -> copy(name = name.cutN(max), address = address.cutN(max), actions = actions.shortened(max))
        is Card.Event -> copy(title = title.cut(max), time = time.cutN(max), repeat = repeat.cutN(max), location = location.cutN(max), actions = actions.shortened(max))
        is Card.Change -> copy(item = item.cut(max), from = from.cutN(max), to = to.cut(max))
        is Card.Message -> copy(to = to.cut(max), text = text.cut(max), actions = actions.shortened(max))
        is Card.Link -> copy(title = title.cutN(max), summary = summary.cutN(max), actions = actions.shortened(max))
        is Card.Screen -> copy(did = did.cut(max), app = app.cutN(max))
    }
}

package io.github.jackwener.dsh.core.session

import io.github.jackwener.dsh.core.data.Settings
import io.github.jackwener.dsh.core.provider.ModelPrice

/** The route and model one request went to, as dsh logged it (`assistant/message` `message.source`). */
data class ModelRef(val provider: String, val model: String) {
    /** `deepseek-official` / `deepseek-account`: priced by model id, whichever credential ran it. */
    val isDeepSeek: Boolean get() = provider in io.github.jackwener.dsh.core.engine.EngineManager.DEEPSEEK_ROUTES
}

/** One model's share of a conversation: summed tokens over [requests] model requests. [ref] null = not known. */
data class ModelUsage(val ref: ModelRef?, val usage: Usage, val requests: Int)

/** A conversation's token usage (#91), its subagents included ([subagents] is their part of it). */
data class SessionUsage(val models: List<ModelUsage> = emptyList(), val subagents: Usage = Usage()) {
    val total: Usage get() = models.fold(Usage()) { a, m -> a + m.usage }
    val requests: Int get() = models.sumOf { it.requests }
    val isEmpty: Boolean get() = models.isEmpty()
}

/**
 * Sums what the provider reported per request from the log, the way dsh's own meter does
 * (dsh-token-meter `tokenUsage`): every settled `assistant/message` / `assistant/attempt` with usage
 * counts once; a second report for the same turn and step replaces the first unless an
 * `llm/retry-started` came between (a retried request is billed again). A compaction's summary call
 * reports its usage on `compaction/summary` and counts too. No extra request is made.
 */
object UsageMeter {
    internal data class Sample(val ref: ModelRef?, val usage: Usage)

    internal fun samples(events: List<LoggedEvent>): List<Sample> {
        val out = mutableListOf<Sample>()
        // The latest sample's turn, step and index: the slot a repeated report replaces.
        var slot: Triple<Int, Int, Int>? = null
        for (e in events) {
            val d = e.data
            when (e.type) {
                "llm/retry-started" -> if (slot?.first == d.i("turn") && slot?.second == d.i("step")) slot = null
                "assistant/message", "assistant/attempt" -> {
                    val u = Usage.of(d.o("usage"))?.takeIf { !it.isEmpty } ?: continue
                    val ref = d.o("message")?.o("source")?.let { s -> s.s("provider")?.let { ModelRef(it, s.s("model").orEmpty()) } }
                    val turn = d.i("turn")
                    val step = d.i("step")
                    val cur = slot
                    if (cur != null && cur.first == turn && cur.second == step) out[cur.third] = Sample(ref ?: out[cur.third].ref, u)
                    else {
                        out += Sample(ref, u)
                        slot = if (turn != null && step != null) Triple(turn, step, out.lastIndex) else null
                    }
                }
                "compaction/summary" -> Usage.of(d.o("usage"))?.takeIf { !it.isEmpty }?.let {
                    val ref = d.s("provider")?.let { p -> ModelRef(p, d.s("model").orEmpty()) }
                    out += Sample(ref, it); slot = null
                }
            }
        }
        // A request that names no model (a failed attempt, a compaction) ran on the model of the next one that does, else the last.
        val next = arrayOfNulls<ModelRef>(out.size)
        var seen: ModelRef? = null
        for (i in out.indices.reversed()) { out[i].ref?.let { seen = it }; next[i] = seen }
        var last: ModelRef? = null
        return out.mapIndexed { i, s -> (s.ref ?: next[i] ?: last).let { r -> last = r; s.copy(ref = r) } }
    }

    /** The conversation [root] and its subagents' logs [children]. */
    fun session(root: List<LoggedEvent>, children: List<List<LoggedEvent>> = emptyList()): SessionUsage {
        val own = samples(root)
        val sub = children.flatMap { samples(it) }
        val byModel = LinkedHashMap<ModelRef?, ModelUsage>()
        (own + sub).forEach { s ->
            val cur = byModel[s.ref]
            byModel[s.ref] = ModelUsage(s.ref, (cur?.usage ?: Usage()) + s.usage, (cur?.requests ?: 0) + 1)
        }
        return SessionUsage(byModel.values.toList(), sub.fold(Usage()) { a, s -> a + s.usage })
    }
}

/** One model's usage with the price it is estimated at (null: none set, so it is left out of the estimate). */
data class PricedModel(val usage: ModelUsage, val price: ModelPrice?) {
    val cost: Double? get() = price?.cost(usage.usage)
}

/** A conversation's usage and estimated cost (#91). An estimate, not a bill: the provider's billing decides. */
data class SessionCost(val usage: SessionUsage = SessionUsage(), val models: List<PricedModel> = emptyList()) {
    /** Estimated cost per currency (nothing is converted); empty when no model used has a price. */
    val amounts: Map<String, Double> get() = models.mapNotNull { m -> m.cost?.let { m.price!!.currency to it } }
        .groupBy({ it.first }, { it.second }).mapValues { (_, v) -> v.sum() }
    /** Models used without a price: their tokens are not in [amounts]. */
    val unpriced: List<PricedModel> get() = models.filter { it.cost == null }

    companion object {
        fun of(usage: SessionUsage, priceOf: (ModelRef?) -> ModelPrice?) = SessionCost(usage, usage.models.map { PricedModel(it, priceOf(it.ref)) })

        /**
         * The price of [ref] in [st]: DeepSeek models by id ([Settings.deepseekPrices]), a third-party one
         * from its provider's model settings. A [remote] conversation's routes are the computer's own, so
         * only DeepSeek models (the same everywhere) are priced there.
         */
        fun priceOf(ref: ModelRef?, st: Settings, remote: Boolean): ModelPrice? = when {
            ref == null -> null
            ref.isDeepSeek -> st.deepseekPrices[ref.model]
            remote -> null
            else -> st.providers.firstOrNull { it.id == ref.provider }?.limits?.get(ref.model)?.effectivePrice
        }?.takeIf { it.usable }
    }
}

/**
 * The cost of [u] at this price: uncached input and cache writes at [ModelPrice.input], cache reads at
 * [ModelPrice.cachedInput] (else the input price), output (reasoning included) at [ModelPrice.output].
 * Null when the input or output price is missing.
 */
fun ModelPrice.cost(u: Usage): Double? {
    val i = input ?: return null
    val o = output ?: return null
    return ((u.uncached + u.cacheWrite) * i + u.cacheRead * (cachedInput ?: i) + u.output * o) / 1_000_000.0
}

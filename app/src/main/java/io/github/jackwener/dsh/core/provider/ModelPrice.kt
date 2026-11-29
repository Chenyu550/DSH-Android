package io.github.jackwener.dsh.core.provider

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal

/**
 * One model's price per 1M tokens (#91), for the conversation's cost estimate: [input] (uncached
 * prompt, cache writes too), [cachedInput] (cache reads; null = billed as [input]), [output]
 * (reasoning included), in [currency] (a symbol as typed: `$`, `¥`, `₽`…; nothing is converted).
 * The user's own (设置 → 模型服务), or what an OpenRouter-style `/models` listing states.
 */
@Serializable
data class ModelPrice(
    val input: Double? = null,
    val cachedInput: Double? = null,
    val output: Double? = null,
    val currency: String = DEFAULT_CURRENCY,
) {
    /** Enough to price a request: the input and output prices. */
    val usable: Boolean get() = input != null && output != null

    companion object {
        const val DEFAULT_CURRENCY = "$"

        /**
         * The price of an OpenRouter-style listing entry: `pricing { prompt, completion, input_cache_read }`
         * in USD per token, as decimal strings. Null without a usable prompt and completion price
         * (negative = varies by request, e.g. `openrouter/auto`).
         */
        internal fun listed(o: JsonObject): ModelPrice? {
            val p = o["pricing"] as? JsonObject ?: return null
            fun perMillion(k: String): Double? = (p[k] as? JsonPrimitive)?.content?.trim()?.toBigDecimalOrNull()
                ?.takeIf { it.signum() >= 0 }?.multiply(BigDecimal(1_000_000))?.toDouble()
            val input = perMillion("prompt") ?: return null
            val output = perMillion("completion") ?: return null
            return ModelPrice(input, perMillion("input_cache_read"), output, "$")
        }
    }
}

/** The editor's text of one price field: blank = not set; otherwise a non-negative decimal. */
fun parsePriceInput(text: String): Result<Double?> {
    val t = text.trim().replace(',', '.')
    if (t.isEmpty()) return Result.success(null)
    val v = t.toDoubleOrNull()?.takeIf { it >= 0 && it.isFinite() } ?: return Result.failure(IllegalArgumentException(text))
    return Result.success(v)
}

/** A price as the editor shows it: plain decimal, no trailing zeros (0.28, 2, 0.028). */
fun priceText(v: Double?): String = v?.let { BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() }.orEmpty()

/** The editor's four fields; all blank = no price. */
data class PriceFields(val input: String = "", val cachedInput: String = "", val output: String = "", val currency: String = "") {
    val isBlank: Boolean get() = input.isBlank() && cachedInput.isBlank() && output.isBlank()
    val valid: Boolean get() = listOf(input, cachedInput, output).all { parsePriceInput(it).isSuccess }
    fun toPrice(): ModelPrice? = if (isBlank || !valid) null else ModelPrice(parsePriceInput(input).getOrNull(), parsePriceInput(cachedInput).getOrNull(),
        parsePriceInput(output).getOrNull(), currency.trim().take(4).ifEmpty { ModelPrice.DEFAULT_CURRENCY })

    companion object {
        fun of(p: ModelPrice?): PriceFields = p?.let { PriceFields(priceText(it.input), priceText(it.cachedInput), priceText(it.output), it.currency) } ?: PriceFields()
    }
}

package io.github.jackwener.dsh.core.session

import io.github.jackwener.dsh.core.data.Settings
import io.github.jackwener.dsh.core.designsystem.Fmt
import io.github.jackwener.dsh.core.engine.RpcJson
import io.github.jackwener.dsh.core.provider.ModelLimits
import io.github.jackwener.dsh.core.provider.ModelPrice
import io.github.jackwener.dsh.core.provider.PriceFields
import io.github.jackwener.dsh.core.provider.ProviderConfig
import io.github.jackwener.dsh.core.provider.parseModels
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #91: a conversation's token usage from its log, and the cost estimate at the user's prices. */
class SessionUsageTest {
    private var seq = 0L
    private fun ev(type: String, json: String) = LoggedEvent(++seq, type, seq * 1000, RpcJson.parseToJsonElement(json) as JsonObject)

    private fun message(turn: Int, step: Int, input: Int, output: Int, cacheRead: Int = 0, provider: String = "deepseek-official", model: String = "deepseek-flash") =
        ev("assistant/message", """{"turn":$turn,"step":$step,"message":{"role":"assistant","content":[],"source":{"provider":"$provider","model":"$model"}},
            "usage":{"inputTokens":$input,"outputTokens":$output,"cacheReadTokens":$cacheRead}}""")

    private fun attempt(turn: Int, step: Int, input: Int, output: Int) =
        ev("assistant/attempt", """{"turn":$turn,"step":$step,"usage":{"inputTokens":$input,"outputTokens":$output}}""")

    @Test fun sumsEveryRequestOfTheConversation() {
        val u = UsageMeter.session(listOf(
            ev("turn/start", """{"turn":1}"""),
            message(1, 1, 100, 10, cacheRead = 900),
            ev("tool/call", """{"turn":1,"step":1,"callId":"c1","name":"bash","arguments":"{}"}"""),
            message(1, 2, 50, 20, cacheRead = 1000),
            ev("turn/end", """{"turn":1,"reason":{"kind":"completed"}}"""),
        ))
        assertEquals(2, u.requests)
        assertEquals(Usage(uncached = 150, output = 30, cacheRead = 1900), u.total)
        assertEquals(listOf(ModelRef("deepseek-official", "deepseek-flash")), u.models.map { it.ref })
    }

    @Test fun aRepeatedReportOfTheSameStepReplacesTheFirstUnlessRetried() {
        // dsh-token-meter: without llm/retry-started the step's later report replaces the earlier one…
        val replaced = UsageMeter.session(listOf(attempt(1, 1, 100, 5), message(1, 1, 120, 30)))
        assertEquals(1, replaced.requests)
        assertEquals(Usage(uncached = 120, output = 30), replaced.total)
        // …a retried request is billed again.
        val retried = UsageMeter.session(listOf(attempt(1, 1, 100, 5), ev("llm/retry-started", """{"turn":1,"step":1,"retry":1}"""), message(1, 1, 120, 30)))
        assertEquals(2, retried.requests)
        assertEquals(Usage(uncached = 220, output = 35), retried.total)
    }

    @Test fun aFailedAttemptCountsForTheModelThatRanTheStep() {
        val u = UsageMeter.session(listOf(attempt(1, 1, 100, 5), ev("llm/retry-started", """{"turn":1,"step":1}"""), message(1, 1, 100, 10, provider = "kimi", model = "kimi-k3")))
        assertEquals(listOf(ModelRef("kimi", "kimi-k3")), u.models.map { it.ref })
        assertEquals(2, u.models.single().requests)
    }

    @Test fun compactionAndSubagentsAreIncluded() {
        val root = listOf(message(1, 1, 100, 10), ev("compaction/summary", """{"compactionId":"x","usage":{"inputTokens":4000,"outputTokens":300}}"""))
        val child = listOf(message(1, 1, 500, 50, provider = "kimi", model = "kimi-k3"))
        val u = UsageMeter.session(root, listOf(child))
        assertEquals(3, u.requests)
        assertEquals(Usage(uncached = 4600, output = 360), u.total)
        assertEquals(Usage(uncached = 500, output = 50), u.subagents)
        assertEquals(Usage(uncached = 4100, output = 310), u.models.first { it.ref?.model == "deepseek-flash" }.usage)
        // A compaction/summary that names its own provider/model credits that model, not the previous turn's.
        val ownModel = UsageMeter.session(listOf(
            message(1, 1, 100, 10),
            ev("compaction/summary", """{"compactionId":"y","provider":"kimi","model":"kimi-k3","usage":{"inputTokens":200,"outputTokens":20}}"""),
        ))
        assertEquals(Usage(uncached = 100, output = 10), ownModel.models.first { it.ref?.model == "deepseek-flash" }.usage)
        assertEquals(Usage(uncached = 200, output = 20), ownModel.models.first { it.ref?.model == "kimi-k3" }.usage)
    }

    @Test fun eventsWithoutUsageCountNothing() {
        val u = UsageMeter.session(listOf(ev("assistant/message", """{"turn":1,"step":1,"message":{"content":[]}}""")))
        assertTrue(u.isEmpty)
    }

    @Test fun costUsesCachePriceForCacheReadsAndInputPriceWithoutOne() {
        val u = Usage(uncached = 1_000_000, output = 1_000_000, cacheRead = 2_000_000)
        assertEquals(2.0 + 0.4 + 3.0, ModelPrice(2.0, 0.2, 3.0, "¥").cost(u)!!, 1e-9)
        assertEquals(2.0 + 4.0 + 3.0, ModelPrice(2.0, null, 3.0).cost(u)!!, 1e-9)
        assertNull(ModelPrice(input = 2.0).cost(u))
    }

    @Test fun estimateSumsPerCurrencyAndListsUnpricedModels() {
        val kimi = ProviderConfig("kimi", "kimi", "Kimi", "https://x", listOf("kimi-k3"),
            limits = mapOf("kimi-k3" to ModelLimits(detectedPrice = ModelPrice(1.0, null, 2.0, "$"))))
        val st = Settings(providers = listOf(kimi), deepseekPrices = mapOf("deepseek-flash" to ModelPrice(2.0, 0.2, 3.0, "¥")))
        val usage = UsageMeter.session(listOf(
            message(1, 1, 1_000_000, 0),
            message(1, 2, 0, 1_000_000, provider = "kimi", model = "kimi-k3"),
            message(1, 3, 1_000_000, 0, provider = "other", model = "m"),
        ))
        val cost = SessionCost.of(usage) { SessionCost.priceOf(it, st, remote = false) }
        assertEquals(mapOf("¥" to 2.0, "$" to 2.0), cost.amounts)
        assertEquals(listOf(ModelRef("other", "m")), cost.unpriced.map { it.usage.ref })
        // A computer's routes are its own: only DeepSeek models (both official and account routes) are priced for a remote conversation.
        val remoteUsage = UsageMeter.session(listOf(
            message(1, 1, 1_000_000, 0, provider = "deepseek-account"),
            message(1, 2, 0, 1_000_000, provider = "kimi", model = "kimi-k3"),
        ))
        val remote = SessionCost.of(remoteUsage) { SessionCost.priceOf(it, st, remote = true) }
        assertEquals(mapOf("¥" to 2.0), remote.amounts)
    }

    @Test fun theUsersPriceWinsOverTheListedOne() {
        val l = ModelLimits(price = ModelPrice(5.0, null, 6.0, "₽"), detectedPrice = ModelPrice(1.0, null, 2.0))
        assertEquals("₽", l.effectivePrice!!.currency)
        assertFalse(ModelLimits(price = ModelPrice(1.0, null, 2.0)).isEmpty)
    }

    @Test fun openRouterListingCarriesPrices() {
        val models = parseModels("""{"data":[
            {"id":"anthropic/claude-sonnet-5","context_length":200000,"pricing":{"prompt":"0.000003","completion":"0.000015","input_cache_read":"0.0000003"}},
            {"id":"openrouter/auto","pricing":{"prompt":"-1","completion":"-1"}},
            {"id":"plain"}]}""")
        val sonnet = models.first { it.id == "anthropic/claude-sonnet-5" }.price!!
        assertEquals(3.0, sonnet.input!!, 1e-9)
        assertEquals(0.3, sonnet.cachedInput!!, 1e-9)
        assertEquals(15.0, sonnet.output!!, 1e-9)
        assertEquals("$", sonnet.currency)
        assertNull(models.first { it.id == "openrouter/auto" }.price)
        assertNull(models.first { it.id == "plain" }.price)
    }

    @Test fun priceFieldsRoundTripAndValidate() {
        val f = PriceFields("2", "", "0,5", "¥")
        assertEquals(ModelPrice(2.0, null, 0.5, "¥"), f.toPrice())
        assertEquals(PriceFields("2", "", "0.5", "¥"), PriceFields.of(f.toPrice()))
        assertFalse(PriceFields("-1", "", "1").valid)
        assertNull(PriceFields().toPrice())
        assertEquals("$", PriceFields("1", "", "1", " ").toPrice()!!.currency)
    }

    @Test fun moneyIsReadable() {
        assertEquals("¥0.0352", Fmt.money(0.03524, "¥"))
        assertEquals("$1,234.50", Fmt.money(1234.5, "$"))
        assertEquals("<$0.001", Fmt.money(0.0004, "$"))
        assertEquals("¥0.52 + $0.1", Fmt.money(mapOf("¥" to 0.52, "$" to 0.1)))
    }
}

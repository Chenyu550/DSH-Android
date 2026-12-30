package io.github.jackwener.dsh.core.capability.tools

import io.github.jackwener.dsh.core.capability.CallContext
import io.github.jackwener.dsh.core.capability.Card
import io.github.jackwener.dsh.core.capability.CardAction
import io.github.jackwener.dsh.R
import io.github.jackwener.dsh.feature.automation.describeTrigger
import io.github.jackwener.dsh.core.capability.InvalidArgsException
import io.github.jackwener.dsh.core.capability.Tool
import io.github.jackwener.dsh.core.capability.ToolResult
import io.github.jackwener.dsh.core.capability.ToolSet
import io.github.jackwener.dsh.core.capability.bool
import io.github.jackwener.dsh.core.capability.long
import io.github.jackwener.dsh.core.data.RuleDao
import io.github.jackwener.dsh.core.engine.RpcJson
import io.github.jackwener.dsh.core.model.Risk
import io.github.jackwener.dsh.core.model.RuleSpec
import io.github.jackwener.dsh.core.model.ToolGroup
import io.github.jackwener.dsh.core.trigger.RuleSpecException
import io.github.jackwener.dsh.core.trigger.TriggerHub
import kotlinx.serialization.json.JsonObject
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

@Singleton
class RuleTools @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val rules: RuleDao,
    private val hub: Provider<TriggerHub>,
) : ToolSet {
    private fun parse(el: kotlinx.serialization.json.JsonElement?): RuleSpec {
        el ?: throw InvalidArgsException("missing 'rule' (a RuleSpec object)")
        val spec = runCatching { RpcJson.decodeFromJsonElement(RuleSpec.serializer(), el) }
            .getOrElse { throw InvalidArgsException("Invalid rule JSON: ${it.message?.lineSequence()?.firstOrNull()}. Expected the RuleSpec format from rule_create.") }
        return try { hub.get().validate(spec) } catch (e: RuleSpecException) {
            throw InvalidArgsException("Invalid rule (nothing was saved): " + e.problems.joinToString("; "))
        }
    }

    private val zh get() = context.resources.configuration.locales[0].language == "zh"
    private val automationPage = CardAction.Open("dsh:automation")

    private fun notes(spec: RuleSpec): String {
        val h = hub.get()
        val missing = h.missingPrerequisites(spec)
        val caveats = h.caveats(spec)
        return buildString {
            if (missing.isNotEmpty()) append("\nWARNING: it cannot fire until DSH has: ${missing.joinToString()}. Ask the user to grant it (DSH → Settings → Permissions).")
            caveats.forEach { append("\nNote: $it.") }
        }
    }

    override val tools = listOf(
        object : Tool("rule_create", ToolGroup.Rules, Risk.write, false, RULE_DOC, {
            obj("rule", "RuleSpec JSON as documented", required = true)
        }) {
            override suspend fun invoke(args: JsonObject, call: CallContext): ToolResult {
                if (call.unattended) throw InvalidArgsException("Automations cannot create automations")
                val spec = parse(args["rule"])
                val id = hub.get().create(spec)
                return ToolResult.text("Automation #$id \"${spec.name}\" created and enabled. Allowed tools: ${spec.allowedTools}" + notes(spec),
                    Card.Event(spec.name, time = describeTrigger(spec.trigger, zh), actions = listOf(automationPage)))
            }
        },
        object : Tool("rule_list", ToolGroup.Rules, Risk.read, false, "List automations with their specs and status.", {}) {
            override suspend fun invoke(args: JsonObject, call: CallContext): ToolResult {
                val all = rules.all()
                val items = all.map { r ->
                    val spec = runCatching { RpcJson.decodeFromString(RuleSpec.serializer(), r.specJson) }.getOrNull()
                    Card.Item(spec?.name ?: "#${r.id}", listOfNotNull(spec?.let { describeTrigger(it.trigger, zh) }, context.getString(if (r.enabled) R.string.on else R.string.off))
                        .joinToString(" · "), automationPage)
                }
                return ToolResult.text(all.joinToString("\n") {
                    "#${it.id} ${if (it.enabled) "on" else "off"} last=${it.lastFiredAt?.let { t -> java.util.Date(t) } ?: "-"} ${it.specJson}"
                }.ifEmpty { "No automations." }, items.takeIf { it.isNotEmpty() }?.let { Card.Items(context.getString(R.string.card_automations), it, actions = listOf(automationPage)) })
            }
        },
        object : Tool("rule_update", ToolGroup.Rules, Risk.write, false, "Enable/disable an automation, or replace its whole spec (same RuleSpec format as rule_create).", {
            int("id", "Automation id", required = true); bool("enabled", "On/off"); obj("rule", "New RuleSpec (optional)")
        }) {
            override suspend fun invoke(args: JsonObject, call: CallContext): ToolResult {
                if (call.unattended) throw InvalidArgsException("Automations cannot change automations")
                val id = args.long("id") ?: throw InvalidArgsException("missing 'id'")
                val spec = args["rule"]?.let(::parse)
                val saved = hub.get().update(id, spec, args.bool("enabled")) ?: throw InvalidArgsException("No automation #$id")
                return ToolResult.text("Updated #$id" + (if (spec != null) ". Allowed tools: ${saved.allowedTools}" + notes(saved) else ""))
            }
        },
        object : Tool("rule_delete", ToolGroup.Rules, Risk.write, false, "Delete an automation.", {
            int("id", "Automation id", required = true)
        }) {
            override suspend fun invoke(args: JsonObject, call: CallContext): ToolResult {
                hub.get().delete(args.long("id") ?: throw InvalidArgsException("id")); return ToolResult.text("Deleted")
            }
        },
    )

    private companion object {
        val RULE_DOC = """
Create an automation that runs when something happens on the phone, even while locked. Confirm the details with the user first.
RuleSpec: {"name": str, "trigger": T, "conditions": [C...], "action": A, "allowedTools": [tool names the unattended run may use],
 "cooldownSeconds": 60 (ignore events this soon after a run starts; not time triggers), "dailyLimit": 50 (runs per 24h, 0=unlimited)}
Runs never overlap: events during a run merge into one follow-up run. Chat auto-reply: cooldown 1-5, higher dailyLimit.
T (pick one, field "type"):
 {"type":"time","at":"HH:mm" (24h),"days":[1..7 Mon=1, empty=every day]} | {"type":"time","everyMinutes":n>=1} | {"type":"time","onceAtEpochMs":ms}
 {"type":"wifi","connected":bool,"ssid":opt} | {"type":"bluetooth","connected":bool,"deviceName":opt}
 {"type":"power","connected":bool} | {"type":"battery_low","percent":n} (drops to n, not charging) | {"type":"headset","plugged":bool}
 {"type":"screen","event":"on|off|unlock"} | {"type":"notification","packageName":opt,"keyword":opt} (without packageName, only allowlisted apps' text reaches the agent)
 {"type":"app_opened","packageName":str} | {"type":"geofence","lat":d,"lng":d,"radiusM":200,"enter":bool}
C: {"type":"time_range","from":"HH:mm","to":"HH:mm"} | {"type":"days","days":[..]} | {"type":"battery","min":n,"max":n} | {"type":"charging","charging":bool}
A: {"type":"steps","steps":[{"tool":"sound_mode","args":{"mode":"silent"}}]}  (fixed tool calls, no model, preferred when possible)
 | {"type":"agent","prompt":"what the agent should do"}  (an unattended agent run; it can only use allowedTools and cannot ask the user)
Prefer tools that work while locked (others wait for an unlock).
The result lists any permission the trigger still needs.""".trim()
    }
}

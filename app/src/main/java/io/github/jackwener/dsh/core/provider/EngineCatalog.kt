package io.github.jackwener.dsh.core.provider

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The engine's model directory (`android/models/list`, ENGINE-CONTRACT §2): every provider route dsh's
 * `llm` service has registered — the app's own third-party providers, DeepSeek, and any plugin's adapter
 * (`ctx.llm.registerAdapter`, `registerModelDiscovery`) — with the models each lists right now:
 *
 *   { providers: [ { id, name?, models: [ { id, name?, description?, inputModalities? } ] } ] }
 *
 * A plugin's catalog changes from day to day, so the app keeps no list of its models: it asks the engine at
 * every start and whenever the composer's model menu opens ([io.github.jackwener.dsh.core.engine.EngineManager]),
 * and keeps the answer here (and in `Settings.engineCatalog`, so a conversation saved on a plugin model
 * survives a restart). A model is picked and routed by the ids the engine reports, through the same
 * `android/session/model` route as the app's own providers; the app never writes a provider entry for it.
 *
 * A provider whose adapter cannot list (no discovery, a network failure) comes back with no models: its route
 * is still visible to the app, and [known] then says "unknown" rather than "gone".
 */
@Serializable
data class EngineCatalog(
    /** In the `llm` service's registration order. */
    val providers: List<EngineProvider> = emptyList(),
) {
    /** One registered route. [models] empty = the adapter cannot list (the route exists, its models are unknown). */
    @Serializable
    data class EngineProvider(val id: String, val name: String? = null, val models: List<EngineModel> = emptyList()) {
        /** What the picker's section title says. */
        val label: String get() = name?.takeIf { it.isNotBlank() } ?: id
        fun model(id: String): EngineModel? = models.firstOrNull { it.id == id }
    }

    /** One model of one route: the id the route sends, and the names the engine reports for it. */
    @Serializable
    data class EngineModel(
        val id: String,
        val name: String? = null,
        val description: String? = null,
        /** What the adapter says the model takes (`text`, `image`); null = it does not say. */
        val inputModalities: List<String>? = null,
    ) {
        /** What the picker's row says. */
        val label: String get() = name?.takeIf { it.isNotBlank() } ?: id
        /** Images reach the model: as the adapter declares, else assumed (a false "text only" warning is worse). */
        val acceptsImages: Boolean get() = inputModalities?.contains("image") ?: true
    }

    /** Nothing known: the engine has not answered yet (or has no such method). */
    val isEmpty: Boolean get() = providers.isEmpty()

    fun provider(id: String): EngineProvider? = providers.firstOrNull { it.id == id }

    /**
     * Whether [route]/[model] can still run, as far as this directory knows: true = listed; false = the route
     * is registered without that model (its adapter dropped it, or the plugin is gone); null = the directory
     * says nothing (no answer yet, or a route that cannot list its models). Callers must read null as
     * "unknown", never as "gone": an empty directory must not retire a conversation's saved model.
     */
    fun known(route: String, model: String): Boolean? {
        if (providers.isEmpty()) return null
        val p = provider(route) ?: return false
        if (p.models.isEmpty()) return null
        return p.model(model) != null
    }

    companion object {
        /** No answer yet. */
        val Empty = EngineCatalog()

        /**
         * The directory to resolve and list with: [live] (what this process's engine answered) unless it is
         * empty, else [stored] (what the last start answered). A not-yet-refreshed process therefore never
         * hides a model the app already knows about.
         */
        fun effective(live: EngineCatalog, stored: EngineCatalog): EngineCatalog = if (live.isEmpty) stored else live

        /**
         * Parse an `android/models/list` answer. Null when it is not a directory at all (`providers` absent):
         * the caller then keeps what it has. A provider or model without an id is dropped and repeated ids keep
         * the first, like the engine drops a malformed listing.
         */
        fun parse(element: JsonElement): EngineCatalog? {
            val providers = ((element as? JsonObject)?.get("providers") as? JsonArray) ?: return null
            return EngineCatalog(providers.mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                val id = text(o["id"]) ?: return@mapNotNull null
                val models = (o["models"] as? JsonArray).orEmpty().mapNotNull { m ->
                    val mo = m as? JsonObject ?: return@mapNotNull null
                    val model = text(mo["id"]) ?: return@mapNotNull null
                    val modalities = (mo["inputModalities"] as? JsonArray)?.mapNotNull { text(it) }
                    EngineModel(model, text(mo["name"]), text(mo["description"]), modalities)
                }.distinctBy { it.id }
                EngineProvider(id, text(o["name"]), models)
            }.distinctBy { it.id })
        }

        /** A non-blank string field; the engine sends strings only. */
        private fun text(e: JsonElement?): String? =
            (e as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
    }
}

// The engine's model directory for the app's model picker (ENGINE-CONTRACT §2).
//
// dsh's `llm` service is the one place that knows which provider routes exist and what each
// serves: the app's own third-party providers, DeepSeek, and any plugin that registers an
// adapter (`ctx.llm.registerAdapter`, `registerModelDiscovery` — dsh-opencode-bridge does).
// A plugin's catalog changes from day to day, so the app must ask the engine at runtime
// instead of keeping a hand-written model list: that list is always stale.
//
// `android/models/list` returns every registered provider with the models it lists now:
//   { providers: [ { id, name?, models: [ { id, name?, description?, inputModalities? } ] } ] }
// A provider whose adapter cannot list (no discovery, a network failure) comes back with an
// empty `models` array, so its route is still visible to the app. Providers the app already
// renders from its own settings are included too; filtering them is the app's business.

export const METHOD = 'android/models/list'

/**
 * Per-provider deadline. `listModels` is advisory and may wait on a plugin's own network
 * refresh; a hung adapter must not hang the app's request.
 */
export const LIST_TIMEOUT_MS = 20_000

function text(value) {
  return typeof value === 'string' && value.trim() !== '' ? value.trim() : undefined
}

/** One `listModels` entry, reduced to the fields the app shows; undefined drops a malformed one. */
function modelEntry(model) {
  const id = text(model?.id)
  if (id === undefined) return undefined
  const name = text(model.name)
  const description = text(model.description)
  // dsh-llm reports what the model takes (`['text', 'image']`); absent = the adapter does not say.
  const inputModalities = Array.isArray(model.inputModalities)
    ? model.inputModalities.filter(m => typeof m === 'string')
    : undefined
  return {
    id,
    ...name === undefined ? {} : { name },
    ...description === undefined ? {} : { description },
    ...inputModalities === undefined ? {} : { inputModalities },
  }
}

async function listModels(llm, providerId) {
  let timer
  try {
    const listed = await Promise.race([
      Promise.resolve().then(() => llm.listModels(providerId)),
      new Promise((_, reject) => {
        timer = setTimeout(() => reject(new Error(`${METHOD}: ${providerId} did not list its models within ${LIST_TIMEOUT_MS}ms`)), LIST_TIMEOUT_MS)
      }),
    ])
    if (!Array.isArray(listed)) return []
    return listed.map(modelEntry).filter(model => model !== undefined)
  } finally {
    clearTimeout(timer)
  }
}

/**
 * Serve `android/models/list` on [ctx].
 * @param ctx - plugin context (`llm` service).
 * @param warn - plugin diagnostic sink (the plugin writes to stderr, not `ctx.logger`).
 * @returns the directory, in the llm service's registration order.
 */
export async function listEngineModels(ctx, warn = () => {}) {
  const llm = ctx.get('llm')
  // An engine without the llm row has no routes; that is an empty directory, not an error.
  if (llm === undefined) return { providers: [] }
  const registered = await llm.listProviders()
  if (!Array.isArray(registered)) return { providers: [] }
  // Providers are asked in parallel: the app waits one deadline, not one per provider.
  const providers = await Promise.all(registered.map(async provider => {
    const id = text(provider?.id)
    if (id === undefined) return undefined
    let models = []
    try {
      models = await listModels(llm, id)
    } catch (error) {
      warn(`${METHOD}: ${id} lists no models: ${error?.message ?? error}`)
    }
    const name = text(provider.name)
    return { id, ...name === undefined ? {} : { name }, models }
  }))
  return { providers: providers.filter(provider => provider !== undefined) }
}

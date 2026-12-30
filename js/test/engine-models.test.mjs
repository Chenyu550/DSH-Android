// plugin-guard engine-models.js (ENGINE-CONTRACT §2): the engine's model directory on a fake context.
//   node --test js/test/engine-models.test.mjs
import test from 'node:test'
import assert from 'node:assert/strict'
import { METHOD, listEngineModels } from '../packages/plugin-guard/engine-models.js'

// A fake `llm` row: `providers` is what `listProviders()` answers, `models` maps a provider id to what
// its `listModels(id)` gives back — an array, an Error to reject with, or a function returning a promise.
// Warnings land in one list whichever sink the plugin uses: the `warn` argument (index.js passes
// `message => log(ctx, 'warn', message)`) or `ctx.logger.warn`.
function harness({ providers, models = {}, llm = true } = {}) {
  const warnings = []
  const listed = []
  const warn = message => { warnings.push(message) }
  const ctx = {
    get(name) {
      if (name !== 'llm' || !llm) return undefined
      return {
        async listProviders() { return providers },
        listModels(id) {
          listed.push(id)
          const answer = models[id]
          if (typeof answer === 'function') return answer(id)
          if (answer instanceof Error) return Promise.reject(answer)
          return Promise.resolve(answer)
        },
      }
    },
    logger: { warn },
  }
  return { ctx, warn, warnings, listed }
}

test('every registered provider is listed with the models it lists now', async () => {
  const h = harness({
    providers: [{ id: 'deepseek-official', name: 'DeepSeek' }, { id: 'kimi' }],
    models: {
      'deepseek-official': [
        { id: 'deepseek-flash', name: 'DeepSeek Flash', description: 'the fast route' },
        { id: 'deepseek-pro', description: '  the slow route  ' },
      ],
      kimi: [{ id: 'kimi-k3' }],
    },
  })
  const result = await listEngineModels(h.ctx, h.warn)
  assert.deepEqual(result, {
    providers: [
      {
        id: 'deepseek-official', name: 'DeepSeek', models: [
          { id: 'deepseek-flash', name: 'DeepSeek Flash', description: 'the fast route' },
          { id: 'deepseek-pro', description: 'the slow route' },
        ],
      },
      { id: 'kimi', models: [{ id: 'kimi-k3' }] },
    ],
  })
  // Optional fields that were not given are omitted, not `null` — the app reads them as absent.
  const [official, kimi] = result.providers
  assert.equal(Object.hasOwn(kimi, 'name'), false)
  const [flash, pro] = official.models
  assert.equal(Object.hasOwn(flash, 'name'), true)
  assert.equal(Object.hasOwn(flash, 'description'), true)
  assert.equal(Object.hasOwn(pro, 'name'), false)
  assert.equal(Object.hasOwn(kimi.models[0], 'name'), false)
  assert.equal(Object.hasOwn(kimi.models[0], 'description'), false)
  // One `listModels` call per provider, in registration order.
  assert.deepEqual(h.listed, ['deepseek-official', 'kimi'])
  assert.deepEqual(h.warnings, [])
})

test('a provider that cannot list keeps its route with an empty model list', async () => {
  const h = harness({
    providers: [{ id: 'kimi' }, { id: 'opencode-bridge' }, { id: 'deepseek-official' }],
    models: {
      kimi: [{ id: 'kimi-k3' }],
      'opencode-bridge': new Error('adapter offline'),
      'deepseek-official': [{ id: 'deepseek-flash' }],
    },
  })
  assert.deepEqual(await listEngineModels(h.ctx, h.warn), {
    providers: [
      { id: 'kimi', models: [{ id: 'kimi-k3' }] },
      { id: 'opencode-bridge', models: [] },
      { id: 'deepseek-official', models: [{ id: 'deepseek-flash' }] },
    ],
  })
  // The failure is reported once, naming the provider and the adapter's own message.
  assert.deepEqual(h.warnings, [`${METHOD}: opencode-bridge lists no models: adapter offline`])
})

test('malformed providers and models are dropped', async () => {
  const h = harness({
    providers: [
      { name: 'no id' },
      null,
      { id: '   ' },
      { id: ' ok ', name: '  Ok  ' },
      { id: 'plain' },
    ],
    models: {
      ok: [{ id: ' m1 ' }, { name: 'no id' }, null, 42, 'a string', { id: '' }, { id: 'm2', name: 7 }],
      plain: 'not an array',
    },
  })
  assert.deepEqual(await listEngineModels(h.ctx, h.warn), {
    providers: [
      { id: 'ok', name: 'Ok', models: [{ id: 'm1' }, { id: 'm2' }] },
      { id: 'plain', models: [] },
    ],
  })
  // A provider without a usable id is skipped before its adapter is asked.
  assert.deepEqual(h.listed, ['ok', 'plain'])
  assert.deepEqual(h.warnings, [])
})

test('an engine without the llm service has no routes', async () => {
  const h = harness({ llm: false })
  assert.deepEqual(await listEngineModels(h.ctx, h.warn), { providers: [] })
})

test('a listProviders that is not an array is an empty directory', async () => {
  for (const providers of [undefined, null, {}, 'kimi']) {
    const h = harness({ providers })
    assert.deepEqual(await listEngineModels(h.ctx, h.warn), { providers: [] })
    assert.deepEqual(h.listed, [])
  }
})

test('a provider that never lists its models is cut off at the deadline', async () => {
  // The deadline is a fixed delay, so it is faked rather than waited for. Only the module's own
  // timer is faked (by caller and delay); everything else keeps the real `setTimeout`.
  const { LIST_TIMEOUT_MS } = await import('../packages/plugin-guard/engine-models.js')
  const deadline = typeof LIST_TIMEOUT_MS === 'number' ? LIST_TIMEOUT_MS : 8_000
  const realSetTimeout = globalThis.setTimeout
  const realClearTimeout = globalThis.clearTimeout
  const armed = []
  globalThis.setTimeout = (fn, ms, ...rest) => {
    if (ms !== deadline || !/plugin-guard[\\/]engine-models\.js/.test(new Error().stack ?? '')) return realSetTimeout(fn, ms, ...rest)
    const handle = { __deadline: true, unref() {} }
    armed.push({ fn, ms, handle })
    return handle
  }
  globalThis.clearTimeout = handle => {
    if (handle?.__deadline === true) { handle.cleared = true; return }
    realClearTimeout(handle)
  }
  try {
    const h = harness({
      providers: [{ id: 'hung' }, { id: 'kimi' }],
      models: { hung: () => new Promise(() => {}), kimi: [{ id: 'kimi-k3' }] },
    })
    const pending = listEngineModels(h.ctx, h.warn)
    // Let the loop reach the hung adapter and arm its deadline before firing it.
    await new Promise(resolve => setImmediate(resolve))
    // Every provider gets a deadline; the one that listed in time has already cleared its timer.
    assert.equal(armed.length, 2)
    assert.deepEqual(armed.map(timer => timer.ms), [deadline, deadline])
    const live = armed.filter(timer => timer.handle.cleared !== true)
    assert.equal(live.length, 1)
    live[0].fn()
    assert.deepEqual(await pending, {
      providers: [{ id: 'hung', models: [] }, { id: 'kimi', models: [{ id: 'kimi-k3' }] }],
    })
    assert.equal(h.warnings.length, 1)
    assert.match(h.warnings[0], new RegExp(`^${METHOD}: hung lists no models: .*${deadline}ms$`))
  } finally {
    globalThis.setTimeout = realSetTimeout
    globalThis.clearTimeout = realClearTimeout
  }
})

test('input modalities pass through when the adapter declares them', async () => {
  const h = harness({
    providers: [{ id: 'opencode' }],
    models: { opencode: [
      { id: 'sees', inputModalities: ['text', 'image'] },
      { id: 'text-only', inputModalities: ['text', 7] },
      { id: 'silent' },
    ] },
  })
  const { providers } = await listEngineModels(h.ctx, h.warn)
  assert.deepEqual(providers[0].models, [
    { id: 'sees', inputModalities: ['text', 'image'] },
    { id: 'text-only', inputModalities: ['text'] },
    { id: 'silent' },
  ])
})

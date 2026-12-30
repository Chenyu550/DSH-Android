// Plugin panels (#103, plugin-extensions panel.js) on fake plugin contexts: registration bound to the calling
// plugin (id prefix, validation, auto-dispose when the plugin stops), ownership of actions, pushes only for
// open pages and coalesced to 4 frames/s, tree limits (nodes, depth, text, enums, secret inputs, images,
// unknown types) and failures (render / action errors and timeouts, rate limit) as frames / `{error}`.
//   node --test js/test/panel.test.mjs        (no engine build needed)
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { LIMITS, createPanels, sanitizeTree } from '../packages/plugin-extensions/panel.js'

const sleep = ms => new Promise(r => setTimeout(r, ms))

/** A plugin's ctx as cordis hands it to the service (fiber → Loader entry, effects disposed on stop). */
function plugin(name, rowId = name) {
  const disposers = []
  return {
    fiber: { entry: { options: { id: rowId, name } } },
    effect(fn) {
      const d = fn()
      let done = false
      const w = () => { if (!done) { done = true; d() } }
      disposers.push(w)
      return w
    },
    stop() { for (const d of disposers.splice(0).reverse()) d() },
  }
}

function host(options = {}) {
  const sent = []
  const panels = createPanels({ notify: (method, params) => sent.push({ method, params }), ...options })
  const call = (method, params = {}) => panels.methods[method](params)
  /** `ctx.androidPanel.page(spec)` as a plugin calls it (the tracker proxy hands `this.ctx`). */
  const page = (ctx, spec) => panels.service.page.call({ ctx }, spec)
  const frames = pageId => sent.filter(n => n.method === 'android.ext.page' && n.params.pageId === pageId).map(n => n.params)
  return { panels, sent, call, page, frames }
}

test('a page is registered under its plugin, listed, and goes when the plugin stops', async () => {
  const h = host()
  const a = plugin('dsh-mnemon')
  const handle = h.page(a, { id: 'status', title: { zh: '记忆系统', en: 'Memory' }, icon: 'memory', entry: 'sidebar', render: () => ({ type: 'Text', text: 'hi' }) })
  assert.equal(handle.id, 'dsh-mnemon.status')
  assert.equal(typeof handle.refresh, 'function')
  h.page(a, { id: 'runtime', title: 'Runtime', entry: 'none', render: () => ({ type: 'Column', children: [] }) })
  assert.deepEqual((await h.call('android/ext/page/list')).pages, [
    { id: 'dsh-mnemon.status', plugin: 'dsh-mnemon', title: { zh: '记忆系统', en: 'Memory' }, icon: 'memory', entry: 'sidebar' },
    { id: 'dsh-mnemon.runtime', plugin: 'dsh-mnemon', title: 'Runtime', entry: 'none' },
  ])
  const first = await h.call('android/ext/page/open', { pageId: 'dsh-mnemon.status' })
  assert.deepEqual(first, { pageId: 'dsh-mnemon.status', revision: 1, tree: { type: 'Text', text: 'hi' } })
  a.stop()
  assert.deepEqual((await h.call('android/ext/page/list')).pages, [])
  // The open page is told it is gone; a closed one is not.
  assert.deepEqual(h.frames('dsh-mnemon.status'), [{ pageId: 'dsh-mnemon.status', revision: 2, gone: true }])
  assert.equal(h.frames('dsh-mnemon.runtime').length, 0)
  assert.equal((await h.call('android/ext/page/open', { pageId: 'dsh-mnemon.status' })).error.code, 'panel-unknown-page')
  await sleep(250)
  assert.deepEqual(h.sent.filter(n => n.method === 'android.ext.pages').at(-1).params, { pages: [] })
})

test('the handle disposes one page; the bundle name comes from the ownership table', async () => {
  const h = host({ bundleOf: p => p.rowId === 'row-x' ? 'bundle-x' : p.plugin })
  const a = plugin('@scope/pkg/panel', 'row-x')
  const handle = h.page(a, { id: 'p', title: 'P', render: () => 'text' })
  assert.equal(handle.id, '@scope/pkg.p')
  assert.equal((await h.call('android/ext/page/list')).pages[0].plugin, 'bundle-x')
  assert.equal((await h.call('android/ext/page/list')).pages[0].entry, 'plugin-detail')
  handle.dispose()
  assert.equal((await h.call('android/ext/page/list')).pages.length, 0)
})

test('registration refuses bad specs and calls outside a plugin', () => {
  const h = host()
  const a = plugin('p')
  const render = () => 'x'
  assert.throws(() => h.page({}, { id: 'a', title: 'A', render }), /plugin's ctx/)
  assert.throws(() => h.page(a, { id: 'a.b', title: 'A', render }), /must match/)
  assert.throws(() => h.page(a, { id: 'a', title: ' ', render }), /title/)
  assert.throws(() => h.page(a, { id: 'a', title: 'A' }), /render/)
  assert.throws(() => h.page(a, { id: 'a', title: 'A', render, entry: 'composer' }), /entry/)
  assert.throws(() => h.page(a, { id: 'a', title: 'A', render, action: 'x' }), /action/)
  h.page(a, { id: 'a', title: 'A', render })
  assert.throws(() => h.page(a, { id: 'a', title: 'A', render }), /already has/)
  // Another plugin's page of the same name is its own.
  assert.equal(h.page(plugin('q'), { id: 'a', title: 'A', render }).id, 'q.a')
})

test('actions reach only the page that offered the node, with its own event', async () => {
  const h = host()
  const got = { a: [], b: [] }
  const tree = { type: 'Column', children: [{ type: 'Button', id: 'go', text: 'Go', onClick: { event: 'go', value: 7 } }, { type: 'Switch', id: 'sw', title: 'On', checked: false, onChange: 'toggle' }] }
  h.page(plugin('a'), { id: 'main', title: 'A', render: () => tree, action: x => { got.a.push(x) } })
  h.page(plugin('b'), { id: 'main', title: 'B', render: () => ({ type: 'Text', text: 'b' }), action: x => { got.b.push(x) } })
  await h.call('android/ext/page/open', { pageId: 'a.main' })
  await h.call('android/ext/page/open', { pageId: 'b.main' })
  assert.deepEqual(await h.call('android/ext/action', { pageId: 'a.main', nodeId: 'go', event: 'go', value: 7 }), {})
  assert.deepEqual(await h.call('android/ext/action', { pageId: 'a.main', nodeId: 'sw', event: 'toggle', value: true }), {})
  assert.deepEqual(got.a, [{ pageId: 'a.main', nodeId: 'go', event: 'go', value: 7 }, { pageId: 'a.main', nodeId: 'sw', event: 'toggle', value: true }])
  // b's page never offered `go`; a's node with another event; an unknown page.
  assert.equal((await h.call('android/ext/action', { pageId: 'b.main', nodeId: 'go', event: 'go' })).error.code, 'panel-unknown-node')
  assert.equal((await h.call('android/ext/action', { pageId: 'a.main', nodeId: 'sw', event: 'go' })).error.code, 'panel-unknown-node')
  assert.equal((await h.call('android/ext/action', { pageId: 'c.main', nodeId: 'go', event: 'go' })).error.code, 'panel-unknown-page')
  assert.deepEqual(got.b, [])
  await assert.rejects(h.call('android/ext/action', { pageId: 'a.main', event: 'go' }), /nodeId/)
})

test('pushes go only to open pages, at most 4 frames a second, and merge refreshes', async () => {
  const h = host()
  let n = 0
  const handle = h.page(plugin('p'), { id: 'c', title: 'C', render: () => ({ type: 'Text', text: `n=${n}` }) })
  // Closed: a refresh renders nothing.
  handle.refresh()
  await sleep(300)
  assert.equal(h.frames('p.c').length, 0)
  const first = await h.call('android/ext/page/open', { pageId: 'p.c' })
  assert.equal(first.revision, 1)
  for (let i = 0; i < 20; i++) { n++; handle.refresh(); await sleep(10) }
  await sleep(700)
  const frames = h.frames('p.c')
  assert.ok(frames.length >= 1 && frames.length <= 2, `${frames.length} frames for 20 refreshes in 200 ms`)
  assert.deepEqual(frames.at(-1).tree, { type: 'Text', text: 'n=20' })
  assert.deepEqual(frames.map(f => f.revision), frames.map((_, i) => i + 2))
  // Closed again: nothing more.
  await h.call('android/ext/page/close', { pageId: 'p.c' })
  handle.refresh()
  await sleep(300)
  assert.equal(h.frames('p.c').length, frames.length)
})

test('frames are spaced by at least 250 ms under constant refreshes', async () => {
  const h = host()
  const handle = h.page(plugin('p'), { id: 'c', title: 'C', render: () => ({ type: 'Text', text: String(Date.now()) }) })
  await h.call('android/ext/page/open', { pageId: 'p.c' })
  const at = []
  const start = Date.now()
  const timer = setInterval(() => handle.refresh(), 5)
  const origPush = h.sent.push.bind(h.sent)
  h.sent.push = x => { if (x.method === 'android.ext.page') at.push(Date.now()); return origPush(x) }
  await sleep(1100)
  clearInterval(timer)
  assert.ok(at.length >= 3 && at.length <= 5, `${at.length} frames in ${Date.now() - start} ms`)
  for (let i = 1; i < at.length; i++) assert.ok(at[i] - at[i - 1] >= 240, `gap ${at[i] - at[i - 1]} ms`)
})

test('an action re-renders the page (a refused switch flips back), and errors come back as {error}', async () => {
  const h = host({ limits: { actionTimeoutMs: 100 } })
  let on = false
  h.page(plugin('p'), {
    id: 'c', title: 'C',
    render: () => ({ type: 'Column', children: [
      { type: 'Switch', id: 's', checked: on, onChange: 'set' },
      { type: 'Button', id: 'boom', text: 'x', onClick: 'boom' },
      { type: 'Button', id: 'no', text: 'x', onClick: 'no' },
      { type: 'Button', id: 'slow', text: 'x', onClick: 'slow' },
    ] }),
    action: ({ event, value }) => {
      if (event === 'set') on = value === true
      if (event === 'boom') throw new Error('database locked\nstack…')
      if (event === 'no') return { error: 'Sign in first.' }
      if (event === 'slow') return new Promise(() => {})
    },
  })
  await h.call('android/ext/page/open', { pageId: 'p.c' })
  assert.deepEqual(await h.call('android/ext/action', { pageId: 'p.c', nodeId: 's', event: 'set', value: true }), {})
  await sleep(300)
  assert.equal(h.frames('p.c').at(-1).tree.children[0].checked, true)
  const boom = await h.call('android/ext/action', { pageId: 'p.c', nodeId: 'boom', event: 'boom' })
  assert.equal(boom.error.code, 'panel-failed')
  assert.match(boom.error.message, /database locked/)
  assert.doesNotMatch(boom.error.message, /stack/)
  const no = await h.call('android/ext/action', { pageId: 'p.c', nodeId: 'no', event: 'no' })
  assert.deepEqual([no.error.code, no.error.message], ['panel-refused', 'Sign in first.'])
  const slow = await h.call('android/ext/action', { pageId: 'p.c', nodeId: 'slow', event: 'slow' })
  assert.equal(slow.error.code, 'panel-failed')
  assert.match(slow.error.message, /did not finish/)
})

test('a render that throws, hangs or returns nothing is an error frame, never a throw', async () => {
  const h = host({ limits: { renderTimeoutMs: 100 } })
  let mode = 'throw'
  const handle = h.page(plugin('p'), { id: 'c', title: 'C', render: () => {
    if (mode === 'throw') throw new TypeError('cannot read x of undefined')
    if (mode === 'hang') return new Promise(() => {})
    if (mode === 'none') return 42
    return { type: 'Text', text: 'ok' }
  } })
  const f1 = await h.call('android/ext/page/open', { pageId: 'p.c' })
  assert.equal(f1.tree, undefined)
  assert.equal(f1.error.code, 'panel-failed')
  assert.match(f1.error.message, /cannot read x/)
  mode = 'hang'
  const f2 = await h.call('android/ext/page/open', { pageId: 'p.c' })
  assert.match(f2.error.message, /did not finish/)
  mode = 'none'
  assert.match((await h.call('android/ext/page/open', { pageId: 'p.c' })).error.message, /no node/)
  mode = 'ok'
  handle.refresh()
  await sleep(300)
  assert.deepEqual(h.frames('p.c').at(-1).tree, { type: 'Text', text: 'ok' })
  // Revisions keep growing across error frames.
  assert.ok(h.frames('p.c').at(-1).revision > 3)
})

test('more than 16 actions a second are refused', async () => {
  const h = host()
  let count = 0
  h.page(plugin('p'), { id: 'c', title: 'C', render: () => ({ type: 'Button', id: 'b', text: '+', onClick: 'inc' }), action: () => { count++ } })
  await h.call('android/ext/page/open', { pageId: 'p.c' })
  const results = []
  for (let i = 0; i < LIMITS.actionsPerSecond + 1; i++) results.push(await h.call('android/ext/action', { pageId: 'p.c', nodeId: 'b', event: 'inc' }))
  assert.equal(count, LIMITS.actionsPerSecond)
  assert.equal(results.at(-1).error.code, 'panel-rate-limited')
  await sleep(1050)
  assert.deepEqual(await h.call('android/ext/action', { pageId: 'p.c', nodeId: 'b', event: 'inc' }), {})
})

test('trees: node limit, depth limit, text cap', () => {
  const many = { type: 'Column', children: Array.from({ length: 600 }, (_, i) => ({ type: 'Text', text: `t${i}` })) }
  const r = sanitizeTree(many)
  assert.equal(r.truncated, true)
  assert.equal(r.tree.children.length, LIMITS.nodes - 1)
  let deep = { type: 'Text', text: 'bottom' }
  for (let i = 0; i < 20; i++) deep = { type: 'Column', children: [deep] }
  const d = sanitizeTree(deep)
  let node = d.tree
  let depth = 1
  while (node.children?.[0]?.type === 'Column') { node = node.children[0]; depth++ }
  assert.equal(depth, LIMITS.depth)
  assert.deepEqual(node.children, [{ type: 'Text', text: '…', style: 'caption' }])
  assert.equal(d.truncated, false)
  const long = sanitizeTree({ type: 'Markdown', markdown: 'x'.repeat(20000) })
  assert.equal(long.tree.markdown.length, LIMITS.text)
  const loc = sanitizeTree({ type: 'Text', text: { zh_CN: 'y'.repeat(9000), en: 'hi' } })
  assert.deepEqual(Object.keys(loc.tree.text), ['zh-cn', 'en'])
  assert.equal(loc.tree.text['zh-cn'].length, LIMITS.text)
})

test('trees: known fields only, enums, secrets, images, choices, unknown types, ids', () => {
  const t = sanitizeTree({ type: 'Column', style: { color: 'red' }, children: [
    { type: 'Text', text: 'a', style: 'huge', color: '#f00' },
    { type: 'Text', text: 'b', style: 'title' },
    'plain string',
    null, 5, ['nested'],
    { type: 'Button', text: 'Del', variant: 'neon', onClick: { event: 'del', value: { deep: 1 } } },
    { type: 'Button', text: 'Del', variant: 'danger', onClick: 'del' },
    { type: 'Input', id: 'key', title: 'API key', value: 'sk-secret', secret: true, onChange: 'key' },
    { type: 'Input', id: 'name', value: 'bob', onChange: 'name' },
    { type: 'Image', url: 'javascript:alert(1)', alt: 'chart' },
    { type: 'Image', url: 'https://example.com/a.png', width: 100, height: -3 },
    { type: 'Image', url: '/data/user/0/x/files/home/chart.png' },
    { type: 'Image', attachment: { attachmentId: `sha256:${'a'.repeat(64)}`, width: 640, height: 480 } },
    { type: 'Choice', id: 'c', options: ['a', { value: 'b', label: 'Bee' }, { value: 'a' }, { label: 'no value' }], selected: 'z', onChange: 'pick' },
    { type: 'Choice', id: 'm', multiple: true, options: ['a', 'b'], selected: ['b', 'x', 'b'], onChange: 'pick' },
    { type: 'Progress', value: 1.7 },
    { type: 'Progress', indeterminate: true, value: 0.3 },
    { type: 'Chart', id: 'g', data: [1, 2], children: [{ type: 'Text', text: 'x' }] },
    { type: 'ListItem', id: 'go', title: 'Docs', page: 'docs' },
    { type: 'ListItem', id: 'go', title: 'Dup', onClick: 'x' },
    { type: 'Switch', checked: 'yes', onChange: 'sw', enabled: false },
  ] }, { resolvePage: id => `plug.${id}` })
  const k = t.tree.children
  assert.equal(t.tree.style, undefined)
  assert.deepEqual(k[0], { type: 'Text', text: 'a' })
  assert.deepEqual(k[1], { type: 'Text', text: 'b', style: 'title' })
  assert.deepEqual(k[2], { type: 'Text', text: 'plain string' })
  assert.deepEqual(k[3], { type: 'Button', text: 'Del', onClick: { event: 'del' }, id: '~1' })
  assert.deepEqual(k[4], { type: 'Button', text: 'Del', variant: 'danger', onClick: { event: 'del' }, id: '~2' })
  assert.deepEqual(k[5], { type: 'Input', title: 'API key', secret: true, filled: true, onChange: { event: 'key' }, id: 'key' })
  assert.equal(JSON.stringify(t.tree).includes('sk-secret'), false)
  assert.deepEqual(k[6], { type: 'Input', value: 'bob', onChange: { event: 'name' }, id: 'name' })
  assert.deepEqual(k[7], { type: 'Text', text: 'chart', style: 'caption' })
  assert.deepEqual(k[8], { type: 'Image', url: 'https://example.com/a.png', width: 100 })
  assert.deepEqual(k[9], { type: 'Image', url: '/data/user/0/x/files/home/chart.png' })
  assert.deepEqual(k[10], { type: 'Image', attachment: `sha256:${'a'.repeat(64)}`, width: 640, height: 480 })
  assert.deepEqual(k[11], { type: 'Choice', options: [{ value: 'a', label: 'a' }, { value: 'b', label: 'Bee' }], onChange: { event: 'pick' }, id: 'c' })
  assert.deepEqual(k[12].selected, ['b'])
  assert.deepEqual(k[13], { type: 'Progress', value: 1 })
  assert.deepEqual(k[14], { type: 'Progress' })
  assert.deepEqual(k[15], { type: 'Chart', id: 'g' })
  assert.deepEqual(k[16], { type: 'ListItem', title: 'Docs', page: 'plug.docs', id: 'go' })
  // `go` is not an interactive id yet (the first had no handler), so the second keeps it.
  assert.equal(k[17].id, 'go')
  assert.deepEqual(k[18], { type: 'Switch', checked: false, enabled: false, onChange: { event: 'sw' }, id: '~3' })
  assert.deepEqual([...t.handlers.keys()].sort(), ['go', 'key', 'm', 'name', 'c', '~1', '~2', '~3'].sort())
  assert.equal(sanitizeTree({ type: 'Button', id: 'a', onClick: 'x' }).handlers.get('a').has('x'), true)
  assert.equal(sanitizeTree(undefined).tree, undefined)
  assert.equal(sanitizeTree({ text: 'no type' }).tree, undefined)
})

test('a ListItem links to the plugin\'s own pages only', async () => {
  const h = host()
  h.page(plugin('a'), { id: 'home', title: 'Home', render: () => ({ type: 'Column', children: [
    { type: 'ListItem', title: 'Docs', page: 'docs' },
    { type: 'ListItem', title: 'Other', page: 'b.secret' },
    { type: 'ListItem', title: 'Self', page: 'a.docs' },
  ] }) })
  h.page(plugin('a'), { id: 'docs', title: 'Docs', entry: 'none', render: () => 'docs' })
  h.page(plugin('b'), { id: 'secret', title: 'S', render: () => 's' })
  const f = await h.call('android/ext/page/open', { pageId: 'a.home' })
  assert.deepEqual(f.tree.children.map(c => c.page), ['a.docs', undefined, 'a.docs'])
})

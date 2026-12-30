// Plugin panels on a built stage (#103, plugin-extensions panel.js): a plugin from a fake registry declares
// pages through the real `androidPanel` service (cordis hands the service the plugin's own ctx, inside an
// optional-style `ctx.inject`); the app lists them under the plugin, opens one (first frame), sends actions
// (re-rendered page pushed as `android.ext.page`), follows a page link, sees a failing render as an error
// frame and a throwing action as `{error}`; the pages go with the plugin's fiber (a live reload: the open page is
// told it is gone, the new fiber registers them again) and are absent once the plugin is switched off.
//   DSH_STAGE_NM=<WORK_DIR>/stage/node_modules node --test js/test/panel-engine.test.mjs
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdtempSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { fakeRegistry } from './fixtures/fake-registry.mjs'
import { copyEngine, startEngine } from './fixtures/engine-harness.mjs'

const NM = process.env.DSH_STAGE_NM
if (!NM) throw new Error('set DSH_STAGE_NM=<WORK_DIR>/stage/node_modules')

const SOURCE = `
export const name = 'dsh-panel-demo'
export function apply(ctx) {
  let count = 0
  // Optional: on a host without androidPanel this never runs.
  ctx.inject(['androidPanel'], ctx => {
    const home = ctx.androidPanel.page({
      id: 'home', title: { en: 'Demo', zh: '演示' }, icon: 'puzzle', entry: 'sidebar',
      render: ({ locale }) => ({ type: 'Column', children: [
        { type: 'Text', text: 'count=' + count, style: 'title' },
        { type: 'Text', text: 'locale=' + locale },
        { type: 'Button', id: 'inc', text: '+1', onClick: 'inc' },
        { type: 'Button', id: 'later', text: '+10 later', onClick: 'later' },
        { type: 'Button', id: 'fail', text: 'fail', variant: 'danger', onClick: 'fail' },
        { type: 'ListItem', id: 'more', title: 'More', page: 'more' },
      ] }),
      action: ({ event }) => {
        if (event === 'inc') count++
        if (event === 'later') setTimeout(() => { count += 10; home.refresh() }, 50)
        if (event === 'fail') throw new Error('nope')
      },
    })
    ctx.androidPanel.page({ id: 'more', title: 'More', entry: 'none', render: () => { throw new Error('more broke') } })
  })
}
`
const packages = {
  'dsh-panel-demo': { '1.0.0': {
    manifest: { type: 'module', main: 'index.js', exports: { '.': './index.js', './package.json': './package.json' }, dsh: { bundle: { patch: './cordis.patch.yml' } } },
    files: { 'cordis.patch.yml': '- insert:\n    - id: dsh-panel-demo\n      name: dsh-panel-demo\n', 'index.js': SOURCE },
  } },
}

let registry, root, engine
const pushes = pageId => engine.notifications.filter(n => n.method === 'android.ext.page' && n.params.pageId === pageId).map(n => n.params)

async function boot(home, dir) {
  engine = startEngine({ engineDir: dir, home, env: { DSH_PLUGIN_REGISTRY: registry.url, DEEPSEEK_BASE_URL: 'http://127.0.0.1:9/' } })
  await engine.call('initialize', { cwd: join(home, 'home'), provider: 'deepseek-official', model: 'deepseek-flash' }, 60_000)
}

before(async () => {
  registry = await fakeRegistry({ packages })
  root = mkdtempSync(join(process.env.DSH_TEST_TMP ?? tmpdir(), 'dsh-panel-'))
  const dir = copyEngine(dirname(NM), join(root, 'engine'))
  const home = join(root, 'home')
  await boot(home, dir)
  assert.deepEqual((await engine.call('android/ext/page/list')).pages, [])
  const r = await engine.call('android/ext/install', { input: 'dsh-panel-demo', requestId: 'r1' }, 300_000)
  assert.equal(r.result.application, 'restart-required', JSON.stringify(r))
  await engine.stop()
  await boot(home, dir)
})
after(async () => { await engine?.stop(); await registry?.close() })

test('the plugin\'s pages are listed under it, with the host prefix', async () => {
  const { pages } = await engine.call('android/ext/page/list')
  assert.deepEqual(pages, [
    { id: 'dsh-panel-demo.home', plugin: 'dsh-panel-demo', title: { en: 'Demo', zh: '演示' }, icon: 'puzzle', entry: 'sidebar' },
    { id: 'dsh-panel-demo.more', plugin: 'dsh-panel-demo', title: 'More', entry: 'none' },
  ])
})

test('open → first frame; an action re-renders; a refresh from the plugin is pushed', async () => {
  const first = await engine.call('android/ext/page/open', { pageId: 'dsh-panel-demo.home' })
  assert.equal(first.pageId, 'dsh-panel-demo.home')
  assert.equal(first.tree.type, 'Column')
  assert.deepEqual(first.tree.children[0], { type: 'Text', text: 'count=0', style: 'title' })
  assert.deepEqual(first.tree.children[1], { type: 'Text', text: 'locale=en-US' })
  assert.equal(first.tree.children[5].page, 'dsh-panel-demo.more')
  assert.deepEqual(await engine.call('android/ext/action', { pageId: 'dsh-panel-demo.home', nodeId: 'inc', event: 'inc', value: null }), {})
  const after1 = await engine.waitFor(n => n.method === 'android.ext.page' && n.params.revision > first.revision)
  assert.equal(after1.params.tree.children[0].text, 'count=1')
  assert.deepEqual(await engine.call('android/ext/action', { pageId: 'dsh-panel-demo.home', nodeId: 'later', event: 'later' }), {})
  const later = await engine.waitFor(n => n.method === 'android.ext.page' && n.params.tree?.children?.[0]?.text === 'count=11', 5000)
  assert.ok(later.params.revision > after1.params.revision)
  const revisions = pushes('dsh-panel-demo.home').map(f => f.revision)
  assert.deepEqual(revisions, [...revisions].sort((a, b) => a - b))
})

test('a throwing action is {error}; a node of another page is refused', async () => {
  const r = await engine.call('android/ext/action', { pageId: 'dsh-panel-demo.home', nodeId: 'fail', event: 'fail' })
  assert.equal(r.error.code, 'panel-failed')
  assert.match(r.error.message, /nope/)
  const x = await engine.call('android/ext/action', { pageId: 'dsh-panel-demo.more', nodeId: 'inc', event: 'inc' })
  assert.equal(x.error.code, 'panel-unknown-node')
})

test('a page whose render throws opens as an error frame', async () => {
  const f = await engine.call('android/ext/page/open', { pageId: 'dsh-panel-demo.more' })
  assert.equal(f.tree, undefined)
  assert.equal(f.error.code, 'panel-failed')
  assert.match(f.error.message, /more broke/)
  assert.deepEqual(await engine.call('android/ext/page/close', { pageId: 'dsh-panel-demo.more' }), {})
})

test('the plugin\'s pages go with its fiber: the open one is told it is gone, the reloaded plugin registers them again', async () => {
  // A live config edit reloads the plugin's row (its fiber stops and starts again).
  const list = await engine.call('android/ext/list')
  const row = list.plugins.find(p => p.name === 'dsh-panel-demo').rows[0]
  const r = await engine.call('android/ext/config/set', { entryId: row.entryId, value: { reloaded: true } })
  assert.deepEqual(r, { ok: true })
  const gone = await engine.waitFor(n => n.method === 'android.ext.page' && n.params.gone === true, 10_000)
  assert.equal(gone.params.pageId, 'dsh-panel-demo.home')
  const pages = await engine.waitFor(n => n.method === 'android.ext.pages' && n.params.pages.length === 2 && engine.notifications.indexOf(n) > engine.notifications.indexOf(gone), 10_000)
  assert.deepEqual(pages.params.pages.map(p => p.id), ['dsh-panel-demo.home', 'dsh-panel-demo.more'])
  // The new fiber's page starts from its own state.
  const f = await engine.call('android/ext/page/open', { pageId: 'dsh-panel-demo.home' })
  assert.equal(f.tree.children[0].text, 'count=0')
})

test('switching the plugin off (applied at the next start) leaves no pages', async () => {
  const r = await engine.call('android/ext/setEnabled', { name: 'dsh-panel-demo', enabled: false })
  assert.notEqual(r.application, 'failed', JSON.stringify(r))
  await engine.stop()
  await boot(join(root, 'home'), join(root, 'engine'))
  assert.deepEqual((await engine.call('android/ext/page/list')).pages, [])
  assert.equal((await engine.call('android/ext/page/open', { pageId: 'dsh-panel-demo.home' })).error.code, 'panel-unknown-page')
})

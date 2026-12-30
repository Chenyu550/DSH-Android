// A third-party plugin's "/" commands on a built stage (#100, js patch 25, `android/ext/commands`): a plugin from a
// fake registry registers commands; the app's list names them with their plugin, a `session/query` line runs the
// command (dsh's own registry: `command/run` / `command/done` in the log, the handler's result in the answer), an
// error result stays a command, and a "/word" no plugin registers is an ordinary prompt.
//   DSH_STAGE_NM=<WORK_DIR>/stage/node_modules node --test js/test/plugin-commands.test.mjs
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
export const name = 'dsh-cmds'
export const inject = ['commands']
export function apply(ctx) {
  ctx.effect(function* () {
    yield ctx.commands.register({ name: 'echo', description: 'Echo the input', input: { hint: 'some text' },
      handler: ({ rawInput }) => ({ kind: 'success', text: 'echo:' + rawInput.trim() }) })
    yield ctx.commands.register({ name: 'fail', description: 'Always fails', handler: () => ({ kind: 'error', text: 'nope' }) })
  })
}
`
const packages = {
  'dsh-cmds': { '1.0.0': {
    manifest: { type: 'module', main: 'index.js', exports: { '.': './index.js', './package.json': './package.json' }, dsh: { bundle: { patch: './cordis.patch.yml' } } },
    files: { 'cordis.patch.yml': '- insert:\n    - id: dsh-cmds\n      name: dsh-cmds\n', 'index.js': SOURCE },
  } },
}

let registry, root, engine
const sessionId = `cmd-${Date.now()}`
const text = t => ({ sessionId, contentBlocks: [{ type: 'text', text: t }] })
const events = () => engine.notifications.filter(n => n.method === 'session.event' && n.params.sessionId === sessionId).map(n => n.params.event)

async function boot(home, dir) {
  engine = startEngine({ engineDir: dir, home, env: { DSH_PLUGIN_REGISTRY: registry.url, DEEPSEEK_BASE_URL: 'http://127.0.0.1:9/' } })
  await engine.call('initialize', { cwd: join(home, 'home'), provider: 'deepseek-official', model: 'deepseek-flash' }, 60_000)
}

before(async () => {
  registry = await fakeRegistry({ packages })
  root = mkdtempSync(join(process.env.DSH_TEST_TMP ?? tmpdir(), 'dsh-cmd-'))
  const dir = copyEngine(dirname(NM), join(root, 'engine'))
  const home = join(root, 'home')
  await boot(home, dir)
  const r = await engine.call('android/ext/install', { input: 'dsh-cmds', requestId: 'r1' }, 300_000)
  assert.equal(r.result.application, 'restart-required', JSON.stringify(r))
  await engine.stop()
  await boot(home, dir)
})
after(async () => { await engine?.stop(); await registry?.close() })

test('the plugin\'s commands are listed with their plugin, and announced after boot', async () => {
  const announced = await engine.waitFor(n => n.method === 'android.ext.commands' && n.params.commands.length > 0)
  const { commands } = await engine.call('android/ext/commands')
  assert.deepEqual(commands, [
    { name: 'echo', description: 'Echo the input', hint: 'some text', plugin: 'dsh-cmds' },
    { name: 'fail', description: 'Always fails', plugin: 'dsh-cmds' },
  ])
  assert.deepEqual(announced.params.commands, commands)
  // dsh's own commands (compact, plan, …) are not a plugin's.
  assert.ok(commands.every(c => c.plugin === 'dsh-cmds'))
})

test('a plugin command line runs the command, logged as command/run and command/done', async () => {
  const r = await engine.call('session/query', text('/echo  hello world'))
  assert.equal(r.kind, 'command', JSON.stringify(r))
  assert.deepEqual(r.execution.result, { kind: 'success', text: 'echo:hello world' })
  const run = events().find(e => e.type === 'command/run')
  assert.equal(run.data.name, 'echo')
  assert.equal(run.data.args, '  hello world')
  assert.equal(run.data.commandId, r.execution.commandId)
  const done = await engine.waitFor(n => n.method === 'session.event' && n.params.event.type === 'command/done' && n.params.event.data.commandId === r.execution.commandId)
  assert.equal(done.params.event.data.kind, 'success')
  assert.equal(done.params.event.data.text, 'echo:hello world')
  // No turn: the model never saw it.
  assert.ok(!events().some(e => e.type === 'user/message' || e.type === 'turn/start'))
  const completed = await engine.waitFor(n => n.method === 'session.query.completed' && n.params.commandId === r.execution.commandId)
  assert.equal(completed.params.finishReason, 'completed')
})

test('an error result is the command\'s answer, not a prompt', async () => {
  const r = await engine.call('session/query', text('/fail'))
  assert.equal(r.kind, 'command')
  assert.deepEqual(r.execution.result, { kind: 'error', text: 'nope' })
  await engine.waitFor(n => n.method === 'session.event' && n.params.event.type === 'command/done' && n.params.event.data.kind === 'error')
  assert.ok(!events().some(e => e.type === 'user/message'))
})

test('a "/word" no plugin registers is an ordinary prompt', async () => {
  const r = await engine.call('session/query', text('/nosuch thing'))
  assert.equal(r.kind, 'prompt', JSON.stringify(r))
  assert.equal(typeof r.messageId, 'string')
  // Queued as the user's message (the model behind it is unreachable here), no command record for it.
  await engine.waitFor(n => n.method === 'session.event' && n.params.sessionId === sessionId && JSON.stringify(n.params.event.data).includes('/nosuch thing'))
  assert.equal(events().filter(e => e.type === 'command/run').length, 2)
})

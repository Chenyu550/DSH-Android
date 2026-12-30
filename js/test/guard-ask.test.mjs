// plugin-guard: per-plugin / MCP-server "ask before call" (androidExtensions.askBeforeCall)
// goes through the same approval path as built-in mutating tools.
//   node --test js/test/guard-ask.test.mjs
import test from 'node:test'
import assert from 'node:assert/strict'
import { mkdtempSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { apply } from '../packages/plugin-guard/index.js'

function fakeContext(services) {
  const listeners = new Map()
  const ctx = {
    on: (event, fn) => { listeners.set(event, [...listeners.get(event) ?? [], fn]); return () => {} },
    get: name => services[name],
    inject: () => {},
    effect: () => {},
    emit: () => {},
    tools: { guard: () => () => {} },
    logger: undefined,
  }
  return { ctx, listeners }
}

test('ask-before-call turns an allowed plugin tool call into an approval request', async () => {
  process.env.DSH_HOME = mkdtempSync(join(tmpdir(), 'guard-ask-'))
  const requests = []
  const agent = { id: 'a1', session: { id: 's1', header: {} } }
  const services = {
    androidExtensions: { askBeforeCall: name => name === 'hello_world' || name.startsWith('mcp__gh__') },
    approval: { request: async r => { requests.push(r.toolName); return 'rejected' } },
    agents: { list: () => [agent] },
  }
  const { ctx, listeners } = fakeContext(services)
  apply(ctx, { ledgerPath: join(process.env.DSH_HOME, 'budget.json') })
  const pre = listeners.get('tools/pre-execute')[0]
  const allow = async () => ({ kind: 'allow' })
  const run = name => pre({ name, arguments: {}, agent, callId: 'c' }, allow)
  assert.equal((await run('hello_world')).kind, 'deny')
  assert.equal((await run('mcp__gh__create_issue')).kind, 'deny')
  assert.deepEqual((await run('other_plugin_tool')), { kind: 'allow' })
  assert.deepEqual(requests, ['hello_world', 'mcp__gh__create_issue'])
})

test('adb_shell (shell user through Shizuku) gets the same hardline floor as bash, judged from "/"', async () => {
  process.env.DSH_HOME = mkdtempSync(join(tmpdir(), 'guard-adb-'))
  const agent = { id: 'a1', session: { id: 's1', header: {} } }
  const guards = []
  const { ctx, listeners } = fakeContext({ agents: { list: () => [agent] } })
  ctx.tools.guard = fn => { guards.push(fn); return () => {} }
  apply(ctx, { ledgerPath: join(process.env.DSH_HOME, 'budget.json') })
  const pre = listeners.get('tools/pre-execute')[0]
  const ask = async () => ({ kind: 'ask', reason: 'device tool' })
  const run = command => pre({ name: 'adb_shell', arguments: { command }, agent, callId: 'c' }, ask)
  for (const blocked of ['reboot', 'pm uninstall com.android.settings', 'rm -rf /sdcard', 'cd /sdcard && rm -rf *', 'rm -rf $HOME/*', 'settings delete global adb_enabled']) {
    const d = await run(blocked)
    assert.equal(d.kind, 'deny', blocked)
    assert.equal(d.info?.code, 'HARDLINE_BLOCKED', blocked)
    assert.match(guards[0]({ name: 'adb_shell', arguments: { command: blocked } }) ?? '', /HARDLINE_BLOCKED/, blocked)
  }
  // Ordinary commands are not blocked: they reach the device tool's approval (no approval service here → its ask comes back).
  for (const ok of ['dumpsys battery', 'pm list packages -3', 'ls /sdcard/Android/data', 'rm -rf /sdcard/Android/data/com.example.app/cache']) {
    assert.notEqual((await run(ok)).kind, 'deny', ok)
    assert.equal(guards[0]({ name: 'adb_shell', arguments: { command: ok } }), undefined, ok)
  }
})

test('termux_run (the user\'s Termux, #68) gets the hardline floor, judged from its cwd with Termux\'s HOME', async () => {
  process.env.DSH_HOME = mkdtempSync(join(tmpdir(), 'guard-termux-'))
  const agent = { id: 'a1', session: { id: 's1', header: {} } }
  const guards = []
  const { ctx, listeners } = fakeContext({ agents: { list: () => [agent] } })
  ctx.tools.guard = fn => { guards.push(fn); return () => {} }
  apply(ctx, { ledgerPath: join(process.env.DSH_HOME, 'budget.json') })
  const pre = listeners.get('tools/pre-execute')[0]
  const ask = async () => ({ kind: 'ask', reason: 'device tool' })
  const run = args => pre({ name: 'termux_run', arguments: args, agent, callId: 'c' }, ask)
  for (const args of [{ command: 'reboot' }, { command: 'rm -rf /sdcard' }, { command: 'rm -rf *', cwd: '/sdcard' }]) {
    const d = await run(args)
    assert.equal(d.kind, 'deny', JSON.stringify(args))
    assert.equal(d.info?.code, 'HARDLINE_BLOCKED', JSON.stringify(args))
  }
  for (const args of [{ command: 'pkg list-installed' }, { command: 'python3 -V', cwd: '~/proj' }, { command: 'rm -rf build', cwd: '~/proj' }]) {
    assert.notEqual((await run(args)).kind, 'deny', JSON.stringify(args))
    assert.equal(guards[0]({ name: 'termux_run', arguments: args }), undefined, JSON.stringify(args))
  }
})

test('read-only refuses a sensitive device read before the conversation-wide auto-allow', async () => {
  process.env.DSH_HOME = mkdtempSync(join(tmpdir(), 'guard-readonly-'))
  const agent = { id: 'a1', session: { id: 's1', header: {} } }
  const bridge = { descriptorOf: name => (name === 'location_get' || name === 'clipboard_get' ? { risk: 'sensitive' } : undefined) }
  const { ctx, listeners } = fakeContext({ agents: { list: () => [agent] }, androidBridge: bridge })
  apply(ctx, { ledgerPath: join(process.env.DSH_HOME, 'budget.json') })
  const resolve = listeners.get('sdk-extensions/resolve')[0]
  const permission = resolve('android/session/permission')
  const pre = listeners.get('tools/pre-execute')[0]
  const ask = async () => ({ kind: 'ask', reason: 'Android system tool "location_get" (risk: sensitive) wants to run' })
  const run = name => pre({ name, arguments: {}, agent, callId: 'c' }, ask)

  // 仅可查看: the sensitive auto-allow must not short-circuit the read-only refusal.
  permission({ sessionId: 's1', preset: 'read-only' })
  for (const name of ['location_get', 'clipboard_get']) {
    const d = await run(name)
    assert.equal(d.kind, 'deny', name)
    assert.match(d.reason, /仅可查看/, name)
  }

  // 操作需确认 and 完全访问 keep the documented conversation-wide auto-allow.
  for (const preset of ['workspace-write', 'danger-full-access']) {
    permission({ sessionId: 's1', preset })
    for (const name of ['location_get', 'clipboard_get']) {
      assert.deepEqual(await run(name), { kind: 'allow' }, `${preset} ${name}`)
    }
  }
})

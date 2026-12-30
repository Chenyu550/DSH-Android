// Local plugin sources (#106): relocation out of the cache and pruning.
// Run with: node --test js/test/plugin-sources.test.mjs
// With DSH_STAGE_NM=<WORK_DIR>/stage/node_modules it also runs the stage's real pnpm (offline, local tarballs only).
import test from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, renameSync, rmSync, symlinkSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join, relative } from 'node:path'
import { pruneSources, relocateSources } from '../packages/plugin-extensions/plugin-sources.js'
import { readTar } from '../packages/plugin-extensions/archive.js'
import { tarballOf } from './fixtures/fake-registry.mjs'

const ROOT = mkdtempSync(join(tmpdir(), 'plugin-sources-'))
test.after(() => rmSync(ROOT, { recursive: true, force: true }))
let n = 0
const fresh = () => { const dir = join(ROOT, String(n++)); mkdirSync(dir, { recursive: true }); return dir }

/** A profile depending on `file:` tarballs in a cache dir, as an install before #106 left it. */
function oldProfile(names) {
  const base = fresh()
  const cache = join(base, 'cache'), profile = join(base, 'profile'), sources = join(base, 'home', 'plugin-sources')
  mkdirSync(cache, { recursive: true }); mkdirSync(profile, { recursive: true })
  const deps = {}, lock = ["lockfileVersion: '9.0'", '', 'importers:', '', '  .:', '    dependencies:']
  const pkgs = ['', 'packages:', '']
  for (const name of names) {
    const tgz = join(cache, `${name}.tgz`)
    writeFileSync(tgz, tarballOf({ name, version: '1.0.0', main: 'index.js' }, { 'index.js': `module.exports = '${name}'` }))
    deps[name] = `file:${tgz}`
    const rel = relative(profile, tgz)
    lock.push(`      ${name}:`, `        specifier: file:${tgz}`, `        version: file:${rel}`)
    pkgs.push(`  ${name}@file:${rel}:`, `    resolution: {integrity: sha512-x, tarball: file:${rel}}`, '    version: 1.0.0', '')
  }
  writeFileSync(join(profile, 'package.json'), JSON.stringify({ name: 'profile', dependencies: { ...deps, 'npm-dep': '1.2.3' } }))
  writeFileSync(join(profile, 'pnpm-lock.yaml'), [...lock, ...pkgs].join('\n'))
  return { cache, profile, sources }
}

/** What pnpm leaves for an installed tarball: node_modules/<name> → .pnpm/…/node_modules/<name>. */
function installCopy(profile, name) {
  const real = join(profile, 'node_modules', '.pnpm', `${name}@file`, 'node_modules', name)
  mkdirSync(real, { recursive: true })
  writeFileSync(join(real, 'package.json'), JSON.stringify({ name, version: '1.0.0', main: 'index.js' }))
  writeFileSync(join(real, 'index.js'), `module.exports = '${name}'`)
  symlinkSync(relative(join(profile, 'node_modules'), real), join(profile, 'node_modules', name))
}

const manifestOf = profile => JSON.parse(readFileSync(join(profile, 'package.json'), 'utf8'))

test('a tarball still in the cache moves to sourceDir; package.json and the lockfile follow', () => {
  const { cache, profile, sources } = oldProfile(['alive'])
  assert.deepEqual(relocateSources(profile, sources), [{ name: 'alive', action: 'moved' }])
  const spec = manifestOf(profile).dependencies.alive
  assert.ok(spec.startsWith(`file:${sources}/alive-`))
  assert.deepEqual(readFileSync(spec.slice(5)), readFileSync(join(cache, 'alive.tgz')))
  const lock = readFileSync(join(profile, 'pnpm-lock.yaml'), 'utf8')
  assert.ok(!lock.includes(cache) && !lock.includes('../cache/'), 'no path into the cache is left')
  assert.ok(lock.includes(`specifier: ${spec}`) && lock.includes(`file:${relative(profile, spec.slice(5))}`))
  assert.equal(manifestOf(profile).dependencies['npm-dep'], '1.2.3')
  // once there, nothing moves again
  assert.deepEqual(relocateSources(profile, sources), [])
})

test('a tarball the cache lost is packed again from the installed copy; one never installed is dropped', () => {
  const { cache, profile, sources } = oldProfile(['kept', 'lost'])
  installCopy(profile, 'kept')
  rmSync(cache, { recursive: true })
  const changes = relocateSources(profile, sources)
  assert.deepEqual(changes, [{ name: 'kept', action: 'repacked' }, { name: 'lost', action: 'dropped' }])
  const deps = manifestOf(profile).dependencies
  assert.equal(deps.lost, undefined)
  const entries = readTar(readFileSync(deps.kept.slice(5)))
  assert.deepEqual(entries.map(e => e.path).sort(), ['package/index.js', 'package/package.json'])
})

test('pruneSources keeps what a project depends on and deletes the rest', () => {
  const sources = fresh(), a = fresh(), b = fresh()
  for (const f of ['used-a.tgz', 'used-b.tgz', 'old.tgz', 'notes.txt']) writeFileSync(join(sources, f), 'x')
  writeFileSync(join(a, 'package.json'), JSON.stringify({ dependencies: { x: `file:${join(sources, 'used-a.tgz')}` } }))
  writeFileSync(join(b, 'package.json'), JSON.stringify({ optionalDependencies: { y: `file:${relative(b, join(sources, 'used-b.tgz'))}` } }))
  assert.deepEqual(pruneSources(sources, [a, b, join(ROOT, 'missing')]), ['old.tgz'])
  assert.deepEqual(readdirSync(sources).sort(), ['notes.txt', 'used-a.tgz', 'used-b.tgz'])
  assert.deepEqual(pruneSources(join(ROOT, 'none'), [a]), [])
})

// The real thing: pnpm 11 with its store wiped (as the app does after every install).
const STAGE = process.env.DSH_STAGE_NM
test('pnpm: an install that failed with ENOENT after the cache was cleared works after relocation', { skip: STAGE ? false : 'DSH_STAGE_NM not set' }, () => {
  const pnpm = (cwd, ...args) => execFileSync(process.execPath, [join(STAGE, 'pnpm', 'bin', 'pnpm.mjs'), ...args, '--store-dir', join(dirname(cwd), 'store'), '--offline'], { cwd, stdio: 'pipe', encoding: 'utf8' })
  const base = fresh(), cache = join(base, 'cache'), profile = join(base, 'profile'), sources = join(base, 'plugin-sources')
  mkdirSync(cache); mkdirSync(profile)
  for (const name of ['first', 'second', 'third']) writeFileSync(join(cache, `${name}.tgz`), tarballOf({ name, version: '1.0.0', main: 'index.js' }, { 'index.js': `module.exports = '${name}'` }))
  writeFileSync(join(profile, 'package.json'), JSON.stringify({ name: 'profile', version: '1.0.0' }))
  pnpm(profile, 'add', `file:${join(cache, 'first.tgz')}`)
  pnpm(profile, 'add', `file:${join(cache, 'second.tgz')}`)
  rmSync(join(base, 'store'), { recursive: true })
  renameSync(join(cache, 'first.tgz'), join(base, 'first.tgz')) // the cache cleared under one, the other still there
  assert.throws(() => pnpm(profile, 'add', `file:${join(cache, 'third.tgz')}`), e => /ENOENT/.test(`${e.stdout}${e.stderr}`))
  assert.deepEqual(relocateSources(profile, sources).map(c => c.action), ['repacked', 'moved'])
  pnpm(profile, 'add', `file:${join(cache, 'third.tgz')}`)
  for (const name of ['first', 'second', 'third']) assert.ok(existsSync(join(profile, 'node_modules', name, 'index.js')), name)
  // frozen-lockfile (dsh's repair after a rejected install) agrees with the rewritten lockfile
  assert.deepEqual(relocateSources(profile, sources).map(c => c.action), ['moved'])
  rmSync(join(base, 'store'), { recursive: true })
  rmSync(cache, { recursive: true })
  pnpm(profile, 'install', '--frozen-lockfile')
  assert.deepEqual(pruneSources(sources, [profile]), [])
})

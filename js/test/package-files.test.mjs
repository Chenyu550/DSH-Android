// node --test js/test/package-files.test.mjs
import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const jsDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const packagesDir = path.join(jsDir, 'packages')
const buildScript = fs.readFileSync(path.join(jsDir, 'build-engine.sh'), 'utf8')
const enginePkg = JSON.parse(fs.readFileSync(path.join(jsDir, 'engine/package.json'), 'utf8'))
const pinnedDsh = enginePkg.dependencies['@deepseek-ai/dsh']

function listFiles(dir, base = dir) {
  const out = []
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    if (entry.name.startsWith('.')) continue
    const full = path.join(dir, entry.name)
    if (entry.isDirectory()) out.push(...listFiles(full, base))
    else out.push(path.relative(base, full).split(path.sep).join('/'))
  }
  return out.sort()
}

function collectExportTargets(value, out = []) {
  if (typeof value === 'string') {
    if (!value.includes('*')) out.push(value.replace(/^\.\//, ''))
  } else if (value && typeof value === 'object') {
    for (const v of Object.values(value)) collectExportTargets(v, out)
  }
  return out
}

test('js/packages directories match OUR_PKGS in build-engine.sh', () => {
  const m = buildScript.match(/^OUR_PKGS=\(([^)]+)\)/m)
  assert.ok(m, 'OUR_PKGS=(...) not found in js/build-engine.sh')
  const buildPkgs = m[1].trim().split(/\s+/).sort()
  const actualPkgs = fs.readdirSync(packagesDir, { withFileTypes: true })
    .filter((e) => e.isDirectory() && !e.name.startsWith('.'))
    .map((e) => e.name)
    .sort()
  assert.deepEqual(actualPkgs, buildPkgs, 'every js/packages/<dir> must be listed in OUR_PKGS')
})

for (const entry of fs.readdirSync(packagesDir, { withFileTypes: true })) {
  if (!entry.isDirectory() || entry.name.startsWith('.')) continue
  const pkgName = entry.name
  const pkgDir = path.join(packagesDir, pkgName)

  test(`package ${pkgName}: files, exports, and engines.dsh stay in sync`, () => {
    const manifest = JSON.parse(fs.readFileSync(path.join(pkgDir, 'package.json'), 'utf8'))
    assert.ok(Array.isArray(manifest.files), `${pkgName}/package.json must declare a "files" array`)

    const listed = manifest.files.map((f) => f.replace(/^\.\//, ''))
    assert.equal(new Set(listed).size, listed.length, `${pkgName}/package.json "files" has duplicates`)

    for (const rel of listed) {
      const full = path.join(pkgDir, rel)
      assert.ok(fs.existsSync(full), `${pkgName}: listed file missing: ${rel}`)
      const st = fs.lstatSync(full)
      assert.ok(st.isFile() && !st.isSymbolicLink(), `${pkgName}: listed entry must be a regular file: ${rel}`)
    }

    const actual = listFiles(pkgDir)
    assert.deepEqual(
      actual,
      [...listed].sort(),
      `${pkgName}: every file under js/packages/${pkgName} must be listed in package.json#files (build-engine.sh copies only manifest.files)`,
    )

    const listedSet = new Set(listed)
    if (manifest.main) {
      const mainRel = manifest.main.replace(/^\.\//, '')
      assert.ok(listedSet.has(mainRel), `${pkgName}: main "${manifest.main}" is not in files`)
    }
    for (const target of collectExportTargets(manifest.exports)) {
      assert.ok(listedSet.has(target), `${pkgName}: export target "${target}" is not in files`)
    }
    if (manifest.engines?.dsh) {
      assert.equal(
        manifest.engines.dsh,
        pinnedDsh,
        `${pkgName}: engines.dsh (${manifest.engines.dsh}) must match js/engine/package.json (${pinnedDsh})`,
      )
    }
  })
}

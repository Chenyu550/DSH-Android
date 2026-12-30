// Local plugin sources (#106). pnpm reads a `file:` tarball again on every install (the store is
// wiped after each one), so a plugin installed from a file, folder, .zip or GitHub tree keeps its
// tarball in DSH_HOME/plugin-sources. Before that it lived in the app cache: once Android cleared
// it, every install in the profile failed with ENOENT.
//
//  - relocateSources (boot): moves the profile's `file:` tarballs from anywhere else into
//    sourceDir; one already gone is packed again from the installed copy in node_modules, so the
//    plugin is kept. Only one that is neither there nor installed is dropped from package.json.
//  - pruneSources (boot, after a removal): deletes tarballs no project depends on any more.

import { createHash } from 'node:crypto'
import { existsSync, mkdirSync, readdirSync, readFileSync, realpathSync, statSync, unlinkSync, writeFileSync } from 'node:fs'
import { dirname, join, relative, resolve } from 'node:path'
import { writeTgz } from './archive.js'

const ARCHIVE = /\.(tgz|tar\.gz|tar)$/i
const FIELDS = ['dependencies', 'optionalDependencies', 'devDependencies']

/** Every `file:` archive [dir]'s package.json depends on: [field, name, spec, absolute path]. */
function fileDeps(dir, manifest) {
  const out = []
  for (const field of FIELDS) {
    const deps = manifest?.[field]
    if (deps === null || typeof deps !== 'object') continue
    for (const [name, spec] of Object.entries(deps)) {
      if (typeof spec !== 'string' || !spec.startsWith('file:')) continue
      const path = resolve(dir, spec.slice(5))
      if (ARCHIVE.test(path)) out.push([field, name, spec, path])
    }
  }
  return out
}

const readManifest = dir => { try { return JSON.parse(readFileSync(join(dir, 'package.json'), 'utf8')) } catch { return undefined } }

/** The installed copy of [name] packed again (pnpm's package dir holds no node_modules of its own). */
function packInstalled(profileDir, name) {
  let root
  try { root = realpathSync(join(profileDir, 'node_modules', name)) } catch { return undefined }
  if (!existsSync(join(root, 'package.json'))) return undefined
  const entries = []
  const walk = d => {
    for (const leaf of readdirSync(d)) {
      if (leaf === 'node_modules') continue
      const full = join(d, leaf)
      const st = statSync(full)
      if (st.isDirectory()) walk(full)
      else if (st.isFile()) entries.push({ path: relative(root, full).split('\\').join('/'), data: readFileSync(full), mode: st.mode & 0o777 })
    }
  }
  walk(root)
  return writeTgz(entries)
}

/**
 * Moves [profileDir]'s `file:` tarballs outside [sourceDir] into it and rewrites package.json and
 * pnpm-lock.yaml to the new paths. Returns `{ name, action: 'moved' | 'repacked' | 'dropped' }`s.
 */
export function relocateSources(profileDir, sourceDir) {
  const manifest = readManifest(profileDir)
  if (manifest === undefined) return []
  const home = resolve(sourceDir)
  const lockFile = join(profileDir, 'pnpm-lock.yaml')
  let lock
  try { lock = readFileSync(lockFile, 'utf8') } catch {}
  const changes = []
  for (const [field, name, spec, path] of fileDeps(profileDir, manifest)) {
    if (dirname(path) === home) continue
    let bytes = existsSync(path) ? readFileSync(path) : undefined
    const action = bytes !== undefined ? 'moved' : (bytes = packInstalled(profileDir, name)) !== undefined ? 'repacked' : 'dropped'
    if (action === 'dropped') {
      // pnpm forgets it from the lockfile on the next install.
      delete manifest[field][name]
    } else {
      mkdirSync(home, { recursive: true })
      const safe = name.replace(/^@/, '').replace(/\//g, '-')
      const to = join(home, `${safe}-${createHash('sha256').update(bytes).digest('hex').slice(0, 12)}.tgz`)
      writeFileSync(to, bytes)
      manifest[field][name] = `file:${to}`
      // The lockfile names it by the absolute spec and by its path relative to the profile.
      if (lock !== undefined) lock = lock.split(spec).join(`file:${to}`).split(`file:${relative(profileDir, path)}`).join(`file:${relative(profileDir, to)}`)
    }
    changes.push({ name, action })
  }
  if (changes.length === 0) return []
  writeFileSync(join(profileDir, 'package.json'), JSON.stringify(manifest, null, 2) + '\n')
  if (lock !== undefined) writeFileSync(lockFile, lock)
  return changes
}

/** Deletes the archives in [sourceDir] no package.json of [projectDirs] depends on. Returns their names. */
export function pruneSources(sourceDir, projectDirs) {
  let files
  try { files = readdirSync(sourceDir) } catch { return [] }
  const used = new Set(projectDirs.flatMap(dir => fileDeps(dir, readManifest(dir)).map(d => d[3])))
  const removed = []
  for (const f of files) {
    const full = resolve(sourceDir, f)
    if (!ARCHIVE.test(f) || used.has(full)) continue
    try { unlinkSync(full); removed.push(f) } catch {}
  }
  return removed
}

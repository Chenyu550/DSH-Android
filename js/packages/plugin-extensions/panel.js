// Plugin panels (#103, ENGINE-CONTRACT §2.9): native pages a plugin declares at run time and the app draws.
//
// A plugin calls `ctx.androidPanel.page({ id, title, icon?, entry, render, action })` (service
// `androidPanel`, provided by the android-extensions row). The page is an effect of the calling plugin's ctx:
// it goes when that plugin stops, and actions only ever reach that page's own handlers. The host prefixes the
// id with the plugin's package (`dsh-mnemon.status`). The app lists pages (`android/ext/page/list`), opens one
// (`page/open` → the first frame, then `android.ext.page` pushes while open), closes it (`page/close`) and
// sends user input (`android/ext/action`). A frame is the whole tree the plugin's `render` returns, checked
// and bounded here: closed node set, LIMITS, enum-only styles. A failing plugin yields an error frame or
// `{error}`, never an engine failure.
import { localizedText, userError } from './errors.js'
import { packageOfModule } from './rows.js'

export const LIMITS = Object.freeze({
  nodes: 512, depth: 16, text: 8192, options: 64,
  framesPerSecond: 4, actionsPerSecond: 16,
  renderTimeoutMs: 5000, actionTimeoutMs: 30000,
})
export const NODE_TYPES = Object.freeze(['Column', 'Row', 'Card', 'Text', 'Markdown', 'Image', 'ListItem', 'Switch', 'Input', 'Choice', 'Button', 'Progress'])
export const ENTRIES = Object.freeze(['plugin-detail', 'sidebar', 'none'])
const TEXT_STYLES = new Set(['title', 'body', 'caption'])
const BUTTON_VARIANTS = new Set(['primary', 'secondary', 'danger', 'ghost'])
const LOCAL_ID = /^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$/
const ICON = /^[a-z0-9][a-z0-9-]{0,31}$/
const ATTACHMENT = /^sha256:[a-f0-9]{64}$/
const TRACKER = Symbol.for('cordis.tracker')

const cap = s => s.length > LIMITS.text ? s.slice(0, LIMITS.text) : s
/** LocalizedText (a string or `{tag: text}`), each string at most LIMITS.text; undefined when blank / not text. */
const textOf = v => {
  const t = localizedText(v)
  if (t === undefined || typeof t === 'string') return t === undefined ? undefined : cap(t)
  return Object.fromEntries(Object.entries(t).map(([k, s]) => [k, cap(s)]))
}
const plainOf = v => typeof v === 'string' ? cap(v) : undefined
const scalarOf = v => typeof v === 'string' ? cap(v) : (typeof v === 'number' && Number.isFinite(v)) || typeof v === 'boolean' || v === null ? v : undefined
const firstLine = e => String(e?.message ?? e ?? '').split('\n')[0].slice(0, 300)

/** `{event, value?}` from a handler spec (`'refresh'` or `{ event: 'open', value: 'docs' }`), else undefined. */
function handlerOf(v) {
  if (typeof v === 'string') v = { event: v }
  if (v === null || typeof v !== 'object' || typeof v.event !== 'string' || v.event === '' || v.event.length > 128) return undefined
  const value = scalarOf(v.value)
  return value === undefined ? { event: v.event } : { event: v.event, value }
}

/** An Image's source: `attachment` (a dsh attachment id) or `url` (http(s), `file:` or an absolute path). */
function imageOf(raw) {
  const a = typeof raw.attachment === 'string' ? raw.attachment : raw.attachment?.attachmentId
  if (typeof a === 'string' && ATTACHMENT.test(a)) return { attachment: a }
  const url = typeof raw.url === 'string' ? raw.url.trim() : ''
  if (url === '' || url.length > 2048 || /\s/.test(url)) return undefined
  if (/^https?:\/\/[^/]/i.test(url) || /^file:\/\//i.test(url) || url.startsWith('/')) return { url }
  return undefined
}
const pixels = v => Number.isInteger(v) && v > 0 && v <= 16384 ? v : undefined

/**
 * A render result as the app receives it: known nodes keep their known fields only (unknown types keep
 * `type` / `id`, the app shows them as "unsupported"), text is capped, styles are enums, at most
 * LIMITS.nodes nodes (`truncated`), containers deeper than LIMITS.depth show "…". Interactive nodes get an
 * id when they have none (`~n`, or when theirs repeats one); [handlers] maps each to its events.
 * [resolvePage] turns a ListItem's `page` (the plugin's own page id) into a full page id.
 */
export function sanitizeTree(input, { resolvePage = () => undefined } = {}) {
  let count = 0
  let truncated = false
  let auto = 0
  const handlers = new Map()
  const idOf = (raw, events) => {
    let id = typeof raw.id === 'string' && raw.id !== '' && raw.id.length <= 64 ? raw.id : undefined
    if (events.length === 0) return id
    if (id === undefined || handlers.has(id)) { do id = `~${++auto}`; while (handlers.has(id)) }
    handlers.set(id, new Set(events))
    return id
  }
  const visit = (raw, depth) => {
    if (typeof raw === 'string') raw = { type: 'Text', text: raw }
    if (raw === null || typeof raw !== 'object' || Array.isArray(raw) || typeof raw.type !== 'string' || raw.type === '') return undefined
    if (count >= LIMITS.nodes) { truncated = true; return undefined }
    count++
    const type = raw.type.slice(0, 64)
    const out = { type }
    const set = (k, v) => { if (v !== undefined) out[k] = v }
    let handler
    switch (type) {
      case 'Column': case 'Row': case 'Card': {
        if (type === 'Card') set('title', textOf(raw.title))
        const kids = Array.isArray(raw.children) ? raw.children : []
        out.children = []
        if (depth >= LIMITS.depth) {
          if (kids.length > 0 && count < LIMITS.nodes) { count++; out.children.push({ type: 'Text', text: '…', style: 'caption' }) }
        } else for (const k of kids) {
          const n = visit(k, depth + 1)
          if (n !== undefined) out.children.push(n)
          if (truncated) break
        }
        break
      }
      case 'Text':
        set('text', textOf(raw.text))
        if (TEXT_STYLES.has(raw.style)) out.style = raw.style
        break
      case 'Markdown': set('markdown', textOf(raw.markdown ?? raw.text)); break
      case 'Image': {
        const src = imageOf(raw)
        const alt = textOf(raw.alt)
        if (src === undefined) return { type: 'Text', text: alt ?? '[image]', style: 'caption' }
        Object.assign(out, src)
        set('alt', alt)
        set('width', pixels(raw.width ?? raw.attachment?.width))
        set('height', pixels(raw.height ?? raw.attachment?.height))
        break
      }
      case 'ListItem':
        set('title', textOf(raw.title ?? raw.text))
        set('subtitle', textOf(raw.subtitle))
        set('trailing', textOf(raw.trailing))
        if (typeof raw.page === 'string') set('page', resolvePage(raw.page))
        handler = ['onClick', handlerOf(raw.onClick)]
        break
      case 'Switch':
        set('title', textOf(raw.title ?? raw.text))
        set('subtitle', textOf(raw.subtitle))
        out.checked = raw.checked === true
        handler = ['onChange', handlerOf(raw.onChange)]
        break
      case 'Input': {
        set('title', textOf(raw.title))
        set('placeholder', textOf(raw.placeholder))
        if (raw.multiline === true) out.multiline = true
        const value = plainOf(raw.value) ?? ''
        // Write-only: a secret's value never goes back to the screen, only whether one is set.
        if (raw.secret === true) { out.secret = true; if (value !== '') out.filled = true } else out.value = value
        handler = ['onChange', handlerOf(raw.onChange)]
        break
      }
      case 'Choice': {
        set('title', textOf(raw.title))
        const options = []
        for (const o of Array.isArray(raw.options) ? raw.options.slice(0, LIMITS.options) : []) {
          const value = typeof o === 'string' ? o : typeof o?.value === 'string' ? o.value : undefined
          if (value === undefined || value.length > 256 || options.some(x => x.value === value)) continue
          options.push({ value, label: textOf(o?.label) ?? value })
        }
        out.options = options
        const values = new Set(options.map(o => o.value))
        if (raw.multiple === true) {
          out.multiple = true
          out.selected = [...new Set((Array.isArray(raw.selected) ? raw.selected : [raw.selected]).filter(v => values.has(v)))]
        } else if (values.has(raw.selected)) out.selected = raw.selected
        handler = ['onChange', handlerOf(raw.onChange)]
        break
      }
      case 'Button':
        set('text', textOf(raw.text ?? raw.title))
        if (BUTTON_VARIANTS.has(raw.variant)) out.variant = raw.variant
        handler = ['onClick', handlerOf(raw.onClick)]
        break
      case 'Progress':
        if (typeof raw.value === 'number' && Number.isFinite(raw.value) && raw.indeterminate !== true) out.value = Math.min(1, Math.max(0, raw.value))
        set('text', textOf(raw.text))
        break
      default:
        // Not in this app's set: the app shows "unsupported: <type>"; children and fields are dropped.
        break
    }
    if (raw.enabled === false && NODE_TYPES.includes(type)) out.enabled = false
    if (handler?.[1] !== undefined) out[handler[0]] = handler[1]
    const id = idOf(raw, handler?.[1] !== undefined ? [handler[1].event] : [])
    if (id !== undefined) out.id = id
    return out
  }
  const tree = visit(input, 1)
  return { tree, truncated, handlers }
}

/** The Loader entry a ctx belongs to (its own fiber or the nearest ancestor's), as js patch 19 finds owners. */
export function entryOf(ctx) {
  let fiber
  try { fiber = ctx?.fiber } catch { return undefined }
  const seen = new Set()
  while (fiber !== undefined && fiber !== null && !seen.has(fiber)) {
    seen.add(fiber)
    if (fiber.entry) return fiber.entry
    const parent = fiber.parent?.fiber
    if (parent === fiber) break
    fiber = parent
  }
  return undefined
}

/**
 * The page registry behind the `androidPanel` service and the `android/ext/page/*` methods.
 * [notify](method, params): SDK notification; [bundleOf](page): the plugin name the app lists the page under;
 * [ready]: resolves once the ownership table is built.
 */
export function createPanels({ notify, log = () => {}, bundleOf = page => page.plugin, ready = () => undefined,
  locale = () => process.env.DSH_ANDROID_LOCALE ?? '', timers = globalThis, now = Date.now, limits = {} } = {}) {
  const L = { ...LIMITS, ...limits }
  const interval = 1000 / L.framesPerSecond
  const pages = new Map()
  let listTimer
  let disposed = false

  const view = p => ({ id: p.id, plugin: bundleOf(p), title: p.title, ...p.icon ? { icon: p.icon } : {}, entry: p.entry })
  const list = () => [...pages.values()].map(view)
  const listChanged = () => {
    if (disposed) return
    timers.clearTimeout(listTimer)
    listTimer = timers.setTimeout(() => notify('android.ext.pages', { pages: list() }), 200)
  }
  const withTimeout = (fn, ms, what) => new Promise((resolve, reject) => {
    const t = timers.setTimeout(() => reject(new Error(`${what} did not finish within ${ms / 1000} s`)), ms)
    Promise.resolve().then(fn).then(v => { timers.clearTimeout(t); resolve(v) }, e => { timers.clearTimeout(t); reject(e) })
  })

  /** Renders [page] once: a frame with the next revision (assigned when the render settles, so later = newer). */
  async function frameOf(page) {
    let result
    let error
    try {
      const raw = await withTimeout(() => page.render({ pageId: page.id, locale: locale() }), L.renderTimeoutMs, 'render')
      result = sanitizeTree(raw, { resolvePage: id => LOCAL_ID.test(id) ? `${page.plugin}.${id}` : pages.has(id) && id.startsWith(`${page.plugin}.`) ? id : undefined })
      if (result.tree === undefined) error = 'render returned no node'
    } catch (e) {
      error = firstLine(e) || 'render failed'
    }
    page.lastFrameAt = now()
    const revision = ++page.revision
    if (error !== undefined) {
      log('warn', `panel ${page.id}: ${error}`)
      page.handlers = new Map()
      return { pageId: page.id, revision, error: userError('panel-failed', { name: page.plugin, reason: error }) }
    }
    page.handlers = result.handlers
    return { pageId: page.id, revision, tree: result.tree, ...result.truncated ? { truncated: true } : {} }
  }

  // Pushes: only while open, whole trees, at most L.framesPerSecond per page; refreshes in between merge.
  function schedule(page) {
    if (page.gone || page.opens === 0) return
    page.dirty = true
    if (page.rendering || page.timer !== undefined) return
    page.timer = timers.setTimeout(() => { page.timer = undefined; void push(page) }, Math.max(0, page.lastFrameAt + interval - now()))
  }
  async function push(page) {
    if (page.gone || page.opens === 0 || !page.dirty) return
    page.dirty = false
    page.rendering = true
    let frame
    try { frame = await frameOf(page) } finally { page.rendering = false }
    if (!page.gone && page.opens > 0) notify('android.ext.page', frame)
    if (page.dirty) schedule(page)
  }

  function remove(page) {
    if (pages.get(page.id) !== page) return
    pages.delete(page.id)
    page.gone = true
    timers.clearTimeout(page.timer)
    // The app shows "plugin unloaded" instead of a page that no longer answers.
    if (page.opens > 0 && !disposed) notify('android.ext.page', { pageId: page.id, revision: ++page.revision, gone: true })
    listChanged()
  }

  /** `ctx.androidPanel.page(spec)` with the caller's ctx: the page is an effect of that plugin. */
  function register(ctx, spec) {
    const entry = entryOf(ctx)
    if (entry === undefined || typeof ctx?.effect !== 'function') throw new Error('androidPanel.page() must be called on a plugin\'s ctx (ctx.androidPanel.page(…))')
    if (spec === null || typeof spec !== 'object') throw new TypeError('androidPanel.page(spec): spec must be an object')
    const { id: local, render, action } = spec
    if (typeof local !== 'string' || !LOCAL_ID.test(local)) throw new TypeError(`androidPanel.page(): id ${JSON.stringify(local)} must match ${LOCAL_ID}`)
    if (typeof render !== 'function') throw new TypeError(`androidPanel.page(${local}): render must be a function`)
    if (action !== undefined && typeof action !== 'function') throw new TypeError(`androidPanel.page(${local}): action must be a function`)
    const entryKind = spec.entry ?? 'plugin-detail'
    if (!ENTRIES.includes(entryKind)) throw new TypeError(`androidPanel.page(${local}): entry must be one of ${ENTRIES.join(', ')}`)
    const title = textOf(spec.title)
    if (title === undefined) throw new TypeError(`androidPanel.page(${local}): title must be a non-blank string or {lang: text}`)
    const plugin = packageOfModule(entry.options?.name) ?? entry.options?.id ?? 'plugin'
    const id = `${plugin}.${local}`
    if (pages.has(id)) throw new Error(`androidPanel.page(): ${plugin} already has a page "${local}"`)
    const page = {
      id, plugin, rowId: entry.options?.id, title, icon: typeof spec.icon === 'string' && ICON.test(spec.icon) ? spec.icon : undefined, entry: entryKind,
      render, action, opens: 0, revision: 0, handlers: new Map(), lastFrameAt: -Infinity, timer: undefined, rendering: false, dirty: false, actions: [], gone: false,
    }
    const dispose = ctx.effect(() => {
      pages.set(id, page)
      listChanged()
      return () => remove(page)
    }, `androidPanel.page(${JSON.stringify(local)})`)
    // A callable disposer (`yield ctx.androidPanel.page(…)` in an effect works) that also refreshes.
    const handle = () => { dispose() }
    return Object.assign(handle, { id, refresh: () => schedule(page), dispose: handle })
  }

  const need = (params, key) => {
    const v = params?.[key]
    if (typeof v !== 'string' || v === '') throw new TypeError(`${key} must be a non-empty string`)
    return v
  }
  /** What a control sends: a scalar, or a list of strings (multiple choice). */
  const valueOf = v => Array.isArray(v) ? v.slice(0, L.options).filter(x => typeof x === 'string').map(cap) : scalarOf(v) ?? null

  const methods = {
    'android/ext/page/list': async () => { await ready(); return { pages: list() } },
    'android/ext/page/open': async params => {
      const pageId = need(params, 'pageId')
      const page = pages.get(pageId)
      if (page === undefined) return { error: userError('panel-unknown-page', { pageId }) }
      page.opens++
      page.dirty = false
      return frameOf(page)
    },
    'android/ext/page/close': async params => {
      const page = pages.get(need(params, 'pageId'))
      if (page !== undefined && page.opens > 0 && --page.opens === 0) { timers.clearTimeout(page.timer); page.timer = undefined; page.dirty = false }
      return {}
    },
    'android/ext/action': async params => {
      const pageId = need(params, 'pageId')
      const nodeId = need(params, 'nodeId')
      const event = need(params, 'event')
      const page = pages.get(pageId)
      if (page === undefined) return { error: userError('panel-unknown-page', { pageId }) }
      const t = now()
      page.actions = page.actions.filter(x => t - x < 1000)
      if (page.actions.length >= L.actionsPerSecond) return { error: userError('panel-rate-limited', { name: page.plugin }) }
      page.actions.push(t)
      // Only what the page's last frame offered: its own nodes, their own events.
      if (page.handlers.get(nodeId)?.has(event) !== true) { schedule(page); return { error: userError('panel-unknown-node', { pageId, nodeId }) } }
      try {
        const r = page.action === undefined ? undefined
          : await withTimeout(() => page.action({ pageId, nodeId, event, value: valueOf(params.value) }), L.actionTimeoutMs, 'action')
        // `{ error: 'text' }`: the plugin refused, in its own words.
        const refused = r !== null && typeof r === 'object' && r.error !== undefined ? firstLine(r.error) : ''
        return refused ? { error: userError('panel-refused', { name: page.plugin, reason: refused }) } : {}
      } catch (e) {
        log('warn', `panel ${page.id}: action ${event} failed: ${firstLine(e)}`)
        return { error: userError('panel-failed', { name: page.plugin, reason: firstLine(e) || 'action failed' }) }
      } finally {
        // The page shows the plugin's state after every action (a refused switch flips back).
        schedule(page)
      }
    },
  }

  const service = {
    [TRACKER]: { property: 'ctx', noShadow: true },
    /** Declares a page of the calling plugin; see ENGINE-CONTRACT §2.9. */
    page(spec) { return register(this?.ctx, spec) },
  }

  return {
    service, methods, register, list,
    dispose() {
      disposed = true
      timers.clearTimeout(listTimer)
      for (const page of pages.values()) { page.gone = true; timers.clearTimeout(page.timer) }
      pages.clear()
    },
  }
}

/* 对服务端渲染好的 .md 内容做增强：Mermaid 图、代码高亮与复制、文件链接的键盘可达性。 */
(() => {
  'use strict'

  const MERMAID_SRC = '/vendor/mermaid.min.js?v=11.17.2'
  const HIGHLIGHT_SRC = '/vendor/highlight.min.js?v=11.13.0'
  const MAX_DIAGRAM_CHARS = 20000
  const MAX_DIAGRAM_EDGES = 300
  const MAX_HIGHLIGHT_CHARS = 20000
  const MAX_CACHE_ENTRIES = 100
  const SVG_NS = 'http://www.w3.org/2000/svg'

  const processed = new WeakSet()
  const diagrams = new WeakMap()
  const diagramCache = new Map()
  const pendingDiagrams = new Map()
  const scriptLoads = new Map()
  let renderQueue = Promise.resolve()
  let renderSeq = 0
  let instanceSeq = 0
  let layoutHandler = null
  let zoomUi = null

  // ---------- 通用工具 ----------

  function el(tag, className, text) {
    const node = document.createElement(tag)
    if (className) node.className = className
    if (text !== undefined) node.textContent = text
    return node
  }

  function button(label, action, onClick) {
    const node = el('button', 'rich-btn', label)
    node.type = 'button'
    node.dataset.richAction = action
    node.addEventListener('click', event => {
      event.preventDefault()
      event.stopPropagation()
      onClick(node)
    })
    return node
  }

  // 本地资源只加载一次；失败后保持失败状态，由用户刷新页面重试。
  function loadScript(src, ready) {
    if (!scriptLoads.has(src)) {
      scriptLoads.set(src, new Promise((resolve, reject) => {
        const script = document.createElement('script')
        script.src = src
        script.async = true
        script.onload = () => {
          try {
            const lib = ready()
            if (!lib) throw new Error('资源不可用')
            resolve(lib)
          } catch (error) { reject(error) }
        }
        script.onerror = () => { script.remove(); reject(new Error('资源加载失败')) }
        document.head.append(script)
      }))
    }
    return scriptLoads.get(src)
  }

  function languageOf(code) {
    for (const name of code.classList) {
      if (name.startsWith('language-')) return name.slice(9).toLowerCase()
    }
    return ''
  }

  function selectContents(node) {
    const selection = window.getSelection()
    if (!selection || !node) return
    const range = document.createRange()
    range.selectNodeContents(node)
    selection.removeAllRanges()
    selection.addRange(range)
  }

  async function copyText(text, trigger, hint, reveal) {
    const label = trigger.dataset.label || trigger.textContent
    trigger.dataset.label = label
    clearTimeout(trigger._copyTimer)
    try {
      if (!navigator.clipboard || !navigator.clipboard.writeText) throw new Error('剪贴板不可用')
      await navigator.clipboard.writeText(text)
      hint.classList.add('hidden')
      trigger.textContent = '已复制'
      trigger.classList.add('copied')
      trigger._copyTimer = setTimeout(() => {
        trigger.textContent = label
        trigger.classList.remove('copied')
      }, 1500)
    } catch {
      trigger.textContent = label
      trigger.classList.remove('copied')
      hint.textContent = '浏览器未允许复制，已选中内容，请手动复制（⌘C 或 Ctrl+C）。'
      hint.classList.remove('hidden')
      selectContents(reveal())
    }
  }

  function copyHint() {
    const hint = el('div', 'rich-copy-hint hidden')
    hint.setAttribute('role', 'status')
    return hint
  }

  function withLayout(node, change) {
    if (layoutHandler && node.isConnected) layoutHandler(node, change)
    else change()
  }

  // ---------- 代码块 ----------

  function enhanceCode(pre, code, language, streaming) {
    const source = code.textContent
    const block = el('div', 'rich-block rich-code')
    const bar = el('div', 'rich-toolbar')
    const actions = el('div', 'rich-actions')
    const hint = copyHint()
    actions.append(button('复制', 'copy', trigger => copyText(source, trigger, hint, () => code)))
    bar.append(el('span', 'rich-label', language || '代码'), actions)
    pre.replaceWith(block)
    block.append(bar, hint, pre)
    if (streaming || !language || source.length > MAX_HIGHLIGHT_CHARS) return
    if (['text', 'txt', 'plain', 'plaintext'].includes(language)) return
    loadScript(HIGHLIGHT_SRC, () => window.hljs).then(hljs => {
      if (!hljs.getLanguage(language)) return
      const result = hljs.highlight(source, { language, ignoreIllegals: true })
      code.innerHTML = result.value
      code.classList.add('hljs')
    }).catch(() => { /* 高亮不可用时保持纯文本 */ })
  }

  // ---------- Mermaid 安全检查 ----------

  class DiagramError extends Error {
    constructor(message, kind = 'syntax', detail = '') {
      super(message)
      this.kind = kind
      this.detail = detail
    }
  }

  function unsafe(what) {
    return new DiagramError(`图中包含不允许的${what}，已停止渲染。`, 'unsafe')
  }

  function codePoint(value) {
    return Number.isInteger(value) && value > 0 && value <= 0x10ffff ? String.fromCodePoint(value) : ''
  }

  // 还原常见的实体和转义写法，只用于检查，不参与渲染。
  function decodeForCheck(text) {
    const named = { lt: '<', gt: '>', lpar: '(', rpar: ')', colon: ':', commat: '@', amp: '&', quot: '"', sol: '/', semi: ';' }
    return text
      .replace(/[&#]#?(\d+);/g, (_, n) => codePoint(Number(n)))
      .replace(/&#x([0-9a-f]+);?/gi, (_, n) => codePoint(parseInt(n, 16)))
      .replace(/[&#]([a-z]+);/gi, (all, name) => named[name.toLowerCase()] ?? all)
      .replace(/\\u([0-9a-f]{4})/gi, (_, n) => codePoint(parseInt(n, 16)))
      .replace(/\\x([0-9a-f]{2})/gi, (_, n) => codePoint(parseInt(n, 16)))
  }

  function decodeCss(text) {
    return text
      .replace(/\/\*[\s\S]*?\*\//g, '')
      .replace(/\\([0-9a-f]{1,6})\s?/gi, (_, n) => codePoint(parseInt(n, 16)))
      .replace(/\\([^\n])/g, '$1')
  }

  const FORBIDDEN_TAG = /<\s*\/?\s*(?:(?:a|img|image|picture|video|audio|iframe|frameset|embed|applet|link|style|script|svg|foreignobject)(?=[\s/>]|$)|(?:object|source|track|input|form|meta|base|body|use|feimage)\s[^>]*\b(?:data|src|srcset|href|action|background|http-equiv|style)\s*=)/i
  const CSS_RESOURCE = /url\s*\(|@import|image-set\s*\(|cross-fade\s*\(/i
  // 交互语句要求关键字后跟参数，单独作为节点名的 link、click 不受影响。
  const INTERACTION = /(?:^|[;\n])[ \t]*(?:click|links?|callback)[ \t]+[^\s\-=<>~.:;,]/i
  const SEQUENCE_EXTRA = /(?:^|[;\n])[ \t]*(?:properties|details)[ \t]+[^\s:\-=<>]+[ \t]*:/i

  function checkSource(source) {
    const text = source.replace(/\r\n?/g, '\n')
    if (!text.trim()) throw new DiagramError('图的内容为空。')
    if (text.length > MAX_DIAGRAM_CHARS) {
      throw new DiagramError(`图的内容超过 ${MAX_DIAGRAM_CHARS} 个字符，已停止渲染。`, 'limit')
    }
    if (text.includes('%%{')) throw unsafe('初始化指令')
    const body = text.replace(/^\s*%%[^\n]*\n?/gm, '').trimStart()
    if (/^\s*-{3}/.test(text) || /^-{3}/.test(body)) throw unsafe('YAML 配置头')
    if (INTERACTION.test(body)) throw unsafe('点击或跳转语句')
    if (/^sequenceDiagram/i.test(body) && SEQUENCE_EXTRA.test(body)) throw unsafe('参与者属性语句')
    const decoded = decodeForCheck(text)
    for (const candidate of [text, decoded]) {
      if (FORBIDDEN_TAG.test(candidate)) throw unsafe('HTML 标签')
      if (CSS_RESOURCE.test(candidate)) throw unsafe('外部资源引用')
    }
    // 样式语句里用 CSS 转义或注释拆开的外部引用同样拒绝。
    for (const line of decoded.split(/[\n;]/)) {
      if (/(?:^|\s)(?:style|classDef|linkStyle|cssClass)\s/i.test(line) && /[\\]|\/\*/.test(line) && CSS_RESOURCE.test(decodeCss(line))) {
        throw unsafe('外部资源引用')
      }
    }
    // @{...} 节点属性：检查到源码末尾，避免用引号里的右花括号绕过。
    const metaStart = text.indexOf('@{')
    if (metaStart >= 0) {
      const meta = decodeForCheck(text.slice(metaStart))
      if (/(?:^|[\s{,?&!*"'\[])img["']?\s*(?::|\n\s*:)/m.test(meta) || /\?\s*["']?img["']?/.test(meta)) {
        throw unsafe('图片属性')
      }
    }
  }

  function valuesOf(collection) {
    if (!collection) return []
    if (collection instanceof Map) return [...collection.values()]
    if (Array.isArray(collection)) return collection
    return typeof collection === 'object' ? Object.values(collection) : []
  }

  function readSafely(db, method) {
    try { return typeof db[method] === 'function' ? db[method]() : null } catch { return null }
  }

  // 渲染前再看一遍解析结果，拦住绕过文本检查的图片和交互。
  async function checkParsed(mermaid, source) {
    const parse = mermaid.mermaidAPI && mermaid.mermaidAPI.getDiagramFromText
    if (!parse) return
    const diagram = await parse(source)
    const db = diagram && diagram.db
    if (!db) return
    const nodes = [...valuesOf(readSafely(db, 'getVertices')), ...valuesOf(readSafely(db, 'getClasses'))]
    for (const node of nodes) {
      if (!node || typeof node !== 'object') continue
      if (node.img) throw unsafe('图片属性')
      if (node.link || node.haveCallback || (Array.isArray(node.classes) && node.classes.includes('clickable'))) {
        throw unsafe('点击或跳转语句')
      }
      const styles = [...valuesOf(node.styles), ...valuesOf(node.textStyles)].join(';')
      if (styles && CSS_RESOURCE.test(decodeCss(styles))) throw unsafe('外部资源引用')
    }
    for (const edge of valuesOf(readSafely(db, 'getEdges'))) {
      const styles = edge && edge.style ? valuesOf(edge.style).join(';') : ''
      if (styles && CSS_RESOURCE.test(decodeCss(styles))) throw unsafe('外部资源引用')
    }
    for (const actor of valuesOf(readSafely(db, 'getActors'))) {
      if (!actor || typeof actor !== 'object') continue
      if (actor.properties && actor.properties.icon) throw unsafe('图片属性')
      if (actor.links && Object.keys(actor.links).length) throw unsafe('点击或跳转语句')
    }
  }

  // ---------- SVG 清理与复用 ----------

  const REMOVED_TAGS = new Set(['script', 'iframe', 'frame', 'object', 'embed', 'img', 'image', 'video', 'audio',
    'source', 'track', 'picture', 'link', 'meta', 'base', 'form', 'input', 'button', 'textarea', 'select',
    'animate', 'animatemotion', 'animatetransform', 'set', 'handler', 'portal', 'template'])
  const URL_ATTRS = new Set(['href', 'xlink:href', 'src', 'srcset', 'action', 'formaction', 'poster', 'background',
    'data', 'ping', 'srcdoc', 'lowsrc', 'dynsrc'])
  const LOCAL_REF = /^#[^\s"'()]+$/

  function hasExternalCss(value) {
    const css = decodeCss(value)
    if (/@import|image-set\s*\(|cross-fade\s*\(|expression\s*\(|-moz-binding|javascript:/i.test(css)) return true
    const refs = css.matchAll(/url\s*\(\s*(['"]?)([^'")]*)\1?\s*\)?/gi)
    for (const ref of refs) if (!LOCAL_REF.test(ref[2].trim())) return true
    return false
  }

  function sanitizeSvg(markup) {
    // template 里的内容不会执行脚本或加载资源。
    const template = document.createElement('template')
    template.innerHTML = markup
    const svg = template.content.querySelector('svg')
    if (!svg || svg.namespaceURI !== SVG_NS) throw new DiagramError('图渲染结果无效。')
    for (const node of [svg, ...svg.querySelectorAll('*')]) {
      const tag = node.localName.toLowerCase()
      if (node !== svg && REMOVED_TAGS.has(tag)) { node.remove(); continue }
      if (tag === 'style') {
        if (node !== svg.firstElementChild && node.parentNode !== svg) { node.remove(); continue }
        if (hasExternalCss(node.textContent)) {
          node.textContent = decodeCss(node.textContent)
            .replace(/@import[^;]*;?/gi, '')
            .replace(/url\s*\(\s*(['"]?)(?!#)[^)]*\)?/gi, 'none')
          if (hasExternalCss(node.textContent)) node.remove()
        }
        continue
      }
      for (const attr of [...node.attributes]) {
        const name = attr.name.toLowerCase()
        const value = attr.value.trim()
        if (name.startsWith('on') || name === 'target') { node.removeAttributeNode(attr); continue }
        if (URL_ATTRS.has(name) || attr.localName.toLowerCase() === 'href') {
          if (tag === 'a' || !LOCAL_REF.test(value) || node.namespaceURI !== SVG_NS) node.removeAttributeNode(attr)
          continue
        }
        if (/url|\\|@import|image-set|cross-fade|javascript/i.test(value) && !name.startsWith('data-') && !name.startsWith('aria-') && name !== 'id' && name !== 'class' && hasExternalCss(value)) {
          node.removeAttributeNode(attr)
        }
      }
      if (tag === 'a') {
        // 去掉链接外壳，保留里面的图形。
        const group = document.createElementNS(node.namespaceURI, node.namespaceURI === SVG_NS ? 'g' : 'span')
        for (const attr of [...node.attributes]) group.setAttribute(attr.name, attr.value)
        group.append(...node.childNodes)
        node.replaceWith(group)
      }
    }
    return svg
  }

  function escapeRegExp(text) {
    return text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
  }

  // 每次插入都换一套新的 id，避免同一张图重复出现时箭头和样式互相串用。
  function instantiate(entry) {
    const svg = entry.svg.cloneNode(true)
    const prefix = `rcv${++instanceSeq}-`
    const nodes = [svg, ...svg.querySelectorAll('*')]
    const ids = new Map()
    for (const node of nodes) {
      const id = node.getAttribute('id')
      if (id) ids.set(id, prefix + id)
    }
    const remap = id => ids.get(id) || id
    const remapUrls = value => value.replace(/url\(\s*(['"]?)#([^'")]+)\1\s*\)/g, (all, quote, id) => `url(${quote}#${remap(id.trim())}${quote})`)
    let selectorPattern = null
    for (const node of nodes) {
      if (node.localName === 'style') {
        if (!selectorPattern && ids.size) {
          // 形似十六进制颜色的 id 不在样式表里替换，避免改坏颜色值。
          const alternatives = [...ids.keys()].filter(id => !/^[0-9a-f]{3,8}$/i.test(id))
            .sort((a, b) => b.length - a.length).map(escapeRegExp).join('|') || '(?!)'
          selectorPattern = new RegExp(`#(${alternatives})(?![\\w-])`, 'g')
        }
        if (selectorPattern) node.textContent = node.textContent.replace(selectorPattern, (_, id) => '#' + remap(id))
        continue
      }
      for (const attr of [...node.attributes]) {
        const name = attr.name
        const value = attr.value
        if (name === 'id') node.setAttribute('id', remap(value))
        else if (attr.localName === 'href' && value.startsWith('#')) attr.value = '#' + remap(value.slice(1))
        else if (/^aria-(labelledby|describedby|controls|owns|details|activedescendant)$/.test(name) || name === 'for') {
          attr.value = value.split(/\s+/).map(remap).join(' ')
        } else if (value.includes('url(')) attr.value = remapUrls(value)
      }
    }
    return svg
  }

  function measure(svg) {
    const box = (svg.getAttribute('viewBox') || '').trim().split(/[\s,]+/).map(Number)
    let width = box.length === 4 ? box[2] : 0
    let height = box.length === 4 ? box[3] : 0
    if (!(width > 0 && height > 0)) {
      width = parseFloat(svg.getAttribute('width')) || parseFloat(svg.style.maxWidth) || 600
      height = parseFloat(svg.getAttribute('height')) || 400
      svg.setAttribute('viewBox', `0 0 ${width} ${height}`)
    }
    return { width, height }
  }

  // ---------- Mermaid 渲染队列 ----------

  function loadMermaid() {
    return loadScript(MERMAID_SRC, () => {
      const mermaid = window.mermaid
      if (!mermaid || typeof mermaid.render !== 'function') return null
      mermaid.initialize({
        securityLevel: 'strict',
        startOnLoad: false,
        htmlLabels: false,
        flowchart: { htmlLabels: false },
        maxTextSize: MAX_DIAGRAM_CHARS,
        maxEdges: MAX_DIAGRAM_EDGES,
        suppressErrorRendering: true,
        deterministicIds: false
      })
      return mermaid
    })
  }

  function describeError(error) {
    if (error instanceof DiagramError) return error
    const detail = String((error && (error.message || error.str)) || error || '').trim()
    if (/edge limit exceeded/i.test(detail)) {
      return new DiagramError(`图的连线超过 ${MAX_DIAGRAM_EDGES} 条，已停止渲染。`, 'limit')
    }
    if (/no diagram type detected|unknown ?diagram/i.test(detail) || (error && error.name === 'UnknownDiagramError')) {
      return new DiagramError('无法识别这张图的类型。', 'syntax', detail.slice(0, 300))
    }
    const line = detail.match(/line\s+(\d+)/i)
    return new DiagramError(line ? `图的语法有误（第 ${line[1]} 行附近）。` : '图的语法有误，无法渲染。', 'syntax', detail.slice(0, 300))
  }

  function cleanupLeftovers(id) {
    for (const leftover of [id, 'd' + id, 'i' + id]) document.getElementById(leftover)?.remove()
  }

  async function renderDiagram(source) {
    checkSource(source)
    let mermaid
    try { mermaid = await loadMermaid() } catch {
      throw new DiagramError('图渲染资源加载失败，已显示源码。刷新页面可重试。', 'load')
    }
    const id = `rcm${++renderSeq}`
    try {
      await checkParsed(mermaid, source)
      const result = await mermaid.render(id, source)
      const svg = sanitizeSvg(result.svg)
      if (svg.getAttribute('aria-roledescription') === 'error') throw new DiagramError('图的语法有误，无法渲染。')
      return { svg, ...measure(svg) }
    } finally {
      cleanupLeftovers(id)
    }
  }

  function remember(source, entry) {
    diagramCache.set(source, entry)
    if (diagramCache.size > MAX_CACHE_ENTRIES) diagramCache.delete(diagramCache.keys().next().value)
    return entry
  }

  function cached(source) {
    const entry = diagramCache.get(source)
    if (entry) {
      diagramCache.delete(source)
      diagramCache.set(source, entry)
    }
    return entry
  }

  function requestDiagram(source, isWanted) {
    const hit = cached(source)
    if (hit) return Promise.resolve(hit)
    const pending = pendingDiagrams.get(source)
    if (pending) {
      pending.waiters.push(isWanted)
      return pending.promise
    }
    const job = { waiters: [isWanted] }
    job.promise = renderQueue.then(async () => {
      // 排队期间对应内容已被移除时跳过渲染。
      if (!job.waiters.some(wanted => wanted())) return null
      try {
        return remember(source, await renderDiagram(source))
      } catch (error) {
        return remember(source, { error: describeError(error) })
      }
    }).finally(() => pendingDiagrams.delete(source))
    renderQueue = job.promise.catch(() => null)
    pendingDiagrams.set(source, job)
    return job.promise
  }

  // ---------- 图的界面 ----------

  function requestFix(view) {
    const prompt = document.querySelector('#prompt')
    if (!prompt) return
    const { message, detail } = view.entry.error
    const longest = Math.max(2, ...(view.source.match(/`+/g) || []).map(run => run.length))
    const fence = '`'.repeat(longest + 1)
    const reason = detail && !detail.includes(message) ? `${message}\n渲染器提示：${detail}` : message
    const request = `请修正下面这张无法渲染的 Mermaid 图，保持原意，不要使用 click 和初始化指令。\n原因：${reason}\n\n${fence}mermaid\n${view.source.replace(/\n+$/, '')}\n${fence}`
    const existing = prompt.value.replace(/\s+$/, '')
    prompt.value = existing ? `${existing}\n\n${request}` : request
    prompt.dispatchEvent(new Event('input', { bubbles: true }))
    prompt.focus()
    prompt.setSelectionRange(prompt.value.length, prompt.value.length)
    prompt.scrollTop = prompt.scrollHeight
  }

  function setSourceMode(view, showSource) {
    view.showSource = showSource
    if (!view.canvas || !view.toggle) return
    view.canvas.classList.toggle('hidden', showSource)
    view.pre.classList.toggle('hidden', !showSource)
    view.toggle.textContent = showSource ? '查看图' : '查看源码'
    view.toggle.setAttribute('aria-pressed', String(showSource))
    view.block.dataset.view = showSource ? 'source' : 'diagram'
  }

  function showResult(view, entry) {
    view.entry = entry
    view.actions.replaceChildren()
    const copy = button('复制源码', 'copy', trigger => copyText(view.source, trigger, view.hint, () => {
      setSourceMode(view, true)
      return view.code
    }))
    if (entry.error) {
      view.canvas.remove()
      view.canvas = null
      view.block.classList.add('failed')
      view.block.dataset.state = 'error'
      const reason = el('div', 'rich-diagram-error', entry.error.message)
      if (entry.error.detail) reason.title = entry.error.detail
      view.bar.after(reason)
      view.pre.classList.remove('hidden')
      if (view.allowFix && entry.error.kind !== 'load') {
        view.actions.append(button('让助手修正', 'fix', () => requestFix(view)))
      }
      view.actions.append(copy)
      return
    }
    const svg = instantiate(entry)
    svg.removeAttribute('height')
    svg.style.maxWidth = 'none'
    svg.style.width = `${Math.ceil(entry.width)}px`
    // 略宽的图可以缩小一点，再宽就横向滚动，保证文字可读。
    svg.style.minWidth = `${Math.ceil(entry.width * 0.75)}px`
    svg.style.height = 'auto'
    svg.setAttribute('width', String(Math.ceil(entry.width)))
    view.canvas.className = 'rich-diagram-canvas'
    view.canvas.replaceChildren(svg)
    view.toggle = button('查看源码', 'toggle', () => setSourceMode(view, !view.showSource))
    view.actions.append(button('放大', 'zoom', () => openZoom(view)), view.toggle, copy)
    view.block.dataset.state = 'ready'
    setSourceMode(view, view.showSource)
  }

  function enhanceDiagram(pre, code, container, streaming) {
    if (streaming) {
      pre.replaceWith(el('div', 'rich-block rich-diagram-placeholder', '图生成中…'))
      return
    }
    const block = el('div', 'rich-block rich-diagram')
    block.dataset.state = 'loading'
    const bar = el('div', 'rich-toolbar')
    const actions = el('div', 'rich-actions')
    bar.append(el('span', 'rich-label', 'Mermaid 图'), actions)
    const view = {
      source: code.textContent, block, bar, actions, pre, code,
      hint: copyHint(),
      canvas: el('div', 'rich-diagram-loading', '正在绘制图…'),
      allowFix: container.hasAttribute('data-rich-fix'),
      showSource: false, toggle: null, entry: null
    }
    pre.classList.add('hidden')
    pre.replaceWith(block)
    block.append(bar, view.hint, view.canvas, pre)
    diagrams.set(block, view)
    const hit = cached(view.source)
    if (hit) { showResult(view, hit); return }
    const start = () => requestDiagram(view.source, () => block.isConnected).then(entry => {
      if (!block.isConnected) return
      if (!entry) { start(); return }
      withLayout(block, () => showResult(view, entry))
    })
    start()
  }

  // ---------- 放大查看 ----------

  function applyZoom(scale) {
    zoomUi.scale = Math.min(5, Math.max(0.2, scale))
    const svg = zoomUi.stage.firstElementChild
    if (svg) {
      svg.style.width = `${Math.round(zoomUi.entry.width * zoomUi.scale)}px`
      svg.style.height = `${Math.round(zoomUi.entry.height * zoomUi.scale)}px`
    }
    zoomUi.level.textContent = `${Math.round(zoomUi.scale * 100)}%`
  }

  function fitScale() {
    const width = Math.max(100, zoomUi.viewport.clientWidth - 48)
    const height = Math.max(100, zoomUi.viewport.clientHeight - 48)
    return Math.min(width / zoomUi.entry.width, height / zoomUi.entry.height)
  }

  function ensureZoomUi() {
    if (zoomUi) return zoomUi
    const dialog = el('dialog', 'rich-zoom-dialog')
    dialog.id = 'rich-zoom-dialog'
    dialog.setAttribute('aria-label', '放大查看图')
    const shell = el('div', 'rich-zoom-shell')
    const bar = el('div', 'rich-zoom-bar')
    const actions = el('div', 'rich-actions')
    const level = el('span', 'rich-zoom-level')
    const viewport = el('div', 'rich-zoom-viewport')
    const stage = el('div', 'rich-zoom-stage')
    const hint = copyHint()
    const pre = el('pre', 'rich-zoom-source hidden')
    viewport.append(stage)
    actions.append(
      button('缩小', 'zoom-out', () => applyZoom(zoomUi.scale / 1.25)),
      level,
      button('放大', 'zoom-in', () => applyZoom(zoomUi.scale * 1.25)),
      button('适应窗口', 'zoom-fit', () => applyZoom(fitScale())),
      button('原始大小', 'zoom-reset', () => applyZoom(1)),
      button('复制源码', 'copy', trigger => copyText(zoomUi.source, trigger, hint, () => {
        pre.textContent = zoomUi.source
        pre.classList.remove('hidden')
        return pre
      })),
      button('关闭', 'zoom-close', () => dialog.close())
    )
    bar.append(el('b', '', '查看图'), actions)
    shell.append(bar, hint, pre, viewport)
    dialog.append(shell)
    dialog.addEventListener('click', event => { if (event.target === dialog) dialog.close() })
    dialog.addEventListener('close', () => {
      if (dialog.open) return
      stage.replaceChildren()
      zoomUi.owner?.removeEventListener('close', closeZoom)
      zoomUi.owner = null
    })
    viewport.addEventListener('wheel', event => {
      if (!event.ctrlKey && !event.metaKey) return
      event.preventDefault()
      applyZoom(zoomUi.scale * (event.deltaY < 0 ? 1.1 : 1 / 1.1))
    }, { passive: false })
    document.body.append(dialog)
    zoomUi = { dialog, level, viewport, stage, hint, pre, scale: 1, entry: null, source: '', owner: null }
    return zoomUi
  }

  function closeZoom() {
    if (zoomUi && zoomUi.dialog.open) zoomUi.dialog.close()
  }

  function openZoom(view) {
    const ui = ensureZoomUi()
    const svg = instantiate(view.entry)
    svg.style.maxWidth = 'none'
    ui.entry = view.entry
    ui.source = view.source
    ui.hint.classList.add('hidden')
    ui.pre.classList.add('hidden')
    ui.stage.replaceChildren(svg)
    // 下层确认框被关闭时，一并关闭放大窗口。
    ui.owner?.removeEventListener('close', closeZoom)
    ui.owner = view.block.closest('dialog')
    ui.owner?.addEventListener('close', closeZoom)
    if (!ui.dialog.open) ui.dialog.showModal()
    const fit = fitScale()
    applyZoom(fit >= 1 ? Math.min(fit, 2) : Math.max(fit, 0.6))
    ui.viewport.scrollTo(0, 0)
  }

  // ---------- 扫描与视图状态 ----------

  function enhance(container) {
    const streaming = !!container.closest('[data-rich-stream]')
    for (const pre of container.querySelectorAll('pre')) {
      if (processed.has(pre) || pre.closest('.rich-block')) continue
      processed.add(pre)
      const code = pre.querySelector(':scope > code')
      if (!code) continue
      const language = languageOf(code)
      if (language === 'mermaid') enhanceDiagram(pre, code, container, streaming)
      else enhanceCode(pre, code, language, streaming)
    }
    for (const link of container.querySelectorAll('a.file-ref[data-path]')) {
      if (processed.has(link)) continue
      processed.add(link)
      link.setAttribute('role', 'button')
      link.setAttribute('tabindex', '0')
      const line = link.dataset.line
      link.title = `预览 ${link.dataset.path}${line ? ` 第 ${line} 行` : ''}`
    }
  }

  function scan(root) {
    if (!root || root.nodeType !== 1) return
    if (root.matches('.md')) enhance(root)
    for (const container of root.querySelectorAll('.md')) enhance(container)
  }

  function viewsIn(root) {
    return [...root.querySelectorAll('.rich-diagram')].map(block => diagrams.get(block)).filter(Boolean)
  }

  function captureState(root) {
    return viewsIn(root).map(view => ({ source: view.source, showSource: view.showSource }))
  }

  function restoreState(root, saved) {
    if (!saved || !saved.length) return
    const remaining = saved.slice()
    for (const view of viewsIn(root)) {
      const index = remaining.findIndex(item => item.source === view.source)
      if (index < 0) continue
      const [item] = remaining.splice(index, 1)
      if (item.showSource) setSourceMode(view, true)
    }
  }

  const observer = new MutationObserver(records => {
    const targets = new Set()
    for (const record of records) {
      if (!record.addedNodes.length) continue
      const target = record.target
      // 增强过程自身插入的节点不再处理，避免循环。
      if (target.nodeType === 1 && target.closest('.rich-block, .rich-zoom-dialog')) continue
      const owner = target.nodeType === 1 ? target.closest('.md') : null
      if (owner) { targets.add(owner); continue }
      for (const node of record.addedNodes) {
        if (node.nodeType === 1 && node.isConnected) targets.add(node)
      }
    }
    for (const target of targets) scan(target)
  })

  function startObserving() {
    observer.observe(document.body, { childList: true, subtree: true })
    scan(document.body)
  }

  window.RichContent = {
    enhance: scan,
    captureState,
    restoreState,
    onLayout(handler) { layoutHandler = handler }
  }

  if (document.body) startObserving()
  else document.addEventListener('DOMContentLoaded', startObserving, { once: true })
})()

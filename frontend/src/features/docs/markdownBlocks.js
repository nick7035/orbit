import { docSchema } from './docSchema.js'
import { HEAD, isBlankBlock, keeps, parseMarkdown, rawBlock, tableRows, toEditor, Unsupported, writeBlock } from './markdownNodes.js'

/**
 * .md 글 ↔ 편집기 문서. 고치지 않은 블록은 저장할 때 원문을 한 글자도 바꾸지 않아요.
 * 설계: docs/개인공간-문서-설계.md 3장
 *
 *   const { doc, source, reason } = openMarkdown(text)   // reason 이 있으면 보기만
 *   saveMarkdown(editor.state.doc, source)               // 저장할 글. 안전하지 않으면 UnsafeMarkdown
 *
 * ProseMirror 의 블록은 고치지 않으면 같은 객체로 남아요. 그래서 블록 객체로 원문을 찾아요.
 * 편집기는 꼭 이 doc 을 그대로 받아야 해요 (JSON 으로 바꿔 넣으면 모두 새 객체라 원문을 못 찾아요).
 */

/** text: 모양이 조금 달라질 수 있지만 글자는 다 있는 글. 서버에는 안 보내고 이 PC 에만 둬요 */
export class UnsafeMarkdown extends Error {
  constructor(text) {
    super('이 글을 그대로 저장할 수 없어요.')
    this.text = text
    this.code = 'DOC_UNSAFE'
  }
}

const LIST = new Set(['bulletList', 'orderedList', 'taskList'])
const plain = (mdast) => JSON.stringify(mdast, (key, value) => (key === 'position' ? undefined : value))
const isDefinition = (type) => type === 'definition' || type === 'footnoteDefinition'
const indentOf = (gap) => gap.slice(gap.lastIndexOf('\n') + 1)

/**
 * schema: 편집기의 editor.schema. 편집기는 같은 확장이라도 스키마를 새로 만들어서, 그 스키마의 문서만 받아요
 * @returns {{ doc, source, reason: null | 'MIXED_NEWLINES' }}
 */
export function openMarkdown(raw, schema = docSchema) {
  const bom = raw.startsWith('\uFEFF') ? '\uFEFF' : ''
  const body = raw.slice(bom.length)
  const crlf = body.split('\r\n').length - 1
  const breaks = body.match(/\r\n|\r|\n/g)?.length ?? 0
  const text = body.replace(/\r\n?/g, '\n')
  const mixed = crlf !== 0 && crlf !== breaks
  const oldMac = crlf === 0 && body.includes('\r')

  const tops = parseMarkdown(text).children
  const blocks = tops.map((mdast, i) => {
    const start = mdast.position.start.offset
    const src = text.slice(start, mdast.position.end.offset)
    let json
    try {
      json = toEditor(mdast, text)
      schema.nodeFromJSON(json).check()
      if (isBlankBlock(json) && src.trim()) json = rawBlock(src) // 편집기에서는 빈 줄이라 저장할 때 사라져요
    } catch (e) {
      if (!(e instanceof Unsupported) && !(e instanceof RangeError)) throw e
      json = rawBlock(src)
    }
    return { json, src, plain: plain(mdast), mdast, gap: text.slice(tops[i - 1]?.position.end.offset ?? 0, start) }
  })
  const doc = schema.nodeFromJSON({ type: 'doc', content: blocks.length ? blocks.map((b) => b.json) : [{ type: 'paragraph' }] })

  const origins = new WeakMap() // 편집기 블록 · 목록 항목 · 표의 줄 → 원문
  const twins = new Map() // 되돌리기 뒤처럼 객체는 다르지만 내용이 같은 것
  const remember = (node, origin) => {
    origins.set(node, origin)
    const key = JSON.stringify(node.toJSON())
    if (!twins.has(key)) twins.set(key, [])
    twins.get(key).push(origin)
  }
  blocks.forEach((b, i) => {
    const node = doc.child(i)
    b.type = node.type.name
    // 줄 안의 조각은 위치가 없을 때도 있어요 (주소로 만든 링크). 항목과 표의 줄만 봐요
    const parts = (LIST.has(b.type) || b.type === 'table') && b.mdast.children.map((m, k) => ({
      block: i, k, src: text.slice(m.position.start.offset, m.position.end.offset),
      gap: text.slice(b.mdast.children[k - 1]?.position.end.offset ?? m.position.start.offset, m.position.start.offset),
    }))
    if (LIST.has(b.type)) {
      b.items = parts
      parts.forEach((p, k) => {
        const [, marker, end] = p.src.match(/^(\d*)(.)/)
        Object.assign(p, { number: marker, end, indent: k ? indentOf(p.gap) : indentOf(b.gap) })
        remember(node.child(k), p)
      })
    }
    if (b.type === 'table') {
      b.cols = node.child(0).childCount
      b.align = JSON.stringify(b.mdast.align)
      b.delimiter = text.slice(b.mdast.children[0].position.end.offset, b.mdast.position.end.offset).split('\n')[1].trim()
      parts.forEach((p, k) => remember(node.child(k), p))
    }
    remember(node, { block: i })
    delete b.mdast
    delete b.json
  })

  const source = {
    blocks, origins, twins, bom, eol: crlf ? '\r\n' : '\n', written: new WeakMap(),
    tail: text.slice(tops.at(-1)?.position.end.offset ?? 0),
    defs: tops.filter((m) => isDefinition(m.type)).map((m) => text.slice(m.position.start.offset, m.position.end.offset)).join('\n\n'),
  }
  return { doc, source, reason: mixed || oldMac ? 'MIXED_NEWLINES' : null }
}

/** 복사한 조각처럼 원문이 없는 문서 → 글 */
export const writeMarkdown = (doc) => saveMarkdown(doc, openMarkdown('').source)

/** 편집기 문서 → 저장할 글. 바뀐 곳을 다시 읽어 확인하고, 잃는 것이 있으면 UnsafeMarkdown 을 던져요 */
export function saveMarkdown(doc, source) {
  const entries = locate(doc, source)
  const done = (text) => source.bom + (source.eol === '\n' ? text : text.replaceAll('\n', source.eol))
  if (!entries.length) return done(source.blocks.length ? '' : source.tail) // 빈 줄만 있던 파일은 그대로
  // 0: 원래 간격으로 이어요  1: 앞뒤 블록이 합쳐지면 바뀐 곳에 빈 줄을 넣어요
  // 2: 옮긴 블록이 들여쓰기 때문에 앞 목록에 들어가면 그 블록도 새로 써요
  let text
  for (const step of [0, 1, 2]) {
    text = join(entries, source, step)
    if (survives(entries, source)) return done(text)
  }
  throw new UnsafeMarkdown(done(text))
}

/** 블록마다 원문의 몇 번째 블록인지 찾아요. same: 고치지 않은 블록 */
function locate(doc, source) {
  const entries = []
  doc.forEach((node) => {
    // 고치지 않은 블록은 JSON 으로 바꾸지 않아요. 큰 문서에서 자동 저장마다 오래 걸려요
    const own = source.origins.get(node)
    if (own && own.k === undefined) {
      entries.push({ node, at: own.block, same: true })
      return
    }
    const json = node.toJSON()
    if (isBlankBlock(json)) return
    const before = entries.at(-1)?.at
    const origin = originOf(node, source, (o) => o.k === undefined, (o) => o.block === before + 1)
    entries.push({ node, json, at: origin?.block, same: !!origin })
  })
  // 머리말은 맨 앞에서만 머리말이에요. 그 위에 글을 써도 머리말을 앞에 둬요
  const head = entries.findIndex((e) => isRaw(e) && HEAD.test(e.node.textContent))
  if (head > 0) entries.unshift(...entries.splice(head, 1))
  // 고친 블록은 앞뒤의 고치지 않은 블록 사이에 딱 들어맞을 때만 자리를 알아요
  for (let i = 0; i < entries.length; i++) {
    if (entries[i].same) continue
    let end = i
    while (end < entries.length && !entries[end].same) end++
    const from = i ? entries[i - 1].at + 1 : 0
    const to = end < entries.length ? entries[end].at : source.blocks.length
    if (to - from === end - i) for (let k = i; k < end; k++) entries[k].at = from + k - i
    i = end
  }
  return entries
}

function originOf(node, { origins, twins }, fits, better) {
  const own = origins.get(node)
  if (own && fits(own)) return own
  const found = twins.get(JSON.stringify(node.toJSON()))?.filter(fits)
  return found?.find(better) ?? found?.[0]
}

function join(entries, source, step) {
  let out = ''
  let marker = null // 바로 앞 목록의 기호. 같으면 두 목록이 하나로 합쳐져요
  entries.forEach((e, i) => {
    const origin = source.blocks[e.at]
    const prev = entries[i - 1]
    const follows = origin && (i ? prev.at === e.at - 1 : e.at === 0)
    e.verbatim = e.same && (step < 2 || follows || isRaw(e))
    const kept = e.verbatim && (!prev || prev.verbatim)
    const sameTypes = origin?.type === e.node.type.name && (!prev || source.blocks[prev.at]?.type === prev.node.type.name)
    let gap = i ? '\n\n' : ''
    if (follows && (kept || (!step && sameTypes))) gap = origin.gap
    // 들여 쓴 블록은 첫 줄의 들여쓰기가 간격 쪽에 있어요
    else if (e.verbatim) gap += indentOf(origin.gap)
    let text
    if (LIST.has(e.node.type.name)) {
      const list = writeList(e, source, indentOf(gap), marker)
      text = list.text
      marker = list.marker
    } else {
      text = e.verbatim ? origin.src : e.node.type.name === 'table' ? writeTable(e, source, indentOf(gap)) : write(e, source, indentOf(gap))
      marker = null
    }
    // 맨 앞의 --- 는 뒤에 --- 가 또 있으면 머리말의 시작으로 읽혀요
    if (!i && e.node.type.name === 'horizontalRule' && (step || !follows || !e.verbatim)) text = '***'
    // 원문의 그 자리에 그대로 있으면 다시 읽어 볼 필요가 없어요
    e.kept = !!(e.verbatim && follows && gap === origin.gap && text === origin.src)
    e.out = gap + text
    out += e.out
  })
  // 원문의 첫 가로줄(---)도 뒤에 --- 가 새로 생기면 머리말의 시작이 돼요. 그때만 바꿔 써요
  const first = entries[0]
  if (first.node.type.name === 'horizontalRule' && HEAD.test(out)) {
    out = out.replace('---', '***')
    first.out = first.out.replace('---', '***')
    first.kept = first.verbatim = false
  }
  const last = entries.at(-1)
  const kept = last.at === source.blocks.length - 1 && source.blocks.length
  return out + (kept ? source.tail : '\n')
}

const indented = (text, indent) => (indent ? text.replace(/\n(?=[^\n])/g, `\n${indent}`) : text)

/** 블록을 새로 써요. 같은 블록을 자동 저장마다 다시 쓰지 않게 기억해요 */
function write({ node, json = node.toJSON() }, source, indent, style = {}) {
  const key = JSON.stringify(style)
  const cached = source.written.get(node) ?? {}
  if (cached[key] === undefined) {
    cached[key] = writeBlock(json, { ...style, defs: source.defs })
    source.written.set(node, cached)
  }
  return indented(cached[key], indent)
}

/** 목록은 고친 항목만 다시 쓰고, 나머지 항목은 원문 그대로 둬요 */
function writeList({ node, json = node.toJSON(), at, verbatim }, source, indent, avoid) {
  const ordered = node.type.name === 'orderedList'
  const items = json.content.map((item, k) => ({
    json: item, node: node.child(k),
    origin: originOf(node.child(k), source, (o) => o.k !== undefined && source.blocks[o.block].items
      && (source.blocks[o.block].type === 'orderedList') === ordered, (o) => o.block === at && o.k === k),
  }))
  const home = source.blocks[items.find((i) => i.origin)?.origin.block] ?? (LIST.has(source.blocks[at]?.type)
    && (source.blocks[at].type === 'orderedList') === ordered ? source.blocks[at] : null)
  let end = home?.items[0].end ?? (ordered ? '.' : '-')
  if (end === avoid) end = ordered ? (end === '.' ? ')' : '.') : (end === '-' ? '*' : '-')
  else if (verbatim) return { text: source.blocks[at].src, marker: end }

  const whole = home && items.length === home.items.length && items.every((i, k) => i.origin === home.items[k] || !i.origin)
  const repeated = home?.items.length > 1 && home.items.every((i) => i.number === home.items[0].number)
  const start = json.attrs?.start ?? 1
  let text = ''
  items.forEach((item, k) => {
    const { origin } = item
    const number = ordered ? String(whole ? home.items[k].number : repeated ? home.items[0].number : start + k) : ''
    const prev = items[k - 1]?.origin
    const inPlace = k > 0 && (whole || (origin && prev && prev.block === origin.block && prev.k === origin.k - 1))
    // 목록 전체의 들여쓰기가 달라졌으면 원래 간격을 쓰지 않아요. 앞 항목 안으로 들어가요
    const gap = inPlace && home.items[0].indent === indent ? (whole ? home.items[k] : origin).gap : k ? `\n${json.attrs?.spread ? '\n' : ''}${indent}` : ''
    const inner = k ? indentOf(gap) : indent
    let own = null
    if (origin && origin.indent === inner && origin.number.length === number.length) {
      own = number + end + origin.src.slice(number.length + 1)
    }
    text += gap + (own ?? write({
      node: item.node, json: { ...json, attrs: { ...json.attrs, start: Number(number) || 0 }, content: [item.json] },
    }, source, inner, ordered ? { delimiter: end, number } : { bullet: end }))
  })
  return { text, marker: end }
}

/** 표는 고친 줄만 다시 써요. 칸 수나 정렬이 바뀌면 전부 */
function writeTable(entry, source, indent) {
  const { node, json = node.toJSON() } = entry
  const lines = write(entry, source, '').split('\n')
  const rows = tableRows(json)
  const align = JSON.stringify(rows[0].map((c) => c?.attrs?.align ?? null))
  const home = [source.blocks[entry.at], ...source.blocks].find((b) => b?.type === 'table' && b.cols === rows[0].length && b.align === align
    && (b === source.blocks[entry.at] || source.origins.get(node.child(0))?.block === source.blocks.indexOf(b)))
  if (home) {
    const block = source.blocks.indexOf(home)
    lines[1] = home.delimiter
    node.forEach((row, _, r) => {
      const origin = originOf(row, source, (o) => o.block === block && o.k !== undefined, (o) => o.k === r)
      if (origin) lines[r ? r + 1 : 0] = origin.src
    })
  }
  return indented(lines.join('\n'), indent)
}

const isRaw = (e) => e.node.type.name === 'rawBlock'

/**
 * 다시 읽어도 블록마다 그대로인지. 고치지 않은 블록은 구문 트리까지, 고친 블록은 글자 · 링크 · 체크가 같아야 해요.
 * 바뀐 블록과 그 앞뒤만 잘라 읽어요. 뒤 블록이 그대로 읽히면 그 뒤도 원문과 같아요.
 * 잘라 읽어서 안 맞으면 (닫지 않은 <pre> 처럼) 통째로 한 번 더 봐요
 */
function survives(entries, source) {
  const defs = entries.filter((e) => isRaw(e) && /^\s*\[[^\]]+\]:/.test(e.node.textContent)).map((e) => e.node.textContent).join('\n\n')
  const sameDefs = defs === source.defs // 참조 정의를 고치거나 지우면 그것을 쓰던 글도 달라져서 다 읽어요
  return (sameDefs && nearChanges(entries, source)) || reads(entries, source, true, '', sameDefs)
}

function nearChanges(entries, source) {
  const near = (i) => [i - 1, i, i + 1].some((k) => entries[k] && !entries[k].kept)
  for (let from = 0; from < entries.length; from++) {
    if (!near(from)) continue
    let to = from
    while (to < entries.length && near(to)) to++
    if (!reads(entries.slice(from, to), source, from === 0, source.defs, true)) return false
    from = to
  }
  return true
}

/** defs: 잘라 읽을 때 뒤에 이어 붙일 참조 정의. [글][이름] 이 링크로 읽히게 해요 */
function reads(entries, source, head, defs, sameDefs) {
  const text = entries.map((e) => e.out).join('')
  const parsed = parseMarkdown(defs ? `${text}\n\n${defs}` : text, head)
    .children.filter((m) => m.position.start.offset < text.length)
  if (parsed.length !== entries.length) {
    // 원문 블록을 고치면 여러 블록이 될 수 있어요. 글자는 원문 그대로라 잃는 것이 없어요
    return entries.some((e) => !e.verbatim && isRaw(e)) && keepsVerbatim(parsed, entries, source)
  }
  return parsed.every((mdast, i) => {
    const e = entries[i]
    if (e.verbatim) return plain(mdast) === source.blocks[e.at].plain || !sameDefs
    if (isRaw(e)) return true
    const json = e.json ?? e.node.toJSON()
    try {
      return keeps(toEditor(mdast, text), json)
    } catch (error) {
      if (!(error instanceof Unsupported)) throw error
      // 목록이나 인용 안에 원문 블록을 넣으면 다음에는 전체가 원문 블록으로 열려요. 글이 다 있으면 돼요
      const raws = rawsIn(json)
      const all = bare(text.slice(mdast.position.start.offset, mdast.position.end.offset))
      return raws.length > 0 && raws.every((raw) => all.includes(bare(raw)))
    }
  })
}

const bare = (text) => text.replace(/[\s>]+/g, '')
const rawsIn = (json) => (json.type === 'rawBlock' ? [json.content?.[0]?.text ?? ''] : (json.content ?? []).flatMap(rawsIn))

function keepsVerbatim(parsed, entries, source) {
  const left = new Set(parsed.map(plain))
  return entries.every((e) => !e.verbatim || left.has(source.blocks[e.at].plain))
}

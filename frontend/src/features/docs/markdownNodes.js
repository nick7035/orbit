import { fromMarkdown } from 'mdast-util-from-markdown'
import { frontmatterFromMarkdown } from 'mdast-util-frontmatter'
import { gfmFromMarkdown, gfmToMarkdown } from 'mdast-util-gfm'
import { toMarkdown } from 'mdast-util-to-markdown'
import { frontmatter } from 'micromark-extension-frontmatter'
import { gfm } from 'micromark-extension-gfm'

/**
 * Markdown 구문 트리(mdast) ↔ 편집기 블록(docSchema 의 JSON).
 * 읽기와 쓰기가 같은 파서를 써서, 쓴 글을 바로 다시 읽어 뜻이 같은지 확인할 수 있어요 (writeBlock).
 */

// singleTilde: 취소선은 ~~ 만. GitHub 처럼 ~ 하나도 받으면 "2~13일, 14~59일" 이 취소선이 돼요
const PLAIN = { extensions: [gfm({ singleTilde: false })], mdastExtensions: [gfmFromMarkdown()] }
const WITH_HEAD = {
  extensions: [...PLAIN.extensions, frontmatter()],
  mdastExtensions: [...PLAIN.mdastExtensions, frontmatterFromMarkdown()],
}
// 머리말이 정말 있을 때만 머리말 문법을 켜요. 켜 둔 채 글이 가로줄(---)로 시작하면 파서가 뒤의 목록을 못 읽어요
export const HEAD = /^---[ \t]*\n(?:[^]*?\n)?---[ \t]*(?:\n|$)/

/** head: 글의 맨 앞부터인지. 가운데를 잘라 읽을 때는 --- 가 머리말이 아니에요 */
export const parseMarkdown = (text, head = true) => fromMarkdown(text, head && HEAD.test(text) ? WITH_HEAD : PLAIN)

/** 예쁜 블록으로 바꿀 수 없는 문법. 부르는 쪽이 원문 블록으로 열어요 */
export class Unsupported extends Error {}

const MARK_OF = { strong: 'bold', emphasis: 'italic', delete: 'strike' }
const NODE_OF = { bold: 'strong', italic: 'emphasis', strike: 'delete' }
// 원문에서 봐요. \[ \] 처럼 글자로 쓴 것은 체크박스가 아니에요
const EMPTY_TASK = /^(?:[-*+]|\d+[.)])\s+\[[ xX]\]\s*(?:\n|$)/
const BR = /^<br\s*\/?>$/i

const paragraph = (content = []) => (content.length ? { type: 'paragraph', content } : { type: 'paragraph' })
export const rawBlock = (src) => ({ type: 'rawBlock', content: src ? [{ type: 'text', text: src }] : [] })

// ── mdast → 편집기 ─────────────────────────────────────────

/** mdast 블록 하나 → 편집기 JSON. src 는 그 블록을 읽은 원문 전체 (위치로 잘라 써요) */
export function toEditor(node, src) {
  const slice = (n) => src.slice(n.position.start.offset, n.position.end.offset)

  const inline = (nodes, marks, inCell) => nodes.flatMap((n) => {
    const withMarks = (json) => (marks.length ? { ...json, marks } : json)
    switch (n.type) {
      case 'text':
        return n.value.split('\n').flatMap((line, i) => [
          ...(i ? [withMarks({ type: 'softBreak' })] : []),
          ...(line ? [withMarks({ type: 'text', text: line })] : []),
        ])
      case 'strong': case 'emphasis': case 'delete':
        return inline(n.children, addMark(marks, { type: MARK_OF[n.type] }), inCell)
      case 'link': {
        const inside = inline(n.children, addMark(marks, { type: 'link', attrs: { href: n.url, title: n.title ?? null } }), inCell)
        // [](주소) 처럼 글자가 없는 링크는 편집기에 둘 곳이 없어요. 사라지지 않게 원문 조각으로 둬요
        return inside.some((k) => k.text?.trim() || k.type === 'image' || k.type === 'rawInline')
          ? inside : [withMarks({ type: 'rawInline', attrs: { src: slice(n) } })]
      }
      case 'inlineCode':
        return n.value ? [{ type: 'text', text: n.value, marks: addMark(marks, { type: 'code' }) }] : []
      case 'break':
        return [withMarks({ type: 'hardBreak' })]
      case 'image':
        return [withMarks({ type: 'image', attrs: { src: n.url, alt: n.alt ?? null, title: n.title ?? null } })]
      case 'html':
        if (inCell && BR.test(n.value)) return [withMarks({ type: 'hardBreak' })]
        // 아래와 같아요
      case 'linkReference': case 'imageReference': case 'footnoteReference':
        // 줄이 바뀌면 다음 줄 앞에 인용(>)이나 목록 들여쓰기가 끼어 있어요
        return [withMarks({ type: 'rawInline', attrs: { src: slice(n).replace(/\n[ \t>]*/g, '\n') } })]
      default:
        throw new Unsupported(n.type)
    }
  })

  const blocks = (nodes) => {
    const out = nodes.map(block)
    return out.length ? out : [paragraph()]
  }

  const item = (n, task) => {
    let children = n.children
    // 빈 체크박스(- [ ])는 파서가 체크박스로 안 봐요
    const empty = task && n.checked == null
    if (empty) children = children.slice(1)
    const content = children.map(block)
    // 항목은 글로 시작해야 해요. "- - 글" 처럼 바로 다른 블록이면 빈 글을 앞에 둬요 (저장할 때는 빼요)
    if (empty || content[0]?.type !== 'paragraph') content.unshift(paragraph())
    return task
      ? { type: 'taskItem', attrs: { checked: empty ? !/^\S+\s+\[ \]/.test(slice(n)) : n.checked, spread: !!n.spread }, content }
      : { type: 'listItem', attrs: { spread: !!n.spread }, content }
  }

  const list = (n) => {
    const tasks = n.children.filter((i) => i.checked != null || isEmptyTask(i, slice(i))).length
    if (tasks && (n.ordered || tasks !== n.children.length)) throw new Unsupported('섞인 체크박스')
    const spread = !!n.spread
    const content = n.children.map((i) => item(i, tasks > 0))
    if (tasks) return { type: 'taskList', attrs: { spread }, content }
    return n.ordered
      ? { type: 'orderedList', attrs: { start: n.start ?? 1, spread }, content }
      : { type: 'bulletList', attrs: { spread }, content }
  }

  const table = (n) => {
    const cols = n.children[0].children.length
    if (n.children.some((row) => row.children.length > cols)) throw new Unsupported('칸이 넘치는 표')
    return {
      type: 'table',
      content: n.children.map((row, r) => ({
        type: 'tableRow',
        content: Array.from({ length: cols }, (_, c) => ({
          type: r ? 'tableCell' : 'tableHeader',
          attrs: { align: n.align?.[c] ?? null },
          content: [paragraph(inline(row.children[c]?.children ?? [], [], true))],
        })),
      })),
    }
  }

  const block = (n) => {
    switch (n.type) {
      case 'paragraph': return paragraph(inline(n.children, []))
      case 'heading': return { type: 'heading', attrs: { level: n.depth }, content: inline(n.children, []) }
      case 'blockquote': return { type: 'blockquote', content: blocks(n.children) }
      case 'thematicBreak': return { type: 'horizontalRule' }
      case 'code': return {
        type: 'codeBlock', attrs: { language: n.lang ?? null, meta: n.meta ?? null },
        content: n.value ? [{ type: 'text', text: n.value }] : [],
      }
      case 'list': return list(n)
      case 'table': return table(n)
      default: throw new Unsupported(n.type)
    }
  }
  return block(node)
}

function isEmptyTask(item, src) {
  const first = item.children[0]
  if (item.checked != null || !EMPTY_TASK.test(src) || first?.type !== 'paragraph' || first.children.length !== 1) return false
  const only = first.children[0]
  // 문서에 [x]: 주소 가 있으면 [x] 가 참조 링크로 읽혀요
  return only.type === 'text' || only.referenceType === 'shortcut' && /^x$/i.test(only.label)
}

const addMark = (marks, mark) => (marks.some((m) => m.type === mark.type) ? marks : [...marks, mark])

// ── 줄 안의 글 다듬기 ──────────────────────────────────────
// 편집기에서는 되지만 Markdown 으로 못 쓰는 모양을, 글자는 그대로 두고 쓸 수 있는 모양으로 바꿔요

const isBreak = (n) => n?.type === 'hardBreak' || n?.type === 'softBreak'
const marksOf = (n) => (n.marks ?? []).filter((m) => m.type === 'link' || m.type === 'code' || NODE_OF[m.type])
const has = (n, type) => !!n?.marks?.some((m) => m.type === type)
const without = (n, type) => ({ ...n, marks: n.marks.filter((m) => m.type !== type) })
const sameMark = (a, b) => a.type === b.type
  && (a.type !== 'link' || (a.attrs?.href === b.attrs?.href && (a.attrs?.title ?? null) === (b.attrs?.title ?? null)))

/** 글이 곧 주소인 링크. 주소만 적어도 링크로 읽혀서, 그냥 글과 같은 것으로 봐요 */
function isBareLink(n, mark) {
  const { text = '' } = n
  const href = mark.attrs?.href
  return !mark.attrs?.title && !has(n, 'code') && ((/^https?:\/\//i.test(text) && href === text) || (/^www\./i.test(text) && href === `http://${text}`)
    || (/^[^\s@]+@[^\s@]+$/.test(text) && href === `mailto:${text}`))
}

/** 주소만 적어도 같은 링크로 읽히는지. https://a.kr 뒤에 "에서" 가 붙으면 그것까지 주소가 되고, localhost 는 링크가 안 돼요 */
function readsAlone(content, i) {
  const own = marksOf(content[i]).filter((m) => m.type !== 'link')
  const beside = (step) => {
    const n = content[i + step]
    if (!n || isBreak(n)) return ''
    const word = n.type === 'text' ? n.text.match(step > 0 ? /^\S*/ : /\S*$/)[0] : null
    if (word === '') return ''
    const marks = marksOf(n)
    const plain = word && marks.length === own.length && marks.every((m) => own.some((o) => sameMark(o, m)))
    return plain && (word !== n.text || !content[i + step * 2]) ? word : null
  }
  const before = beside(-1)
  const after = beside(1)
  if (before == null || after == null) return false
  const { text, marks } = content[i]
  const { href } = marks.find((m) => m.type === 'link').attrs
  return parseMarkdown(before + text + after, false).children[0]?.children
    ?.some((n) => n.type === 'link' && n.url === href && n.children[0]?.value === text) ?? false
}

/** bare: 글이 곧 주소인 링크를 그냥 글로 볼지 */
export function cleanInline(content = [], bare = () => true) {
  let out = content.flatMap((n, at) => {
    // 링크 안에는 링크를 못 넣어요. [글][이름] 은 그 자체가 링크예요
    const linked = n.type === 'rawInline' && n.attrs.src.startsWith('[')
    const json = { ...n, marks: marksOf(n).filter((m) => m.type !== 'link' || !(linked || (isBareLink(n, m) && bare(content, at))))
      .filter((m) => m.type !== 'code' || n.type === 'text') }
    if (n.type !== 'text') return [json]
    return n.text.split('\n').flatMap((text, i) => [
      ...(i ? [{ type: 'softBreak', marks: json.marks }] : []),
      ...(text ? [{ ...json, text }] : []),
    ])
  })
  out = trimLines(out)
  joinCode(out)
  for (const mark of Object.keys(NODE_OF)) out = fitMark(out, mark)
  // 꾸밈이 같은 이웃 글자를 합쳐요
  return out.reduce((all, n) => {
    const last = all.at(-1)
    if (n.type === 'text' && last?.type === 'text' && last.marks.length === n.marks.length
      && n.marks.every((m) => last.marks.some((l) => sameMark(l, m)))) {
      all[all.length - 1] = { ...last, text: last.text + n.text }
    } else all.push(n)
    return all
  }, [])
}

/** 줄 앞뒤의 빈칸과 문단 끝의 줄 바꿈은 Markdown 에 없어요 */
function trimLines(nodes) {
  const lines = [[]]
  const breaks = []
  for (const n of nodes) {
    if (isBreak(n)) {
      breaks.push(n)
      lines.push([])
    } else lines.at(-1).push(n)
  }
  for (const line of lines) {
    const trim = (at, re) => {
      while (line.length && line.at(at).type === 'text' && !has(line.at(at), 'code')) {
        const text = line.at(at).text.replace(re, '')
        if (text) {
          line.splice(at, 1, { ...line.at(at), text })
          return
        }
        line.splice(at, 1)
      }
    }
    trim(0, /^[ \t]+/)
    trim(-1, /[ \t]+$/)
  }
  while (lines.length > 1 && !lines[0].length) { lines.shift(); breaks.shift() }
  while (lines.length > 1 && !lines.at(-1).length) { lines.pop(); breaks.pop() }
  return lines.flatMap((line, i) => {
    if (!i) return line
    // 빈 줄이 되면 문단이 나뉘어요. 글이 없는 줄은 센 줄 바꿈으로만 남겨요
    if (breaks[i - 1].type === 'softBreak' && (!line.length || !lines[i - 1].length)) {
      return [{ ...breaks[i - 1], type: 'hardBreak' }, ...line]
    }
    return [breaks[i - 1], ...line]
  })
}

const linkOf = (n) => n.marks.find((m) => m.type === 'link')
/** 이어진 코드의 일부만 굵으면 `a``b` 가 돼서 깨져요. 모두에게 있는 꾸밈만 남겨요 (링크는 [ ] 가 사이를 떼어 줘요) */
function joinCode(nodes) {
  for (let i = 0; i < nodes.length; i++) {
    if (!has(nodes[i], 'code') || nodes[i].type !== 'text') continue
    let j = i
    const joined = (n) => n?.type === 'text' && has(n, 'code')
      && (linkOf(n) ? !!linkOf(nodes[i]) && sameMark(linkOf(n), linkOf(nodes[i])) : !linkOf(nodes[i]))
    while (joined(nodes[j + 1])) j++
    const common = nodes[i].marks.filter((m) => nodes.slice(i, j + 1).every((n) => n.marks.some((x) => sameMark(x, m))))
    for (let k = i; k <= j; k++) nodes[k] = { ...nodes[k], marks: common }
    i = j
  }
}

const SPACE = /^\s$/u
const PUNCT = /^[\p{P}\p{S}]$/u

/** 이 글이 다른 글과 맞닿은 끝의 글자. 코드 · 링크 · 그림은 ` [ ! 같은 기호로 시작하고 끝나요 */
function edge(node, last) {
  if (!node || isBreak(node)) return ' '
  if (node.type !== 'text' || has(node, 'code') || has(node, 'link')) return '`'
  const chars = Array.from(node.text)
  return last ? chars.at(-1) : chars[0]
}

/**
 * **굵게(강조)**를 처럼 기호 바로 뒤에 글자가 붙으면 Markdown 은 굵게로 읽지 않아요 (한글 조사에서 흔해요).
 * 읽힐 때까지 끝의 기호를 꾸밈 밖으로 내보내요: **굵게(강조**)를
 */
function fitMark(nodes, mark) {
  const out = [...nodes]
  const ok = (inner, outer) => !SPACE.test(inner) && (!PUNCT.test(inner) || SPACE.test(outer) || PUNCT.test(outer))
  for (let i = 0; i < out.length; i++) {
    if (!has(out[i], mark)) continue
    let j = i
    while (has(out[j + 1], mark)) j++
    const cut = (at, last) => {
      const n = out[at]
      const chars = n.type === 'text' && !has(n, 'code') && !has(n, 'link') ? Array.from(n.text) : []
      if (chars.length < 2) {
        out[at] = without(n, mark)
        return 0
      }
      const one = last ? chars.pop() : chars.shift()
      const rest = { ...n, text: chars.join('') }
      const free = { ...without(n, mark), text: one }
      out.splice(at, 1, ...(last ? [rest, free] : [free, rest]))
      return 1
    }
    while (i <= j && (isBreak(out[i]) || !ok(edge(out[i], false), edge(out[i - 1], true)))) {
      j += cut(i, false)
      i++
    }
    while (j >= i && (isBreak(out[j]) || !ok(edge(out[j], true), edge(out[j + 1], false)))) {
      if (!cut(j, true)) j--
    }
    i = Math.max(i, j)
  }
  return out
}

/** 제목은 한 줄이에요 */
const oneLine = (content = []) => content.map((n) => (isBreak(n) ? { ...n, type: 'text', text: ' ' } : n))

// ── 편집기 → mdast ─────────────────────────────────────────

function phrasing(content, bare, inCell) {
  const build = (nodes, done) => {
    const out = []
    for (let i = 0; i < nodes.length;) {
      const n = nodes[i]
      let best = null
      for (const mark of n.marks) {
        if (mark.type === 'code' || done.includes(mark.type)) continue
        let end = i + 1
        while (end < nodes.length && nodes[end].marks.some((m) => sameMark(m, mark))) end++
        // 길게 이어진 꾸밈이 바깥. 길이가 같으면 링크가 바깥
        if (!best || end > best.end || (end === best.end && mark.type === 'link')) best = { mark, end }
      }
      if (best) {
        const children = build(nodes.slice(i, best.end), [...done, best.mark.type])
        out.push(best.mark.type === 'link'
          ? { type: 'link', url: best.mark.attrs?.href ?? '', title: best.mark.attrs?.title || null, children }
          : { type: NODE_OF[best.mark.type], children })
        i = best.end
        continue
      }
      const text = (value) => (out.at(-1)?.type === 'text' ? (out.at(-1).value += value) : out.push({ type: 'text', value }))
      if (n.type === 'text' && has(n, 'code')) out.push({ type: 'inlineCode', value: n.text })
      else if (n.type === 'text') text(n.text)
      else if (n.type === 'softBreak') text(inCell ? ' ' : '\n')
      else if (n.type === 'hardBreak') out.push(inCell ? { type: 'html', value: '<br>' } : { type: 'break' })
      else if (n.type === 'image') out.push({ type: 'image', url: n.attrs.src ?? '', alt: n.attrs.alt ?? '', title: n.attrs.title || null })
      else if (n.type === 'rawInline') out.push({ type: 'html', value: n.attrs.src })
      i++
    }
    return out
  }
  return build(cleanInline(content, bare), [])
}

const isBlank = (n) => (n.type === 'paragraph' && !cleanInline(n.content).length)
  || (n.type === 'rawBlock' && !n.content?.[0]?.text?.trim())
/** Markdown 에는 빈 문단이 없어요 */
export const isBlankBlock = isBlank

export function toMdast(node, bare = readsAlone) {
  const blocks = (nodes = []) => nodes.filter((n) => !isBlank(n)).map((n) => toMdast(n, bare))
  const list = (ordered) => ({
    type: 'list', ordered, start: ordered ? node.attrs?.start ?? 1 : null, spread: !!node.attrs?.spread,
    children: node.content.map((item) => {
      const children = blocks(item.content)
      const task = item.type === 'taskItem'
      const checked = task ? !!item.attrs?.checked : null
      const spread = !!item.attrs?.spread
      if (task && isBlank(item.content[0])) {
        const box = { type: 'paragraph', children: [{ type: 'html', value: checked ? '[x]' : '[ ]' }] }
        return { type: 'listItem', spread, checked: null, children: [box, ...children] }
      }
      return { type: 'listItem', spread, checked, children }
    }),
  })
  switch (node.type) {
    case 'paragraph': return { type: 'paragraph', children: phrasing(node.content, bare) }
    case 'heading': return { type: 'heading', depth: node.attrs.level, children: phrasing(oneLine(node.content), bare) }
    case 'blockquote': return { type: 'blockquote', children: blocks(node.content) }
    case 'horizontalRule': return { type: 'thematicBreak' }
    case 'codeBlock': return {
      type: 'code', lang: node.attrs?.language || null, meta: (node.attrs?.language && node.attrs?.meta) || null,
      value: node.content?.map((n) => n.text).join('') ?? '',
    }
    case 'bulletList': case 'taskList': return list(false)
    case 'orderedList': return list(true)
    case 'table': {
      const rows = tableRows(node)
      return {
        type: 'table', align: rows[0].map((c) => c?.attrs?.align ?? null),
        children: rows.map((row) => ({
          type: 'tableRow', children: row.map((c) => ({ type: 'tableCell', children: phrasing(cellContent(c), bare, true) })),
        })),
      }
    }
    case 'rawBlock': return { type: 'html', value: node.content?.[0]?.text ?? '' }
    default: throw new Error(`모르는 블록이에요: ${node.type}`)
  }
}

/** 줄마다 칸 수를 맞춰요. 붙여넣은 표의 합친 칸은 빈칸으로 채워요 */
export function tableRows(table) {
  const rows = table.content.map((row) => (row.content ?? []).flatMap((c) => [c, ...Array((c.attrs?.colspan ?? 1) - 1).fill(null)]))
  const cols = Math.max(1, ...rows.map((r) => r.length))
  return rows.map((r) => [...r, ...Array(cols - r.length).fill(null)])
}

/** 칸 안의 문단 여러 개는 줄 바꿈으로 이어요 */
const cellContent = (cell) => (cell?.content ?? []).filter((p) => !isBlank(p))
  .flatMap((p, i) => [...(i ? [{ type: 'hardBreak' }] : []), ...(p.content ?? [])])

// ── 견주기 ─────────────────────────────────────────────────

/** 뜻이 같은지 견줄 모양. 빈 문단처럼 Markdown 에 없는 것은 빼요 */
export function meaning(node) {
  const attrs = node.attrs ?? {}
  const kids = () => (node.content ?? []).filter((n) => !isBlank(n)).map(meaning)
  const line = (content) => cleanInline(content).map((n) => {
    const marks = n.marks.map((m) => (m.type === 'link' ? `link ${m.attrs?.href ?? ''} ${m.attrs?.title || ''}` : m.type)).sort()
    if (n.type === 'image') return ['image', n.attrs.src ?? '', n.attrs.alt ?? '', n.attrs.title || '', marks]
    if (n.type === 'rawInline') return ['raw', n.attrs.src, marks]
    // 줄 바꿈에 걸린 꾸밈은 보이지 않아요
    return n.type === 'text' ? [n.text, marks] : [n.type]
  })
  switch (node.type) {
    case 'paragraph': return ['p', line(node.content)]
    case 'heading': return ['h', attrs.level, line(oneLine(node.content))]
    case 'codeBlock': return ['code', attrs.language || '', (attrs.language && attrs.meta) || '', node.content?.map((n) => n.text).join('') ?? '']
    case 'rawBlock': return ['raw', (node.content?.[0]?.text ?? '').trimEnd()]
    case 'orderedList': return ['ol', attrs.start ?? 1, ...kids()]
    case 'taskItem': return ['task', !!attrs.checked, ...kids()]
    case 'table': return ['table', ...tableRows(node).map((row, r) => row.map((c) => [r ? '' : c?.attrs?.align ?? '',
      line(cellContent(c).map((n) => (n.type === 'softBreak' ? { ...n, type: 'text', text: ' ' } : n)))]))]
    default: return [node.type, ...kids()]
  }
}
const same = (a, b) => JSON.stringify(a) === JSON.stringify(b)

const linksOf = (json, found = new Map()) => {
  json.marks?.forEach((m) => { if (m.type === 'link' && json.text?.trim()) found.set(m.attrs?.href ?? '', isBareLink(json, m)) })
  json.content?.forEach((n) => linksOf(n, found))
  return found
}
/** 링크가 다 남았는지. 글로 적은 주소가 링크로 읽히는 것은 괜찮아요 */
function keepsLinks(got, want) {
  const after = linksOf(got)
  const before = linksOf(want)
  return [...before.keys()].every((href) => after.has(href)) && [...after].every(([href, bare]) => bare || before.has(href))
}

/** 블록 구조 · 글자 · 링크 · 체크처럼 잃으면 안 되는 것이 그대로인지. 꾸밈이 조금 달라지는 것은 봐줘요 (fitMark) */
export const keeps = (got, want) => essence(got) === essence(want) && keepsLinks(got, want)

function essence(node) {
  let words = ''
  const walk = (n) => {
    if (n.type === 'text') words += n.text
    else if (n.type === 'image') words += `![${n.attrs.alt ?? ''}](${n.attrs.src ?? ''})`
    else if (n.type === 'rawInline') words += n.attrs.src
    else if (n.type === 'table') tableRows(n).forEach((row) => row.forEach((c) => { words += '\u0001|'; cellContent(c).forEach(walk) }))
    else if (!isBreak(n) && !isBlank(n)) {
      words += `\u0001${n.type}${n.attrs?.level ?? ''}${n.type === 'taskItem' ? !!n.attrs?.checked : ''}`
      n.content?.forEach(walk)
      words += '\u0002'
    }
  }
  walk(node)
  return words.replace(/\s+/g, '')
}

// ── 쓰기 ───────────────────────────────────────────────────

const gfmOut = gfmToMarkdown({ tablePipeAlign: false })
const DELIMITER = { left: ':---', right: '---:', center: ':---:' }

function stringify(mdast, { bullet = '-', delimiter = '.' }) {
  const out = toMarkdown({ type: 'root', children: [mdast] }, {
    bullet, bulletOther: bullet === '-' ? '*' : '-', bulletOrdered: delimiter, listItemIndent: 'one', rule: '-',
    fences: true, extensions: [gfmOut],
  }).replace(/\n$/, '')
  if (mdast.type !== 'table') return out
  const lines = out.split('\n')
  lines[1] = `| ${mdast.align.map((a) => DELIMITER[a] ?? '---').join(' | ')} |`.replaceAll('| ', '|').replaceAll(' |', '|')
  return lines.join('\n')
}

const ESCAPE = /\\(?=[!-/:-@[-`{-~])/g
const MAX_TRIES = 60

/**
 * 블록 하나를 Markdown 으로. 쓴 글을 다시 읽어 뜻이 같은 것 중 가장 깔끔한 것을 골라요.
 * defs: 문서의 참조 정의들. 글에 이어 붙여 읽어야 [글][이름] 이 링크로 읽혀요
 */
export function writeBlock(json, { defs = '', ...style } = {}) {
  if (json.type === 'rawBlock') return stringify(toMdast(json), style)
  const want = meaning(json)
  const reads = (text) => {
    try {
      const parsed = parseMarkdown(defs ? `${text}\n\n${defs}` : text)
      const own = parsed.children.filter((n) => n.position.start.offset < text.length)
      if (own.length !== 1) return false
      const got = toEditor(own[0], text)
      return same(meaning(got), want) && keepsLinks(got, json)
    } catch (e) {
      if (e instanceof Unsupported) return false
      throw e
    }
  }
  const text = tidy(stringify(toMdast(json), style), json, reads)
  if (![...linksOf(json).values()].some(Boolean) || reads(text)) return text
  // 주소만 적어서는 링크가 달라지면 모두 <주소> 로 써요
  return tidy(stringify(toMdast(json, () => false), style), json, reads)
}

function tidy(base, json, reads) {
  // 도구는 [ _ * : 앞에 늘 \ 를 붙여요. 없어도 뜻이 같으면 떼요
  const spots = json.type === 'codeBlock' ? [] : [...base.matchAll(ESCAPE)].map((m) => m.index)
  if (!spots.length) return base
  const drop = (at) => base.split('').filter((_, i) => !at.has(i)).join('')
  const all = drop(new Set(spots))
  if (reads(all)) return all
  const gone = new Set()
  for (const at of spots.slice(0, MAX_TRIES)) {
    gone.add(at)
    if (!reads(drop(gone))) gone.delete(at)
  }
  return drop(gone)
}

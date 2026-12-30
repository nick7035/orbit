/**
 * md 글을 문서 모양으로 그려요 (제목 · 목록 · 할 일 · 코드 · 표 · 인용 · 굵게 · 기울임 · 링크).
 * 글을 HTML 로 끼워 넣지 않고 React 요소로만 만들어서, 올린 글에 <script> 같은 게 있어도 글자로만 보여요.
 * 링크는 http · https 만 걸어요 (safeHref).
 */
import { safeHref } from './links.js'

const FENCE = /^\s{0,3}(`{3,}|~{3,})\s*([\w+#.-]*)/
const HEADING = /^\s{0,3}(#{1,6})\s+(.*?)(?:\s+#+)?\s*$/
const RULE = /^\s{0,3}([-*_])(?:\s*\1){2,}\s*$/
const QUOTE = /^\s{0,3}>\s?/
const ITEM = /^(\s*)([-*+]|\d{1,9}[.)])\s+(.*)$/
// 표의 둘째 줄: |:--|--:| (칸이 하나여도 | 가 있어야 해요. --- 만 있으면 가로줄)
const TABLE_LINE = /^(?=.*\|)\s*\|?\s*:?-+:?\s*(\|\s*:?-+:?\s*)*\|?\s*$/

const blank = (line) => !line.trim()
const indentOf = (line) => line.match(/^\s*/)[0].replace(/\t/g, '    ').length
const isTableStart = (lines, i) => lines[i].includes('|') && i + 1 < lines.length && TABLE_LINE.test(lines[i + 1])
const startsBlock = (lines, i) => {
  const line = lines[i]
  return FENCE.test(line) || HEADING.test(line) || RULE.test(line) || QUOTE.test(line) || ITEM.test(line) || isTableStart(lines, i)
}

/** 프롬프트 · 설정 내용이 md 로 쓴 글인지 (제목 · 목록 · 코드 · 표 중 하나가 있고 세 줄 이상) */
export function looksLikeMarkdown(text) {
  if (!text || text.split('\n').length < 3) return false
  const lines = text.split('\n')
  return lines.some((line, i) => FENCE.test(line) || HEADING.test(line) || ITEM.test(line) || isTableStart(lines, i))
}

/** 줄 목록 → 블록 목록 */
function parseBlocks(lines) {
  const blocks = []
  let i = 0
  while (i < lines.length) {
    const line = lines[i]
    if (blank(line)) {
      i++
      continue
    }
    const fence = FENCE.exec(line)
    if (fence) {
      const close = new RegExp(`^\\s{0,3}${fence[1][0] === '`' ? '`' : '~'}{${fence[1].length},}\\s*$`)
      const body = []
      i++
      while (i < lines.length && !close.test(lines[i])) body.push(lines[i++])
      i++ // 닫는 줄 (없으면 끝까지 코드)
      blocks.push({ type: 'code', lang: fence[2], text: body.join('\n') })
      continue
    }
    const heading = HEADING.exec(line)
    if (heading) {
      blocks.push({ type: 'heading', level: heading[1].length, text: heading[2] })
      i++
      continue
    }
    if (RULE.test(line)) {
      blocks.push({ type: 'rule' })
      i++
      continue
    }
    if (isTableStart(lines, i)) {
      const cells = (row) => row.trim().replace(/^\|/, '').replace(/\|$/, '').split('|').map((c) => c.trim())
      const align = cells(lines[i + 1]).map((c) => (c.endsWith(':') ? (c.startsWith(':') ? 'center' : 'right') : 'left'))
      const head = cells(line)
      const rows = []
      i += 2
      while (i < lines.length && !blank(lines[i]) && lines[i].includes('|')) rows.push(cells(lines[i++]))
      blocks.push({ type: 'table', head, align, rows })
      continue
    }
    if (QUOTE.test(line)) {
      const body = []
      while (i < lines.length && QUOTE.test(lines[i])) body.push(lines[i++].replace(QUOTE, ''))
      blocks.push({ type: 'quote', blocks: parseBlocks(body) })
      continue
    }
    if (ITEM.test(line)) {
      const [list, next] = parseList(lines, i)
      blocks.push(list)
      i = next
      continue
    }
    const body = [line.trim()]
    i++
    while (i < lines.length && !blank(lines[i]) && !startsBlock(lines, i)) body.push(lines[i++].trim())
    blocks.push({ type: 'paragraph', text: body.join('\n') })
  }
  return blocks
}

/** 같은 들여쓰기의 목록 하나. 더 들여 쓴 줄은 항목 안의 글(안쪽 목록 포함)이에요 */
function parseList(lines, start) {
  const first = ITEM.exec(lines[start])
  const base = indentOf(first[1])
  const ordered = /\d/.test(first[2])
  const items = []
  let i = start
  while (i < lines.length) {
    const line = lines[i]
    if (blank(line)) {
      // 빈 줄 뒤에 같은 목록이나 안쪽 글이 이어지면 계속, 아니면 끝
      let j = i + 1
      while (j < lines.length && blank(lines[j])) j++
      if (j < lines.length && indentOf(lines[j]) > base) {
        items.at(-1)?.lines.push('')
        i = j
        continue
      }
      const m = j < lines.length && ITEM.exec(lines[j])
      if (m && indentOf(m[1]) === base && /\d/.test(m[2]) === ordered) {
        i = j
        continue
      }
      break
    }
    const m = ITEM.exec(line)
    if (m && indentOf(m[1]) === base) {
      if (/\d/.test(m[2]) !== ordered) break
      items.push({ start: ordered ? parseInt(m[2], 10) : null, lines: [m[3]] })
      i++
      continue
    }
    if (m && indentOf(m[1]) < base) break
    if (indentOf(line) > base || !startsBlock(lines, i)) {
      // 안쪽 글: 항목 글자가 시작한 곳만큼 들여쓰기를 빼요
      items.at(-1).lines.push(line.replace(new RegExp(`^\\s{0,${base + 4}}`), ''))
      i++
      continue
    }
    break
  }
  return [{ type: 'list', ordered, start: items[0]?.start ?? 1, items: items.map((item) => parseItem(item.lines)) }, i]
}

function parseItem(lines) {
  const task = /^\[([ xX])\]\s+/.exec(lines[0])
  const body = task ? [lines[0].slice(task[0].length), ...lines.slice(1)] : lines
  return { done: task ? task[1] !== ' ' : null, blocks: parseBlocks(body) }
}

// 글 안의 꾸밈: `코드`, [글](주소), **굵게**, __굵게__, ~~지움~~, *기울임*, 그냥 적은 주소
const INLINE = /(`+)([^`]|[^`][\s\S]*?[^`])\1(?!`)|\[([^\]\n]+)\]\(([^)\s]+)(?:\s+"[^"]*")?\)|\*\*(?=\S)([\s\S]+?)\*\*|__(?=\S)([\s\S]+?)__|~~(?=\S)([\s\S]+?)~~|\*(?=[^\s*])([^*\n]+?)\*|(https?:\/\/[^\s<>()]*[^\s<>().,!?;:'"])/g

function inline(text, key = 'i') {
  const out = []
  let last = 0
  let n = 0
  for (const m of text.matchAll(INLINE)) {
    if (m.index > last) out.push(text.slice(last, m.index))
    const k = `${key}-${n++}`
    if (m[1]) out.push(<code key={k}>{m[2]}</code>)
    else if (m[3]) {
      const href = safeHref(m[4])
      out.push(href
        ? <a key={k} href={href} target="_blank" rel="noopener noreferrer nofollow">{inline(m[3], k)}</a>
        : <span key={k}>{m[0]}</span>)
    } else if (m[5] || m[6]) out.push(<strong key={k}>{inline(m[5] ?? m[6], k)}</strong>)
    else if (m[7]) out.push(<del key={k}>{inline(m[7], k)}</del>)
    else if (m[8]) out.push(<em key={k}>{inline(m[8], k)}</em>)
    else {
      const href = safeHref(m[9])
      out.push(href ? <a key={k} href={href} target="_blank" rel="noopener noreferrer nofollow">{m[9]}</a> : m[9])
    }
    last = m.index + m[0].length
  }
  if (last < text.length) out.push(text.slice(last))
  return out
}

/** 문단 안의 줄바꿈은 그대로 살려요 (프롬프트는 줄을 나눠 쓰는 일이 많아서) */
function lines(text, key) {
  return text.split('\n').flatMap((line, i) => (i === 0 ? inline(line, `${key}-${i}`) : [<br key={`${key}-br${i}`} />, ...inline(line, `${key}-${i}`)]))
}

// 상세 화면의 구역 제목이 h2 라서 md 의 # 은 h3 부터
const HEADINGS = ['h3', 'h4', 'h5', 'h6', 'h6', 'h6']

function Blocks({ blocks, tight = false, prefix = 'b' }) {
  return blocks.map((b, i) => {
    const key = `${prefix}-${i}`
    switch (b.type) {
      case 'code':
        return <pre key={key} className="cm-code" data-lang={b.lang || undefined}><code>{b.text}</code></pre>
      case 'heading': {
        const Tag = HEADINGS[b.level - 1]
        return <Tag key={key} className={`cm-md-h${b.level}`}>{inline(b.text, key)}</Tag>
      }
      case 'rule':
        return <hr key={key} />
      case 'table':
        return (
          <div key={key} className="cm-md-table">
            <table>
              <thead><tr>{b.head.map((c, j) => <th key={j} style={{ textAlign: b.align[j] }}>{inline(c, `${key}-h${j}`)}</th>)}</tr></thead>
              <tbody>
                {b.rows.map((row, r) => (
                  <tr key={r}>{b.head.map((_, j) => <td key={j} style={{ textAlign: b.align[j] }}>{inline(row[j] ?? '', `${key}-${r}-${j}`)}</td>)}</tr>
                ))}
              </tbody>
            </table>
          </div>
        )
      case 'quote':
        return <blockquote key={key}><Blocks blocks={b.blocks} prefix={key} /></blockquote>
      case 'list': {
        const Tag = b.ordered ? 'ol' : 'ul'
        return (
          <Tag key={key} start={b.ordered && b.start !== 1 ? b.start : undefined}>
            {b.items.map((item, j) => (
              <li key={j} className={item.done === null ? undefined : 'cm-md-task'}>
                {item.done !== null && <input type="checkbox" checked={item.done} disabled aria-label={item.done ? '한 일' : '할 일'} />}
                <Blocks blocks={item.blocks} tight prefix={`${key}-${j}`} />
              </li>
            ))}
          </Tag>
        )
      }
      default:
        // 목록 항목 안의 짧은 글은 문단 여백 없이
        return tight ? <span key={key} className="cm-md-line">{lines(b.text, key)}</span> : <p key={key}>{lines(b.text, key)}</p>
    }
  })
}

export default function Markdown({ text }) {
  const blocks = parseBlocks(text.replace(/\r\n?/g, '\n').split('\n'))
  return <div className="cm-md"><Blocks blocks={blocks} /></div>
}

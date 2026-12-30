import { api } from '../../api.js'
import { cutText } from './docName.js'

/**
 * 문서의 체크박스 줄 → 할 일 보드의 카드 (설계 6장).
 * 줄 끝에 붙인 카드 링크가 "이미 보냄" 표시예요: - [ ] 로그인 만들기 ([#12](/teams/5/board?task=34))
 * 문서의 체크와 카드의 완료는 서로 맞추지 않아요
 */
const TITLE_MAX = 200

/** 이 공간의 카드를 가리키는 주소면 카드 번호(id), 아니면 null */
export function cardIdOf(href, teamId) {
  const [, team, id] = String(href ?? '').match(/^\/teams\/(\d+)\/board\?task=(\d+)$/) ?? []
  return id && Number(team) === teamId ? Number(id) : null
}

/** 체크박스 한 줄에 붙은 카드 주소. 아직 안 보냈으면 null (그 안의 작은 할 일은 안 봐요) */
export function cardHref(item, teamId) {
  let found = null
  item.firstChild?.descendants((node) => {
    const href = node.marks.find((m) => m.type.name === 'link')?.attrs.href
    if (cardIdOf(href, teamId)) found ??= href
  })
  return found
}

/** 문서에 이미 링크가 있는 카드들 */
export function linkedCards(doc, teamId) {
  const ids = new Set()
  doc.descendants((node) => {
    for (const mark of node.marks) {
      const id = mark.type.name === 'link' && cardIdOf(mark.attrs.href, teamId)
      if (id) ids.add(id)
    }
  })
  return ids
}

/** 카드 제목: 그 줄의 글자만 (꾸밈 · HTML 태그는 빼고) */
export function taskTitle(item) {
  const line = item.firstChild
  if (!line?.isTextblock) return ''
  return cutText(line.textBetween(0, line.content.size, ' ', (leaf) => {
    if (leaf.type.name === 'image') return leaf.attrs.alt ?? ''
    if (leaf.type.name === 'rawInline') return /^[<!]/.test(leaf.attrs.src) ? '' : leaf.attrs.src
    return ' '
  }).replace(/\s+/g, ' ').trim(), TITLE_MAX)
}

/** 카드의 글에 이 문서의 주소가 있는지 (/docs/1 이 /docs/12 에 걸리지 않게) */
const fromDoc = (description, path) => (description ?? '').split(path).slice(1).some((rest) => !/^\d/.test(rest))

/**
 * @param title () => 문서 제목
 * @returns send(카드 제목, 문서에 이미 있는 카드들) → { href, label, found }
 */
export function openDocTasks(teamId, fileId, title) {
  const path = `/teams/${teamId}/docs/${fileId}`
  const call = (url, options) => api(url, { ...options, signal: AbortSignal.timeout(20_000) })

  return async function send(name, linked) {
    // 카드는 만들어졌는데 답만 못 받았거나 줄의 링크를 지웠을 수 있어요. 또 만들지 않게 보드부터 봐요 (끝낸 카드는 빼고)
    const board = await call(`/api/teams/${teamId}/board`)
    const old = board.columns.flatMap((c) => c.tasks)
      .find((t) => t.title === name && !t.completedAt && !linked.has(t.id) && fromDoc(t.description, path))
    const card = old ?? await call(`/api/teams/${teamId}/tasks`, {
      method: 'POST',
      // 담당자를 넣으면 바로 진행 중 칸으로 가서 비워 보내요
      body: JSON.stringify({ title: name, description: `문서 ‘${title()}’ 에서 보냈어요\n${window.location.origin}${path}` }),
    })
    return { href: `/teams/${teamId}/board?task=${card.id}`, label: `#${card.number}`, found: !!old }
  }
}

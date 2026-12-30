/**
 * 지금 상황(devlogs) 글 다루기. 쓰는 사람은 한 칸에 편하게 쓰고, 서버가 받는 제목·기간은 여기서 만들어요.
 */
const TITLE_MAX = 80
const bare = (line) => line.trim().replace(/^[-•*]\s+/, '')
const firstLine = (text) => bare((text ?? '').split('\n').find((l) => bare(l)) ?? '')

/** 제목: 글의 첫 줄. 글이 없으면 물어볼 것 → 사진 → 링크 순서로 */
export function devlogTitle({ text, question, photos = [], links = [] }) {
  const line = firstLine(text) || firstLine(question)
  if (line) return line.length > TITLE_MAX ? `${line.slice(0, TITLE_MAX - 1)}…` : line
  if (photos.length) return `사진 ${photos.length}장을 보냈어요`
  return links.length ? '링크를 보냈어요' : ''
}

/** 보여 줄 글. 제목이 첫 줄에서 온 것이면 두 번 나오지 않게 본문만, 따로 쓴 제목(예전 글·AI 글)이면 제목도 같이 */
export function devlogText({ title, body, question }) {
  const text = (body ?? '').trim()
  if (!text) return title === devlogTitle({ question }) ? '' : title ?? ''
  const head = (title ?? '').replace(/…$/, '').trim()
  return !head || firstLine(text).startsWith(head) ? text : `${title}\n${text}`
}

const addDays = (day, n) => new Date(Date.parse(`${day}T00:00:00Z`) + n * 86400e3).toISOString().slice(0, 10)

/** 이번 소식의 기간: 지난 소식 다음 날(없으면 일주일 전) ~ 오늘 (한국 날짜) */
export function devlogPeriod(items, now = Date.now()) {
  const today = new Date(now + 9 * 3600e3).toISOString().slice(0, 10)
  const last = items.filter((d) => d.status === 'SHARED' && d.periodEnd).map((d) => d.periodEnd).sort().at(-1)
  const start = last ? addDays(last, 1) : addDays(today, -6)
  return { periodStart: start > today ? today : start, periodEnd: today }
}

/**
 * 올린 상황을 단계별로 나눠요: { 단계 id: [...] }. 올린 때에 아직 확정 전이던 첫 단계의 것이에요.
 * 단계는 앞에서부터 하나씩 확정되고 확정한 때가 남아 있어서, 어느 단계 것인지 따로 저장하지 않아도 돼요.
 */
export function newsByStep(items, milestones) {
  const steps = [...milestones].sort((a, b) => a.sortOrder - b.sortOrder)
  const out = Object.fromEntries(steps.map((m) => [m.id, []]))
  if (!steps.length) return out
  items.filter((d) => d.status === 'SHARED').forEach((d) => {
    const at = new Date(d.sharedAt)
    const step = steps.find((m) => m.status !== 'APPROVED' || (m.approvedAt && new Date(m.approvedAt) >= at)) ?? steps.at(-1)
    out[step.id].push(d)
  })
  return out
}

/** Orbit 보드에서 지난번에 올린 뒤로 끝낸 할 일을 글로 (없으면 빈 글). "n단계 · …" 는 단계 자체의 카드라 빼요 */
export function doneText(cards, lastSharedAt, max = 10) {
  const since = lastSharedAt ? new Date(lastSharedAt).getTime() : 0
  const done = cards.filter((x) => x.completedAt && new Date(x.completedAt).getTime() > since && !/^\d+단계 · /.test(x.title))
    .sort((a, b) => new Date(a.completedAt) - new Date(b.completedAt))
  if (!done.length) return ''
  const more = done.length > max ? [`- 그 밖에 ${done.length - max}가지`] : []
  return [`${done.length}가지를 끝냈어요`, ...done.slice(0, max).map((x) => `- ${x.title}`), ...more].join('\n')
}

import { withQuote } from '../../../src/features/chat/messageChanges.js'
import { daysBetween, formatTime, kstDayKey, weekdayOfKey } from '../../../src/format.js'

export { afterReconnect } from '../../../src/reconnect.js'

// 알림 번호로 서버에서 확인한 사이트 안 주소만 열어요.
export function pushTarget({ link, teamId, meetingRoom }) {
  if (!link || !link.startsWith('/') || !safeLink(link)) return '/m'
  const { pathname, searchParams } = new URL(link, 'https://orbit.invalid')
  if (pathname === '/teams') return '/m'
  const base = '/teams/' + teamId
  const mobile = '/m/t/' + teamId
  const id = key => /^[1-9]\d{0,17}$/.test(searchParams.get(key)) && searchParams.get(key)
  if (pathname === base + '/chat' && id('room') && id('message') && !meetingRoom) return mobile + '/chat/' + id('room')
  if (pathname === base + '/chat' && id('notice')) return mobile + '/notices/' + id('notice')
  if (pathname === base + '/board' && id('task')) return mobile + '/tasks/' + id('task')
  if (pathname === base + '/cloud') {
    if (id('file')) return mobile + '/files/' + id('file')
    if (id('folder')) return mobile + '/files?folder=' + id('folder')
  }
  if (pathname === base + '/settings' && ['requests', 'members'].includes(searchParams.get('tab'))) return '/m'
  return link
}

export function chooseTeam(teams, saved) {
  const active = teams.filter(t => !t.archivedAt)
  return active.find(t => t.id === Number(saved)) ?? active.find(t => !t.personal) ?? active[0] ?? null
}

export function dueLabel(date, today) {
  if (!date) return ''
  const [year, month, day] = date.split('-')
  return (year === today.slice(0, 4) ? '' : year + '년 ') + `${Number(month)}월 ${Number(day)}일`
}

// 할 일 오른쪽의 마감. 지났거나 오늘이면 bad, 이틀 안이면 warn 이에요.
export function dueState(date, today) {
  if (!date) return { text: '', tone: '' }
  const left = daysBetween(today, date)
  if (left < 0) return { text: `${-left}일 지남`, tone: 'bad' }
  if (left === 0) return { text: '오늘', tone: 'bad' }
  if (left <= 2) return { text: left === 1 ? '내일' : '모레', tone: 'warn' }
  if (left < 7) return { text: '일월화수목금토'[weekdayOfKey(date)] + '요일', tone: '' }
  return { text: dueLabel(date, today), tone: '' }
}

// 할 일 보기의 마감. 내 손을 떠난 일(검토 중 · 완료)은 재촉하지 않게 날짜만 적어요.
export function dueText(task, today) {
  if (!task.dueDate) return { text: '', tone: '' }
  if (['REVIEW', 'DONE'].includes(task.stage)) return { text: dueLabel(task.dueDate, today) + '까지', tone: '' }
  const { text, tone } = dueState(task.dueDate, today)
  return { text: text.endsWith('지남') ? text : text + '까지', tone }
}

// 홈 맨 위 큰 글. late 는 제목에 안 적은 "마감이 지난 일" 수예요. 검토 중인 일은 내 손을 떠나서 안 세요.
export function homeSummary(mine, today, personal) {
  const open = mine.filter(t => personal || t.stage !== 'REVIEW')
  const late = open.filter(t => t.dueDate && daysBetween(today, t.dueDate) < 0).length
  const due = open.filter(t => t.dueDate && daysBetween(today, t.dueDate) === 0).length
  if (due) return { title: `오늘 끝낼 일 ${late + due}개`, late }
  if (late) return { title: `마감이 지난 일 ${late}개`, late: 0 }
  if (open.length) return { title: `남은 할 일 ${open.length}개`, late: 0 }
  return { title: mine.length ? '맡은 일을 다 냈어요' : '남은 할 일이 없어요', late: 0 }
}

export function finalLabel(date, today, travel) {
  if (!date) return ''
  const left = daysBetween(today, date)
  if (travel) return left > 0 ? `돌아오는 날까지 ${left}일 남았어요` : left ? '' : '오늘 돌아와요'
  return left > 0 ? `최종 마감까지 ${left}일 남았어요` : left ? `최종 마감이 ${-left}일 지났어요` : '오늘이 최종 마감이에요'
}

// 목록에 적는 때: 오늘은 시각, 어제, 그 전은 날짜
export function whenLabel(at, now = new Date()) {
  if (!at) return ''
  const [day, today] = [kstDayKey(at), kstDayKey(now)]
  if (day === today) return formatTime(at)
  return daysBetween(day, today) === 1 ? '어제' : dueLabel(day, today)
}

// 앞 글에 이어 쓴 글인지. 이어 쓴 글은 이름과 사진을 다시 안 보여요. PC(ChatPage)와 같은 규칙이에요.
// 팀 대화는 sender, 1:1 은 senderId 예요.
export function follows(prev, next) {
  const who = m => m.senderId ?? m.sender?.id
  const plain = m => !m.type || ['TEXT', 'FILE'].includes(m.type)
  return !!prev && !!next && !prev.deleted && plain(prev) && plain(next)
    && who(next) != null && who(prev) === who(next)
    && new Date(next.createdAt) - new Date(prev.createdAt) < 5 * 60 * 1000
    && kstDayKey(prev.createdAt) === kstDayKey(next.createdAt)
}

// 시각은 이어 쓴 글 가운데 같은 분의 마지막 글에만 적어요.
const minute = at => Math.floor(new Date(at) / 60000)
export const showsTime = (m, next) => !follows(m, next) || minute(m.createdAt) !== minute(next.createdAt)

// 글에서 실제로 부른 사람의 @이름 만 떼어 내요.
export function splitMentions(text, names) {
  if (!names?.length) return [{ text }]
  const any = [...names].sort((a, b) => b.length - a.length).map(n => n.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('|')
  return text.split(new RegExp(`(@(?:${any}))`)).map((part, i) => ({ text: part, called: i % 2 === 1 })).filter(p => p.text)
}

export function textLinks(text) {
  const parts = []
  let start = 0
  for (const match of text.matchAll(/https?:\/\/[^\s<>"']+/gi)) {
    const href = match[0].replace(/[.,!?;:)\]}'"…。，！？』」”’]+$/, '')
    if (!/^https?:\/\/[^/\\]/i.test(href)) continue
    try { new URL(href) } catch { continue }
    if (start < match.index) parts.push(text.slice(start, match.index))
    parts.push({ href })
    start = match.index + href.length
  }
  if (start < text.length) parts.push(text.slice(start))
  return parts
}

const assigned = (t, me) => String(t.assigneeId) === String(me.userId)
const canReview = (t, me) => !me.personal && me.canManage && t.stage === 'REVIEW'
  && (!assigned(t, me) || me.canSelfReview)

export function tasksFor({ columns, me }) {
  const tasks = columns.flatMap(c => c.tasks).filter(t => t.stage !== 'DONE')
  return {
    mine: tasks.filter(t => me.personal || assigned(t, me))
      .sort((a, b) => (a.dueDate ?? '9999').localeCompare(b.dueDate ?? '9999')),
    review: tasks.filter(t => canReview(t, me)),
  }
}

// 할 일 보기 아래에 나오는 단추. 내가 할 수 있는 것만이에요.
export function taskActions(t, me) {
  if (t.stage === 'DONE') return []
  if (me.personal) return ['complete']
  if (t.stage !== 'REVIEW') return assigned(t, me) ? ['submit'] : []
  return [assigned(t, me) && 'cancel-submit', canReview(t, me) && 'review'].filter(Boolean)
}

// 돌려받은 이유. PC(TaskDetailPanel)와 같이 진행 중이고 마지막 기록일 때만 보여요.
export function feedbackOf(task, events) {
  const last = events?.at(-1)
  return task.stage === 'IN_PROGRESS' && ['REJECTED', 'REOPENED'].includes(last?.kind) ? last : null
}

export function submissionOf(task, events) {
  return ['REVIEW', 'DONE'].includes(task.stage) && events?.findLast(e => e.kind === 'SUBMITTED') || null
}

// 새로 받은 알림 첫 쪽을 보던 목록 위에 얹어요. 그 사이가 비었을 수 있으면 새 쪽부터 다시 봐요.
export function freshAlerts(prev, first) {
  const last = first.items.at(-1)?.id
  if (!first.hasMore || !(prev?.items[0]?.id >= last)) return first
  const older = prev.items.filter(n => n.id < last)
  return older.length ? { ...prev, items: [...first.items, ...older] } : first
}

export function actionError(e) {
  const stale = ['TASK_WRONG_STAGE', 'JOIN_REQUEST_ALREADY_REVIEWED'].includes(e.code)
  return { stale, message: stale ? '이미 처리됐어요' : e.message }
}

export function safeLink(value) {
  return !/[\r\n\t]/.test(value) && /^(https?:\/\/|\/(?![/\\]))/i.test(value)
}

export function preview(m) {
  if (!m) return ''
  if (m.deleted) return '지운 메시지'
  return m.file?.name || m.vote?.title || m.content || '웹 화면에서 볼 수 있어요'
}

// 방 목록의 한 줄. 누가 썼는지 앞에 적어요.
export function lastLine(m, me) {
  if (!m?.sender || m.deleted) return preview(m)
  return `${m.sender.id === me ? '나' : m.sender.name}: ${preview(m)}`
}

export function roomEvent(room, { event, message }, me, viewing) {
  if (!message) return room
  if (event === 'MESSAGE_CREATED' && message.id > (room.lastMessageId ?? 0)) {
    const count = message.sender?.id !== me && !viewing
    return { ...room, last: message, lastMessageId: message.id, unreadCount: room.unreadCount + Number(count) }
  }
  if (event !== 'MESSAGE_CREATED' && message.id === room.lastMessageId) return { ...room, last: message }
  return room
}

export function mergeMessages(current, incoming) {
  const byId = new Map(current.map(m => [m.id, m]))
  for (const m of incoming) {
    // 1:1 파일은 새 서명이 와도 보고 있는 사진을 다시 받지 않아요. 만료 때만 renew가 교체해요.
    const url = byId.get(m.id)?.file?.url
    byId.set(m.id, url && m.file ? { ...m, file: { ...m.file, url } } : m)
  }
  return [...byId.values()].sort((a, b) => a.id - b.id)
}

export function latest(current, page, size = 30, through = current.at(-1)?.id ?? 0) {
  const gap = page.length === size && current.length > 0 && page[0].id > through
  const keep = gap ? current.filter(m => m.id >= page[0].id) : current
  return { messages: mergeMessages(keep, page), gap }
}

// 연결 직후 방송이 먼저 오더라도, 중간 글을 받은 게 확실한 위치만 비교에 써요.
export function messageProgress() {
  let through = 0
  let ready = false
  let connected = false
  return {
    get through() { return through },
    get ready() { return ready },
    status(value) {
      connected = value === 'connected'
      if (!connected) ready = false
    },
    start() { ready = false },
    received(page) {
      through = Math.max(through, page.at(-1)?.id ?? 0)
      ready = true
    },
    created(id, visible) {
      if (ready && connected && visible) through = Math.max(through, id)
    },
  }
}

export function broadcast(list, { event, message, vote }) {
  if (event === 'MESSAGE_CREATED') {
    return list.some(m => m.id === message.id) ? list : mergeMessages(list, [message])
  }
  const changed = ['MESSAGE_UPDATED', 'MESSAGE_DELETED'].includes(event)
  return list.map(m => {
    if (event === 'VOTE_UPDATED' && m.vote?.id === vote.id) {
      return { ...m, vote: { ...vote, myOptionIds: m.vote.myOptionIds } }
    }
    if (changed && m.id === message.id) {
      return m.vote && !message.deleted ? { ...message, vote: { ...m.vote, ...message.vote, myOptionIds: m.vote.myOptionIds } } : message
    }
    // 답장에 따라 붙은 원글 인용도 같이 바꿔요.
    if (changed) return withQuote(m, event === 'MESSAGE_DELETED' ? { ...message, deleted: true } : message)
    return m
  })
}

// 부른 사람은 이름 글자가 아니라 고른 자리로 기억해요. 글이 바뀔 때마다 자리를 옮겨요.
export function movePicks(picked, before, after, caret = after.length) {
  // 커서 뒤쪽은 그대로라고 보고, 아니면 두 글의 같은 끝을 써요.
  let tail = after.length - caret
  if (tail > before.length || before.slice(before.length - tail) !== after.slice(caret)) {
    tail = 0
    while (tail < before.length && tail < after.length && before.at(-1 - tail) === after.at(-1 - tail)) tail++
  }
  const limit = Math.min(before.length, after.length) - tail
  let head = 0
  while (head < limit && before[head] === after[head]) head++
  const end = before.length - tail
  return picked.flatMap(p => {
    let start
    if (p.start + p.name.length + 1 <= head) start = p.start
    else if (p.start >= end) start = p.start + after.length - before.length
    else return []
    return after.startsWith('@' + p.name, start) ? [{ ...p, start }] : []
  })
}

// 커서 앞에서 부르려고 쓰던 글자. 없으면 null 이에요.
export const mentionQuery = (text, caret) => text.slice(0, caret).match(/(?:^|\s)@([^\s@]{0,20})$/)?.[1] ?? null

// 고른 사람을 커서 앞의 @… 자리에 넣어요. 커서를 옮겨 그 자리가 아니면 아무도 넣지 않아요(null).
export function addMention(text, picked, user, caret) {
  const query = mentionQuery(text, caret)
  if (query === null) return null
  const start = caret - query.length - 1
  const before = text.slice(0, start) + `@${user.name} `
  const next = before + text.slice(caret)
  return {
    text: next,
    picked: [...movePicks(picked, text, next, before.length).filter(p => p.start !== start),
      { id: user.id, name: user.name, start }],
    caret: before.length,
  }
}

// 서비스 워커가 알려 준 곳. 받는 사람 번호는 1:1 주소에만 붙여요.
export function pushPath({ path, user } = {}) {
  if (!/^\/m(?:\/open\?(?:n=\d+|t=\d+&dm=\d+))?$/.test(path)) return null
  return Number.isSafeInteger(user) && path.includes('&dm=') ? path + '&u=' + user : path
}

export function otherAccount(params, userId) {
  const u = params.get('u')
  return u !== null && u !== String(userId)
}

export function advanceReads(current, list) {
  const next = { ...current }
  for (const { userId, messageId } of list) next[userId] = Math.max(next[userId] ?? 0, messageId)
  return next
}

export function unreadCount(m, me, members, reads) {
  if (!members || !reads) return null
  return members.filter(u => u.id !== me && u.id !== m.sender?.id && (reads[u.id] ?? 0) < m.id).length
}

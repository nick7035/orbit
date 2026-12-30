/*
 * 캘린더 날짜 도우미. 날짜는 'YYYY-MM-DD' 문자열로 비교해요.
 * 서버·AI 비서와 같게 한국 시간(UTC+9, 서머타임 없음) 기준이에요. 다른 시간대 컴퓨터에서도 같은 날로 보여요.
 */

export const SIDE_MIN = 114 // 오른쪽 '내 일정'·'그날 일정' 칸의 최소 높이. 안쪽 여백은 빼고 세요 (calendar.css 의 150px - 위아래 36px)

/** 오른쪽 두 칸 중 위 칸을 topPx 로 두려 할 때의 높이(%). 두 칸 모두 최소 높이를 지켜요 */
export function sidePercent(topPx, total) {
  if (!(total > SIDE_MIN * 2)) return 50
  return Math.round((Math.max(SIDE_MIN, Math.min(topPx, total - SIDE_MIN)) / total) * 1000) / 10
}

export const WEEKDAYS = ['일', '월', '화', '수', '목', '금', '토']

/** 일정 종류: 서버 type → 이름·색 */
export const EVENT_TYPES = [
  { key: 'ETC', label: '일정', tone: 'ev-etc' },
  { key: 'GROUP_PLAN', label: '여행·모임', tone: 'ev-plan' },
  { key: 'MEETING', label: '회의', tone: 'ev-meeting' },
  { key: 'DEADLINE', label: '마감', tone: 'ev-deadline' },
]
export const typeOf = (key) => EVENT_TYPES.find((t) => t.key === key) ?? EVENT_TYPES[0]

/** 일정의 색 클래스. '일정(기타)' 종류는 일정마다 다른 색(pc-0~7, 같은 일정은 어디서나 같은 색)을 덧붙여요.
 *  pc-* 색은 calendar-pale.css 에만 있어서, 그 파일을 빼면 원래 종류 색으로 돌아가요 */
export function eventTone(ev) {
  const tone = typeOf(ev.type).tone
  if (tone !== 'ev-etc') return tone
  const key = `${ev.source ?? ''}-${ev.id ?? ev.title ?? ''}`
  let h = 0
  for (let i = 0; i < key.length; i++) h = (h * 31 + key.charCodeAt(i)) >>> 0
  return `${tone} pc-${h % 8}`
}

/** 할 일마다 정해진 색 (번호로 8가지를 돌려 써요: 이어진 번호는 늘 다른 색, 같은 할 일은 어디서나 같은 색) */
export const TASK_TONES = 8
export const taskTone = (task) => `tc-${(((task?.number ?? 0) % TASK_TONES) + TASK_TONES) % TASK_TONES}`

/**
 * 달 보기에서 할 일 색은 '상태'로 정해요 (일정은 종류 색, 할 일은 상태 색):
 *   마감 지남 → 빨강, 검토 중 → 주황, 진행 중 → 파랑, 할 일(시작 전) → 회색
 */
export const taskState = (task, todayKey) => {
  if (task.dueDate && todayKey && task.dueDate < todayKey) return 'ts-over'
  if (task.stage === 'REVIEW') return 'ts-review'
  if (task.stage === 'IN_PROGRESS') return 'ts-doing'
  return 'ts-todo'
}

export const pad = (n) => String(n).padStart(2, '0')
export const keyOf = (y, m, d) => `${y}-${pad(m + 1)}-${pad(d)}`
const KST_MS = 9 * 60 * 60 * 1000
/** 시각 → 한국 시간의 벽시계 값을 UTC 칸에 담은 Date (getUTC* 로 읽어요) */
const kst = (date) => new Date(date.getTime() + KST_MS)
/** 시각(Date) → 한국 날짜 'YYYY-MM-DD' */
export const keyOfDate = (date) => {
  const k = kst(date)
  return keyOf(k.getUTCFullYear(), k.getUTCMonth(), k.getUTCDate())
}
/** 오늘 (한국 날짜) */
export const todayKey = () => keyOfDate(new Date())
/** 'YYYY-MM-DD' + 'HH:MM' (한국 시간) → 밀리초. 잘못된 값이면 NaN */
export const parseKst = (dateKey, time) => Date.parse(`${dateKey}T${time || '00:00'}:00+09:00`)
/** 서버가 준 시각 → 그날의 'YYYY-MM-DD' */
export const keyOfInstant = (iso) => (iso ? keyOfDate(new Date(iso)) : null)
export const parseKey = (key) => {
  const [y, m, d] = key.split('-').map(Number)
  return { y, m: m - 1, d }
}
export const dateOfKey = (key) => {
  const { y, m, d } = parseKey(key)
  return new Date(y, m, d)
}
export const addDays = (key, n) => {
  const { y, m, d } = parseKey(key)
  const t = new Date(Date.UTC(y, m, d + n))
  return keyOf(t.getUTCFullYear(), t.getUTCMonth(), t.getUTCDate())
}
/** a → b 까지 며칠 (b 가 뒤면 양수) */
export function daysBetween(a, b) {
  const x = parseKey(a)
  const y = parseKey(b)
  return Math.round((Date.UTC(y.y, y.m, y.d) - Date.UTC(x.y, x.m, x.d)) / 86400000)
}
export function labelOf(key, withYear = false) {
  const { y, m, d } = parseKey(key)
  return withYear ? `${y}년 ${m + 1}월 ${d}일` : `${m + 1}월 ${d}일`
}
export const weekdayOf = (key) => dateOfKey(key).getDay()
export function dday(days) {
  if (days === 0) return 'D-day'
  return days > 0 ? `D-${days}` : `D+${-days}`
}

/** 그 주의 일요일 */
export const weekStartOf = (key) => addDays(key, -weekdayOf(key))

/** 달력 한 장: 그 달이 걸친 주만 (4~6주). 주마다 7칸 */
export function monthWeeks(year, month) {
  const first = keyOf(year, month, 1)
  const lastDay = new Date(Date.UTC(year, month + 1, 0)).getUTCDate()
  const last = keyOf(year, month, lastDay)
  const weeks = []
  for (let start = weekStartOf(first); start <= last; start = addDays(start, 7)) {
    weeks.push(Array.from({ length: 7 }, (_, i) => {
      const key = addDays(start, i)
      const { m, d } = parseKey(key)
      return { key, day: d, weekday: i, inMonth: m === month }
    }))
  }
  return weeks
}

/** 0~1440 분 → "오전 9시" · "정오" · "오후 3:30" */
export function clockLabel(min, short = false) {
  const h = Math.floor(min / 60) % 24
  const mm = min % 60
  if (h === 12 && mm === 0 && !short) return '정오'
  const ampm = h < 12 ? '오전' : '오후'
  const h12 = h % 12 === 0 ? 12 : h % 12
  return mm ? `${ampm} ${h12}:${pad(mm)}` : `${ampm} ${h12}시`
}
/** 시각 → 한국 시간으로 그날 몇 분째 */
export const minutesOf = (date) => {
  const k = kst(date)
  return k.getUTCHours() * 60 + k.getUTCMinutes()
}

/**
 * 일정 하나를 날짜별 조각으로 나눠요.
 *   종일 일정이거나 하루를 통째로 덮으면 → { key, allDay: true }
 *   아니면 → { key, start, end } (그날 0~1440 분)
 * 끝 시각이 자정 딱이면 그날은 빼요 (오후 11시~자정 일정이 다음 날에 안 보이게)
 */
export function splitByDay(ev) {
  const start = new Date(ev.startsAt)
  let end = new Date(ev.endsAt)
  if (end < start) end = start
  const startKey = keyOfDate(start)
  let endKey = keyOfDate(end)
  if (end > start && minutesOf(end) === 0 && end.getUTCSeconds() === 0) endKey = addDays(endKey, -1)
  if (endKey < startKey) endKey = startKey
  const parts = []
  for (let key = startKey; key <= endKey && parts.length < 62; key = addDays(key, 1)) {
    const s = key === startKey ? minutesOf(start) : 0
    const e = key === keyOfDate(end) ? minutesOf(end) : 1440
    if (ev.allDay || (s === 0 && e >= 1440)) parts.push({ key, allDay: true })
    // end 는 칸에 그릴 길이 (아주 짧은 일정도 15분만큼은 보이게), realEnd 는 실제로 끝나는 시각
    else parts.push({ key, start: s, end: Math.max(e, s + 15), realEnd: e })
  }
  return parts
}

/** 겹치는 일정은 옆으로 나란히: 각 조각에 lane(몇 번째 줄), lanes(그 무리의 줄 수)를 붙여요 */
export function layoutLanes(blocks) {
  const sorted = [...blocks].sort((a, b) => a.start - b.start || b.end - a.end)
  const out = []
  let group = []
  let groupEnd = -1
  const flush = () => {
    const laneEnds = []
    for (const b of group) {
      let lane = laneEnds.findIndex((end) => end <= b.start)
      if (lane < 0) lane = laneEnds.length
      laneEnds[lane] = b.end
      b.lane = lane
    }
    for (const b of group) b.lanes = laneEnds.length
    out.push(...group)
    group = []
  }
  for (const b of sorted) {
    if (group.length && b.start >= groupEnd) flush()
    group.push({ ...b })
    groupEnd = Math.max(groupEnd, b.end)
  }
  if (group.length) flush()
  return out
}

/** <input type=date>, <input type=time> 값(한국 시간) → 서버로 보낼 시각. 날짜가 잘못됐으면(5자리 연도 등) 알기 쉬운 오류를 던져요 */
export const toInstant = (dateKey, time) => {
  const ms = parseKst(dateKey, time)
  if (!Number.isFinite(ms)) throw new Error('날짜나 시간을 다시 확인해 주세요')
  return new Date(ms).toISOString()
}
/** 시각 → 한국 시간 'HH:MM' */
export const timeOf = (date) => {
  const k = kst(date)
  return `${pad(k.getUTCHours())}:${pad(k.getUTCMinutes())}`
}

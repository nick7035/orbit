import { kstDayKey } from '../../format.js'

/**
 * 여행 템플릿 코드와 화면 이름. 서버의 TripCodes.java 와 맞춰 주세요.
 */
export const EXPENSE_CATEGORIES = [
  { key: 'TRANSPORT', label: '교통' },
  { key: 'STAY', label: '숙소' },
  { key: 'FOOD', label: '식비' },
  { key: 'SIGHT', label: '관광·입장료' },
  { key: 'SHOPPING', label: '쇼핑' },
  { key: 'ETC', label: '기타' },
]

export const SCHEDULE_KINDS = [
  { key: 'NORMAL', label: '일정' },
  { key: 'CHECK_IN', label: '숙소 체크인' },
  { key: 'CHECK_OUT', label: '숙소 체크아웃' },
]

export const labelOf = (list, key) => list.find((c) => c.key === key)?.label ?? key

const won = new Intl.NumberFormat('ko-KR')
export const formatWon = (n) => `${won.format(n ?? 0)}원`

const WEEK = ['일', '월', '화', '수', '목', '금', '토']

/** 'YYYY-MM-DD' → Date (시간대 영향 없이) */
export function parseDate(s) {
  const [y, m, d] = s.split('-').map(Number)
  return new Date(y, m - 1, d)
}

export function toDateKey(date) {
  const y = date.getFullYear()
  const m = String(date.getMonth() + 1).padStart(2, '0')
  const d = String(date.getDate()).padStart(2, '0')
  return `${y}-${m}-${d}`
}

/** 오늘 (한국 날짜). 여행 날짜는 서버와 같은 한국 날짜로 비교해요 */
export function todayKey() {
  return kstDayKey()
}

/** 12월 20일 (토) */
export function formatDateLabel(s, { weekday = true } = {}) {
  if (!s) return ''
  const d = parseDate(s)
  return `${d.getMonth() + 1}월 ${d.getDate()}일${weekday ? ` (${WEEK[d.getDay()]})` : ''}`
}

/** 12.20 */
export function formatShort(s) {
  const d = parseDate(s)
  return `${d.getMonth() + 1}.${d.getDate()}`
}

/** 여행 날짜 목록 (출발~도착). 날짜가 없으면 빈 목록 */
export function tripDays(info) {
  if (!info?.startDate) return []
  const start = parseDate(info.startDate)
  const end = parseDate(info.endDate ?? info.startDate)
  const days = []
  for (let d = new Date(start); d <= end && days.length < 60; d.setDate(d.getDate() + 1)) {
    days.push(toDateKey(d))
  }
  return days
}

/** 여행 기간은 60일까지 (서버 TripService.MAX_TRIP_DAYS) */
const MAX_TRIP_DAYS = 60

/** 떠나는 날·돌아오는 날이 잘못됐으면 이유, 괜찮으면 ''. 둘 다 비었으면 아직 안 정한 거라 괜찮아요 */
export function tripDatesError(start, end) {
  if (end && !start) return '출발하는 날도 골라 주세요'
  if (!start || !end) return ''
  if (end < start) return '출발하는 날과 같거나 뒤로 골라 주세요'
  const days = Math.round((parseDate(end) - parseDate(start)) / 86_400_000) + 1
  return days > MAX_TRIP_DAYS ? `여행 기간은 ${MAX_TRIP_DAYS}일까지 정할 수 있어요` : ''
}

/** 기상청 중기예보는 10일 뒤까지 나와요 */
const FORECAST_DAYS = 10

/** 아직 예보가 없는 날의 예보가 언제쯤 나오는지 (10일 전). 오늘 나올 차례면 null */
export function opensOn(day, today = todayKey()) {
  const d = parseDate(day)
  d.setDate(d.getDate() - FORECAST_DAYS)
  const key = toDateKey(d)
  return key > today ? key : null
}

/** "09:30:00" → "09:30" */
export const hhmm = (t) => (t ? t.slice(0, 5) : '')

/** 90 → "1시간 30분" */
export function formatDuration(min) {
  if (min == null) return ''
  const h = Math.floor(min / 60)
  const m = min % 60
  if (!h) return `${m}분`
  return m ? `${h}시간 ${m}분` : `${h}시간`
}

/** 시작 시간 + 소요 시간 → 끝나는 시간 ("11:00") */
// ── 일정 순서·시간 겹침 (서버 TripService 의 규칙과 같아요) ──

const toMin = (t) => {
  const [h, m] = hhmm(t).split(':').map(Number)
  return h * 60 + m
}

/** 하루 일정 순서: 시작 시간 순, 시간이 없는 일정은 맨 뒤에 손으로 정한 순서(position)대로 */
export function sortDay(list) {
  return [...list].sort((a, b) => {
    if (!a.startTime !== !b.startTime) return a.startTime ? -1 : 1
    if (a.startTime && b.startTime && toMin(a.startTime) !== toMin(b.startTime)) return toMin(a.startTime) - toMin(b.startTime)
    return a.position - b.position || a.id - b.id
  })
}

/** 겹침을 검사하는 일정인지: 시간이 있고, 체크인·체크아웃이 아닌 일정 */
export const checksOverlap = (s) => !!s.startTime && (s.kind ?? 'NORMAL') === 'NORMAL'

/**
 * 두 일정의 시간이 겹치는지.
 * 둘 다 소요 시간이 있으면 [시작, 끝) 이 조금이라도 겹칠 때 (끝나는 시각에 시작하는 건 괜찮아요).
 * 한쪽이라도 소요 시간이 없으면 시작 시간이 같을 때만. 자정을 넘기면 그날 24:00 까지만 봐요
 */
export function overlaps(a, b) {
  const as = toMin(a.startTime)
  const bs = toMin(b.startTime)
  if (!(a.durationMinutes > 0) || !(b.durationMinutes > 0)) return as === bs
  return as < Math.min(bs + b.durationMinutes, 1440) && bs < Math.min(as + a.durationMinutes, 1440)
}

/** 같은 날 일정 중 candidate 와 겹치는 첫 일정 (candidate.id 와 같은 건 빼요) */
export function findOverlap(sameDay, candidate) {
  if (!checksOverlap(candidate)) return null
  return sameDay.find((o) => o.id !== candidate.id && checksOverlap(o) && overlaps(candidate, o)) ?? null
}

/** 08:00~13:00 (소요 시간이 없으면 08:00) */
export function timeRange(s) {
  const from = hhmm(s.startTime)
  if (!(s.durationMinutes > 0)) return from
  const total = (toMin(s.startTime) + s.durationMinutes) % 1440
  return `${from}~${String(Math.floor(total / 60)).padStart(2, '0')}:${String(total % 60).padStart(2, '0')}`
}

/** 일정 추가 창의 소요 시간 고르기 (분). null = 안 정함 */
export const DURATION_CHOICES = [
  { minutes: null, label: '안 정함' },
  { minutes: 30, label: '30분' },
  { minutes: 60, label: '1시간' },
  { minutes: 90, label: '1시간 30분' },
  { minutes: 120, label: '2시간' },
  { minutes: 180, label: '3시간' },
]

/** 소요 시간은 하루(24시간)까지 (서버·DB 도 같아요) */
const MAX_DURATION = 1440

/** 소요 시간(분)이 잘못됐으면 이유, 괜찮으면 ''. 비어 있으면 안 정한 거라 괜찮아요 */
export function durationError(value) {
  if (value === '' || value == null) return ''
  const n = Number(value)
  if (!Number.isInteger(n) || n < 0) return '소요 시간은 1분 단위로 넣어 주세요'
  return n > MAX_DURATION ? `소요 시간은 ${MAX_DURATION}분(24시간)까지 넣을 수 있어요` : ''
}

/** 소요 시간을 모를 때 다음 일정 시작을 이만큼 뒤로 잡아요 */
const DEFAULT_GAP = 60

/**
 * 새 일정의 시작 시간 제안: 그날 시간 있는 일정 중 가장 늦게 끝나는 시각 (소요 시간이 없으면 시작 + 1시간).
 * 일정이 없거나 자정을 넘기면 '' (직접 고르게)
 */
export function nextStartTime(sameDay) {
  let latest = -1
  for (const s of sameDay) {
    if (!s.startTime) continue
    latest = Math.max(latest, toMin(s.startTime) + (s.durationMinutes > 0 ? s.durationMinutes : DEFAULT_GAP))
  }
  if (latest < 0 || latest >= 1440) return ''
  return `${String(Math.floor(latest / 60)).padStart(2, '0')}:${String(latest % 60).padStart(2, '0')}`
}

export const overlapMessage = (candidate, clash) =>
  `이 시간(${timeRange(candidate)})은 '${clash.title}'(${timeRange(clash)}) 일정과 겹쳐요. 시간을 바꾸거나 한 일정으로 합쳐 주세요.`

export function endTime(start, min) {
  if (!start || min == null) return ''
  const [h, m] = start.split(':').map(Number)
  const total = h * 60 + m + min
  if (total >= 24 * 60) return '다음 날'
  return `${String(Math.floor(total / 60)).padStart(2, '0')}:${String(total % 60).padStart(2, '0')}`
}

/** 일정이 바뀌었다고 알리는 창 이벤트 (옆 패널에서 일정을 넣으면 여행 일정 화면이 다시 불러요) */
export const SCHEDULE_CHANGED = 'orbit:trip-schedule-changed'

/** 일정 종류 예시 (직접 입력칸의 추천 목록). "숙소 체크인·체크아웃" 은 숙소 일정으로 저장돼요 */
export const KIND_SUGGESTIONS = ['식사', '카페', '관광', '이동', '쇼핑', '휴식', '체험', '숙소 체크인', '숙소 체크아웃']

/** 일정에 보일 종류 이름: 직접 입력한 것 → 없으면 숙소 체크인·체크아웃 → 없으면 null */
export function kindText(item) {
  if (item.kindLabel) return item.kindLabel
  return item.kind && item.kind !== 'NORMAL' ? labelOf(SCHEDULE_KINDS, item.kind) : null
}

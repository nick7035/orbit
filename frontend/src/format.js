export function formatBytes(n) {
  if (n == null) return ''
  if (n < 1024) return `${n} B`
  const units = ['KB', 'MB', 'GB', 'TB']
  let v = n / 1024
  let i = 0
  while (v >= 1024 && i < units.length - 1) {
    v /= 1024
    i++
  }
  return `${v < 10 ? v.toFixed(1) : Math.round(v)} ${units[i]}`
}

// 서버와 같이 한국 시간 기준으로 보여 줘요 (PC 시간대가 달라도 같은 날짜)
const timeZone = 'Asia/Seoul'
const timeFmt = new Intl.DateTimeFormat('ko-KR', { timeZone, hour: 'numeric', minute: '2-digit' })
const dateFmt = new Intl.DateTimeFormat('ko-KR', { timeZone, month: 'long', day: 'numeric', weekday: 'short' })
const fullFmt = new Intl.DateTimeFormat('ko-KR', {
  timeZone,
  year: 'numeric', month: 'numeric', day: 'numeric', hour: 'numeric', minute: '2-digit',
})

export const formatTime = (iso) => (iso ? timeFmt.format(new Date(iso)) : '')
export const formatDay = (iso) => (iso ? dateFmt.format(new Date(iso)) : '')
export const formatFull = (iso) => (iso ? fullFmt.format(new Date(iso)) : '')

const dayKeyFmt = new Intl.DateTimeFormat('en-CA', { timeZone, year: 'numeric', month: '2-digit', day: '2-digit' })

export const sameDay = (a, b) => dayKeyFmt.format(new Date(a)) === dayKeyFmt.format(new Date(b))

/** 이름 첫 글자로 아바타 색을 고정해요 */
const AVATAR = [
  ['#FFE4D2', '#9A3412'], ['#D1FAE5', '#065F46'], ['#DBE4FF', '#1E36A8'],
  ['#F3E8FF', '#6B21A8'], ['#FEF3C7', '#92400E'], ['#E0F2FE', '#075985'],
]
export function avatarColors(id) {
  return AVATAR[Math.abs(Number(id) || 0) % AVATAR.length]
}

/**
 * 주소(쿼리)로 넘어온 안내 문구를 화면에 띄울 때 써요. 누구나 링크를 만들어 보낼 수 있으니
 * 너무 길거나 주소·연락처처럼 보이는 글은 띄우지 않고 기본 문구로 바꿔요
 */
export function safeNotice(text, fallback) {
  const t = String(text ?? '').trim()
  if (!t || t.length > 120) return fallback
  if (/:\/\/|www\.|[a-z0-9-]+\.(com|net|org|kr|io|me|co|xyz|link)\b|\d{2,4}-\d{3,4}-\d{4}/i.test(t)) return fallback
  return t
}

// ── 한국 시간 날짜 (PC 시간대가 달라도 서버와 같은 날짜) ──
const KST_MS = 9 * 60 * 60 * 1000
const pad2 = (n) => String(n).padStart(2, '0')
/** 시각 → 한국 시간 { y, m(1~12), d, wd(0=일), h, min } */
export function kstParts(value = new Date()) {
  const t = new Date(new Date(value).getTime() + KST_MS)
  return { y: t.getUTCFullYear(), m: t.getUTCMonth() + 1, d: t.getUTCDate(), wd: t.getUTCDay(), h: t.getUTCHours(), min: t.getUTCMinutes() }
}
/** 시각 → 한국 날짜 'YYYY-MM-DD' (값이 없으면 오늘) */
export function kstDayKey(value = new Date()) {
  const p = kstParts(value)
  return `${p.y}-${pad2(p.m)}-${pad2(p.d)}`
}
/** 'YYYY-MM-DD' → 그 날짜를 UTC 자정으로 (시간대와 상관없이 날짜 계산용) */
const utcOfKey = (key) => {
  const [y, m, d] = String(key).slice(0, 10).split('-').map(Number)
  return Date.UTC(y, m - 1, d)
}
/** 'YYYY-MM-DD' 의 요일 (0=일) */
export const weekdayOfKey = (key) => new Date(utcOfKey(key)).getUTCDay()
/** 'YYYY-MM-DD' 에 n 일 더하기 */
export function shiftKey(key, n) {
  const t = new Date(utcOfKey(key) + n * 86400000)
  return `${t.getUTCFullYear()}-${pad2(t.getUTCMonth() + 1)}-${pad2(t.getUTCDate())}`
}
/** 두 날짜 사이 날 수 (b - a) */
export const daysBetween = (a, b) => Math.round((utcOfKey(b) - utcOfKey(a)) / 86400000)

/** 한국 날짜로 오늘부터 days 일 뒤의 hour 시 */
export const kstAt = (now, days, hour) => kstInputDate(`${shiftKey(kstDayKey(now), days)}T${pad2(hour)}:00`)
/** 시각 ↔ datetime-local 칸의 값 (한국 시간 'YYYY-MM-DDTHH:MM') */
export function kstInput(value = new Date()) {
  const p = kstParts(value)
  return `${kstDayKey(value)}T${pad2(p.h)}:${pad2(p.min)}`
}
export const kstInputDate = (text) => new Date(`${text}${text.length === 16 ? ':00' : ''}+09:00`)

const WEEKDAY = ['일', '월', '화', '수', '목', '금', '토']
/** 오늘 18:00 · 내일 09:00 · 12월 5일 (토) 18:00 처럼 짧게 (한국 시간) */
export function kstShort(value, now = new Date()) {
  const p = kstParts(value)
  const time = `${pad2(p.h)}:${pad2(p.min)}`
  const days = daysBetween(kstDayKey(now), kstDayKey(value))
  if (days === 0) return `오늘 ${time}`
  if (days === 1) return `내일 ${time}`
  return `${p.y === kstParts(now).y ? '' : `${p.y}년 `}${p.m}월 ${p.d}일 (${WEEKDAY[p.wd]}) ${time}`
}

// AI 비서는 모든 날짜·시각을 서울(Asia/Seoul) 기준으로 다뤄요. 보는 사람의 컴퓨터 시간대와 상관없이 AI·서버와 같은 날이 되게요.
const WEEK = '일월화수목금토'
const pad = (n) => String(n).padStart(2, '0')

const fmt = new Intl.DateTimeFormat('en-CA', {
  timeZone: 'Asia/Seoul',
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  hourCycle: 'h23',
  weekday: 'short',
})
const WEEK_EN = { Sun: 0, Mon: 1, Tue: 2, Wed: 3, Thu: 4, Fri: 5, Sat: 6 }

/** 순간(ISO 글자) → 서울 시각 조각. 읽을 수 없으면 null */
export function seoulParts(iso) {
  const t = Date.parse(iso)
  if (Number.isNaN(t)) return null
  const p = Object.fromEntries(fmt.formatToParts(new Date(t)).map((x) => [x.type, x.value]))
  const year = Number(p.year)
  const month = Number(p.month)
  const day = Number(p.day)
  const hour = Number(p.hour)
  const minute = Number(p.minute)
  return {
    year,
    month,
    day,
    hour,
    minute,
    weekday: WEEK[WEEK_EN[p.weekday] ?? 0],
    dateKey: `${p.year}-${p.month}-${p.day}`,
    time: `${pad(hour)}:${pad(minute)}`,
  }
}

export const seoulYear = () => seoulParts(new Date().toISOString()).year

/** 날짜 칸(YYYY-MM-DD)과 시각 칸(HH:MM) → 서울 시각을 못 박은 글자 */
export const toSeoulInstant = (dateKey, time) => `${dateKey}T${time || '00:00'}:00+09:00`

/** 12월 3일(목) — 올해가 아니면 앞에 연도 */
export function dayText(p) {
  return `${p.year === seoulYear() ? '' : `${p.year}년 `}${p.month}월 ${p.day}일(${p.weekday})`
}

/** 12/3(목) — 올해가 아니면 앞에 연도 */
export function dayShort(p) {
  return `${p.year === seoulYear() ? '' : `${p.year}/`}${p.month}/${p.day}(${p.weekday})`
}

/** 오전 9:00 */
export const clock = (p) => `${p.hour < 12 ? '오전' : '오후'} ${p.hour % 12 || 12}:${pad(p.minute)}`

/** 글자 길이를 UTF-16 칸(String.length) 기준으로 자르되 이모지 반쪽은 남기지 않아요 (서버와 같은 기준) */
export function cutText(text, max) {
  if (text.length <= max) return text
  let end = max
  const c = text.charCodeAt(end - 1)
  if (c >= 0xd800 && c <= 0xdbff) end -= 1
  return text.slice(0, end)
}

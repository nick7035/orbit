import { CONTEST_STATUSES, nameOf } from '../../lib/labels.js'

/** 콘테스트 시각은 한국 시간으로 보여요 */
const ZONE = 'Asia/Seoul'

/** 12월 1일 (월) 18:00 · 해가 다르면 2027년 1월 1일 (금) 18:00 */
export function dateText(iso, { time = true } = {}) {
  const at = new Date(iso)
  if (Number.isNaN(at.getTime())) return ''
  const parts = (d) => Object.fromEntries(new Intl.DateTimeFormat('ko-KR', {
    timeZone: ZONE, year: 'numeric', month: 'numeric', day: 'numeric', weekday: 'short', hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
  }).formatToParts(d).map((x) => [x.type, x.value]))
  const p = parts(at)
  const year = p.year === parts(new Date()).year ? '' : `${p.year}년 `
  return `${year}${p.month}월 ${p.day}일 (${p.weekday})${time ? ` ${p.hour}:${p.minute}` : ''}`
}

/** 12월 1일 (월) ~ 12월 31일 (목) 18:00 */
export function periodText(c) {
  return `${dateText(c.startsAt, { time: false })} ~ ${dateText(c.endsAt)}`
}

/** 투표 중(VOTING, V79)은 여기서 이름을 붙여요 (공용 이름표 파일을 고치지 않게) */
export const statusName = (status) => (status === 'VOTING' ? '투표 중' : nameOf(CONTEST_STATUSES, status) ?? status)


/** 투표: 12월 28일 (월) 18:00까지 */
export const voteText = (c) => (c.voteEndsAt ? `투표 ${dateText(c.voteEndsAt)}까지` : '')

/** 진행 중: 마감까지 남은 때, 예정: 시작까지 남은 때, 투표 중: 투표 끝까지 남은 때 */
export function leftText(c) {
  const target = c.status === 'UPCOMING' ? c.startsAt : c.status === 'OPEN' ? c.endsAt : c.status === 'VOTING' ? c.voteEndsAt : null
  if (!target) return null
  const ms = Date.parse(target) - Date.now()
  if (ms <= 0) return null
  const what = c.status === 'UPCOMING' ? '시작까지' : c.status === 'VOTING' ? '투표 끝까지' : '마감까지'
  const days = Math.floor(ms / 86_400_000)
  if (days >= 1) return `${what} ${days}일`
  const hours = Math.floor(ms / 3_600_000)
  return hours >= 1 ? `${what} ${hours}시간` : `${what} 1시간 안`
}

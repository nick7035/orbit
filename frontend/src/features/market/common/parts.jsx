import Icon from '../../../components/Icon.jsx'
import { CATEGORIES, labelOf } from './codes.js'
import './market.css'

/** 금액 표시: 600000 → "600,000원" */
export const won = (n) => (n == null ? '' : `${Number(n).toLocaleString()}원`)

export function Money({ value, className = '' }) {
  return <span className={`num ${className}`}>{won(value)}</span>
}

/** 의뢰 예산 문구 */
export function budgetText(type, min, max) {
  if (type === 'FIXED') return min == null ? '고정 금액' : won(min)
  if (type === 'RANGE') return min == null && max == null ? '예산 범위' : `${won(min)} ~ ${won(max)}`
  return '견적 받기'
}

/** 분야 뱃지 */
export function CategoryBadge({ value }) {
  if (!value) return null
  return <span className={`pill mk-cat mk-cat-${value}`}>{labelOf(CATEGORIES, value)}</span>
}

/**
 * 상태 뱃지.
 *   <StatusBadge map={REQUEST_STATUS} value="OPEN" />
 */
export function StatusBadge({ map, value }) {
  if (!value) return null
  const [label, tone] = map[value] ?? [value, '']
  return <span className={`pill ${tone}`}>{label}</span>
}

/** 의뢰를 지울 수 있는지: 작업자를 정하기 전이거나, 정한 외주가 취소됐을 때 (서버도 같은 규칙으로 막아요) */
export const canDeleteRequest = (r) => r.status !== 'AWARDED' || r.contractStatus === 'CANCELLED' || !r.contractStatus

export function ErrorBanner({ error }) {
  if (!error) return null
  return <p className="error-banner" role="alert">{error}</p>
}

/** 링크로 열어도 되는 주소만 (http·https). javascript: 같은 주소는 null */
export const safeUrl = (u) => (typeof u === 'string' && /^https?:\/\//i.test(u.trim()) ? u.trim() : null)

/** 날짜만 (YYYY. M. D.). 마감일 같은 날짜 문자열은 시간대를 거치지 않고, 시각은 한국 시간 기준으로 */
export const formatDate = (d) => {
  if (!d) return ''
  const day = typeof d === 'string' && /^(\d{4})-(\d{2})-(\d{2})$/.exec(d)
  if (day) return `${Number(day[1])}. ${Number(day[2])}. ${Number(day[3])}.`
  return new Date(d).toLocaleDateString('ko-KR', { timeZone: 'Asia/Seoul' })
}

/** 프로필 이름 + 개인/팀 표시 */
export function ProfileName({ profile }) {
  if (!profile) return null
  return (
    <span className="rq-profile">
      <span className={`pill ${profile.ownerType === 'TEAM' ? 'accent' : ''}`}>
        {profile.ownerType === 'TEAM' ? '팀' : '개인'}
      </span>
      <strong>{profile.name}</strong>
    </span>
  )
}

/** 조회수: 눈 아이콘 + 숫자. 0이어도 보여요 */
export function ViewCount({ value, className = '' }) {
  const n = Number(value ?? 0).toLocaleString()
  return (
    <span className={`mk-views ${className}`} title={`조회 ${n}회`}>
      <Icon name="eye" size={15} /><span className="mk-views-label">조회</span> <span className="num">{n}</span>
    </span>
  )
}

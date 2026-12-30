/**
 * 마켓·판매(A) 화면에서 쓰는 이름표와 금액 표시.
 * 분야 목록은 마켓 공통(features/market/common/codes.js) 하나만 써요. 이름을 바꿀 때도 거기만 고치면 돼요.
 */
import { CATEGORIES } from '../common/codes.js'

export { CATEGORIES }
const CATEGORY_LABEL = Object.fromEntries(CATEGORIES.map((c) => [c.value, c.label]))
export const categoryLabel = (value) => CATEGORY_LABEL[value] ?? '기타'

export const TIERS = [
  { value: 'BASIC', label: '기본형' },
  { value: 'STANDARD', label: '표준형' },
  { value: 'PREMIUM', label: '고급형' },
]
export const tierLabel = (pkg) => pkg.name || TIERS.find((t) => t.value === pkg.tier)?.label || pkg.tier

export const STATUS = {
  DRAFT: { label: '작성 중', tone: '' },
  PUBLISHED: { label: '판매 중', tone: 'good' },
  PAUSED: { label: '잠시 멈춤', tone: 'warn' },
}

export const ownerLabel = (ownerType) => (ownerType === 'TEAM' ? '팀' : '개인')

/** 600000 → "600,000원" */
export const won = (n) => (n == null ? '—' : `${Number(n).toLocaleString()}원`)

/** 평점 4.5 (후기 3) */
export const ratingText = (avg, count) => (count ? `★ ${Number(avg).toFixed(1)} (${count})` : '리뷰 없음')

/** 이름 첫 글자 */
export const initial = (name) => (name || '?').trim().slice(0, 1)

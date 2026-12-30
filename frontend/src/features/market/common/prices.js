/** 시작 금액으로 거르기 (서비스 찾기·전문가 찾기). 값은 "최소-최대", 비우면 끝이 없어요 */
export const PRICES = [
  { value: '', label: '가격 전체' },
  { value: '0-100000', label: '10만원 이하' },
  { value: '100000-500000', label: '10만 ~ 50만원' },
  { value: '500000-1000000', label: '50만 ~ 100만원' },
  { value: '1000000-', label: '100만원 이상' },
]

/** 고른 금액을 서버에 보낼 minPrice · maxPrice 로 넣어요 */
export function addPrice(query, price) {
  const [min, max] = (price ?? '').split('-')
  if (min) query.set('minPrice', min)
  if (max) query.set('maxPrice', max)
}

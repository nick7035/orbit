/** 날짜·시각을 짧게 (예: 26. 11. 27. 오후 3:00) */
export function formatTime(value) {
  if (!value) return null
  return new Date(value).toLocaleString('ko-KR', { dateStyle: 'short', timeStyle: 'short' })
}

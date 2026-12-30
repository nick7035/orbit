/**
 * 날짜 칸(<input type="date"> 등)은 오른쪽 달력 아이콘을 눌러야만 달력이 열려요.
 * 칸 아무 데나 눌러도 달력이 열리게, 앱 전체에서 한 번만 걸어 둬요 (화면 코드는 그대로).
 * 마우스로 누를 때는 연도·월 글자가 파랗게 잡히지 않게 기본 동작(글자 칸 고르기)을 막고 달력만 열어요.
 * 키보드(Tab)로 들어오면 예전처럼 글자로 적을 수 있어요.
 */
const PICKER_TYPES = new Set(['date', 'datetime-local', 'month', 'week'])

export function startDatePickerOnClick() {
  if (typeof document === 'undefined') return
  document.addEventListener('mousedown', (e) => {
    const el = e.target
    if (e.button !== 0 || !(el instanceof HTMLInputElement) || !PICKER_TYPES.has(el.type)) return
    if (el.disabled || el.readOnly || typeof el.showPicker !== 'function') return
    e.preventDefault()
    try {
      el.showPicker()
    } catch {
      // 브라우저가 막으면 평소처럼 칸을 잡아요 (아이콘으로 열 수 있어요)
      el.focus()
    }
  })
}

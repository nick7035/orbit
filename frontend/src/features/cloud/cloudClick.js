/**
 * 파일을 눌렀을 때 할 일. 구글 드라이브와 같아요.
 *   마우스: 한 번 누르면 고르고 두 번 누르면 열어요 (여는 것은 onDoubleClick 이 해요). Ctrl · ⌘ 는 하나씩 더하거나 빼고, Shift 는 사이를 모두
 *   손가락 · 펜: 한 번에 열어요. 이미 고른 파일이 있으면 더 고르거나 빼요
 *   화면 읽기 도구: 마우스 없이 누른 것(detail 0)이라 바로 열어요
 * @returns 'only' | 'toggle' | 'range' | 'open' | null(두 번 누른 것의 두 번째)
 */
export function clickAction(e, { touch = false, selecting = false } = {}) {
  if (e.metaKey || e.ctrlKey) return 'toggle'
  if (e.shiftKey) return 'range'
  if (touch) return selecting ? 'toggle' : 'open'
  if (e.detail === 0) return 'open'
  return e.detail > 1 ? null : 'only'
}

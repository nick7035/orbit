/**
 * 화면을 떠나기 전에 물어볼 곳 (저장 안 한 편집이 있는 화면이 등록해요).
 * 링크(<a>)는 그 화면이 직접 가로채지만, 사이드바 팀 전환처럼 버튼으로 옮기는 곳은 이걸 거쳐요.
 *
 *   setLeaveGuard((then) => askAndThen(then))   // 등록 (끄려면 null)
 *   guardLeave(() => navigate(...))             // 등록된 게 있으면 먼저 물어보고, 없으면 바로
 */
let guard = null

export function setLeaveGuard(fn) {
  guard = fn
  return () => {
    if (guard === fn) guard = null
  }
}

export function guardLeave(then) {
  if (guard) guard(then)
  else then()
}

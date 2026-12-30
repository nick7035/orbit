/**
 * 포트폴리오에 보일 링크. 의뢰인은 코드가 아니라 결과를 보러 와서 GitHub 저장소 주소는 받지도 보여 주지도 않아요.
 * github.io 는 완성된 사이트라서 괜찮아요. 예전에 넣은 저장소 링크는 지우지 않고 숨기기만 해요.
 */
export function isCodeLink(url) {
  const text = String(url ?? '').trim()
  try {
    return /(^|\.)github\.com$/i.test(new URL(/^https?:\/\//i.test(text) ? text : `https://${text}`).hostname)
  } catch {
    return false
  }
}
export const shownLinks = (links) => (links ?? []).filter((l) => !isCodeLink(l.url))

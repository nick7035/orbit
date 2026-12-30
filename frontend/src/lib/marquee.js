/* 빈 곳을 끌어 고르는 네모의 계산 (화면 없이 시험해요. 화면에 붙이는 것은 useMarquee.js) */

/** 이만큼 넘게 움직여야 끌기로 봐요 (그냥 누른 것과 가려요) */
export const START_PX = 5

export const moved = (a, b) => Math.hypot(b.x - a.x, b.y - a.y) > START_PX

/** 두 점을 마주 보는 모서리로 하는 네모. 어느 쪽으로 끌어도 같아요 */
export const rectOf = (a, b) => ({
  left: Math.min(a.x, b.x), top: Math.min(a.y, b.y),
  right: Math.max(a.x, b.x), bottom: Math.max(a.y, b.y),
})

/** 조금이라도 걸치면 겹친 것으로 봐요 (딱 맞닿기만 한 것은 아니에요) */
export const overlaps = (a, b) => a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top

/** 네모에 걸친 항목의 이름들. base 는 Ctrl · ⌘ · Shift 로 시작해서 남겨 둘 것 */
export const pickedBy = (box, items, base = []) =>
  new Set([...base, ...items.filter((item) => overlaps(box, item.rect)).map((item) => item.key)])

/** 스크롤 칸의 위아래 끝에 가까우면 한 번에 내릴 만큼 (위는 음수) */
export function edgeScroll(y, top, bottom, edge = 32, max = 18) {
  if (y < top + edge) return -Math.ceil((Math.min(edge, top + edge - y) / edge) * max)
  if (y > bottom - edge) return Math.ceil((Math.min(edge, y - (bottom - edge)) / edge) * max)
  return 0
}

/** 'file:12' · 'folder:3' 을 종류별 번호로 */
export function splitKeys(keys) {
  const out = { file: new Set(), folder: new Set() }
  for (const key of keys) {
    const [kind, id] = key.split(':')
    out[kind]?.add(Number(id))
  }
  return out
}

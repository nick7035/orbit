/** Map 에 넣고, 최근에 넣은 max 개만 남겨요 */
export function put(map, key, value, max) {
  map.delete(key)
  map.set(key, value)
  while (map.size > max) map.delete(map.keys().next().value)
}

/** 여러 쪽의 카드를 한 줄로. 넘기는 사이에 글이 올라오면 같은 글이 다음 쪽에 또 올 수 있어서 한 번만 넣어요.
 *  i: 그 쪽 안에서 몇 번째인지. "더 보기"로 붙은 카드도 처음부터 차례로 나타나요 */
export function cardsOf(pages) {
  const seen = new Set()
  return pages
    .flatMap((page) => page.items.map((card, i) => ({ card, i })))
    .filter(({ card }) => !seen.has(card.id) && seen.add(card.id))
}

/** 앞에서부터 want 쪽까지 다시 받아요. 그 사이 목록이 줄어 다음 쪽이 없으면 거기서 끝나요. alive 가 false 면 null */
export async function pull(load, want, alive) {
  const pages = []
  do {
    const page = await load(pages.length, pages.at(-1)?.items.at(-1))
    if (!alive()) return null
    pages.push(page)
  } while (pages.at(-1).hasNext && pages.length < want)
  return pages
}

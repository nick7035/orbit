/**
 * 서버에는 저장됐는데 답만 못 받은 글을 다시 보내도 한 번만 남게 해요.
 * 보낼 때마다 번호(clientKey)를 붙이고, 답을 못 받은 뒤 같은 글을 다시 보내면 같은 번호를 써요 (서버가 알아보고 앞의 것을 돌려줘요).
 */
const REMEMBER_MS = 5 * 60 * 1000 // 이보다 지나서 같은 글을 쓰면 새로 보내는 것으로 봐요
const unsure = new Map() // 보내는 곳 → { body, key, at } 답을 못 받은 것

/** 겹치지 않는 번호 (http 로 연 개발 화면에는 randomUUID 가 없어요) */
export function newClientKey() {
  return globalThis.crypto?.randomUUID?.() ?? `${Date.now().toString(36)}-${Math.random().toString(36).slice(2)}${Math.random().toString(36).slice(2)}`
}

/** slot: 보내는 곳 (예: 'room:3'). send 는 번호를 붙인 body 를 받아 보내요 */
export async function sendOnce(slot, body, send) {
  const text = JSON.stringify(body)
  const last = unsure.get(slot)
  const key = last?.body === text && Date.now() - last.at < REMEMBER_MS ? last.key : newClientKey()
  unsure.delete(slot)
  try {
    return await send({ ...body, clientKey: key })
  } catch (e) {
    // 서버가 거절한 것(4xx)은 저장되지 않은 게 확실해요
    if (!(e?.status >= 400 && e.status < 500)) unsure.set(slot, { body: text, key, at: Date.now() })
    throw e
  }
}

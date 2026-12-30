/**
 * 같은 메시지의 알림은 이 브라우저(또는 앱)에서 한 번만 띄워요.
 *
 * Orbit 창이나 탭을 여러 개 열어 두면 창마다 웹소켓이 따로라서, 메시지 하나에 창 수만큼 알림이 떴어요.
 * 먼저 온 창이 localStorage 에 적어 두고, 나머지는 그걸 보고 넘어가요. 창끼리 동시에 적지 않게 잠그고(Web Locks) 확인해요.
 */
const KEY = 'orbit.notified'
const KEEP = 50

function claim(key, storage) {
  try {
    const saved = JSON.parse(storage.getItem(KEY) ?? '[]')
    const seen = Array.isArray(saved) ? saved : []
    if (seen.includes(key)) return false
    storage.setItem(KEY, JSON.stringify([...seen, key].slice(-KEEP)))
  } catch {
    // 저장이 막혀 있으면 확인할 수 없어요. 알림을 놓치는 것보다 두 번 뜨는 게 나아요
  }
  return true
}

/** key(예: 'chat-15')를 처음 맡은 창이면 show 를 불러요 */
export function notifyOnce(key, show, { storage = globalThis.localStorage, locks = globalThis.navigator?.locks } = {}) {
  const run = () => { if (claim(key, storage)) show() }
  if (!locks) return Promise.resolve().then(run)
  return locks.request('orbit-notified', run)
}

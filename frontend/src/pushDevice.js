const key = 'orbit.push'
const path = '/api/push/subscriptions'

export function device() {
  if (typeof window === 'undefined') return null
  try { return JSON.parse(localStorage.getItem(key)) } catch { return null }
}

// 저장이 막힌 휴대폰(시크릿 창 등)에서도 알림을 켜고 끄는 일은 끝까지 해요
export function rememberDevice(record) {
  try {
    if (record) localStorage.setItem(key, JSON.stringify(record))
    else localStorage.removeItem(key)
  } catch { /* 다음에 열면 다시 물어봐요 */ }
  window.dispatchEvent(new Event('orbit:push'))
}

export async function currentSubscription() {
  const registration = await navigator.serviceWorker.getRegistration('/m/')
  if (!registration || new URL(registration.scope).pathname !== '/m/') return null
  return registration.pushManager.getSubscription()
}

// 여러 화면에서 동시에 로그아웃·로그인해도 앞사람의 구독부터 끊어요.
export function withDevice(task) {
  if (typeof window === 'undefined' || !navigator.serviceWorker) return Promise.resolve()
  return navigator.locks ? navigator.locks.request(key, task) : Promise.resolve().then(task)
}

export async function cancelSubscription(sub) {
  if (sub && !await sub.unsubscribe() && await currentSubscription()) throw new Error('구독을 끊지 못했어요')
}

export const askedKey = userId => 'orbit.push.asked.' + userId

export async function clearRevokedPush(userId, permission) {
  const old = device()
  if (permission === 'granted' || !old || old.user !== userId || old.dropping) return
  await cancelSubscription(await currentSubscription())
  try { localStorage.removeItem(askedKey(userId)) } catch { /* 다음에는 묻지 않아요 */ }
  rememberDevice(null)
}

// 앞사람의 이름과 방 이름이 다음 사람에게 남지 않게 떠 있는 알림을 닫아요.
async function closeNotices() {
  const registration = await navigator.serviceWorker.getRegistration('/m/')
  if (!registration || new URL(registration.scope).pathname !== '/m/') return
  for (const notice of await registration.getNotifications()) notice.close()
}

// ask: false 는 사용자가 스위치로 직접 끈 것. 다시 켤지 묻지 않아요.
export function dropPush(token, { ask = true } = {}) {
  const old = device()
  if (!old || typeof window === 'undefined' || !navigator.serviceWorker) return Promise.resolve()
  const quiet = !ask || old.ask === false
  // 바로 화면을 떠날 수 있어서 "물어봤다" 는 표시는 여기서 지워요.
  if (!quiet) try { localStorage.removeItem(askedKey(old.user)) } catch { /* 다음에는 묻지 않아요 */ }
  try { rememberDevice({ ...old, dropping: true, ...(quiet && { ask: false }) }) } catch { /* 기기에서도 끊어요 */ }
  if (token && old.id) {
    fetch(path + '/' + old.id, {
      method: 'DELETE', headers: { Authorization: 'Bearer ' + token }, keepalive: true,
    }).catch(() => {})
  }
  return withDevice(async () => {
    const now = device()
    if (!now?.dropping || now.user !== old.user || now.id !== old.id) return
    // 기록을 지우기 전에 닫아야 화면을 떠나 못 마쳐도 다음에 다시 해요.
    await closeNotices().catch(() => {})
    await cancelSubscription(await currentSubscription())
    rememberDevice(null)
  }).catch(() => {}) // 다음 화면에서 다시 해요.
}

// 다른 탭에서 바꾼 로그인도 보려고 저장된 값을 바로 읽어요
function savedUserId() {
  try { return JSON.parse(localStorage.getItem('orbit.auth'))?.id } catch { return undefined }
}

export async function saveSubscription(user, sub, publicKey) {
  const { endpoint, keys } = sub.toJSON()
  const response = await fetch(path, {
    method: 'PUT', keepalive: true,
    headers: { Authorization: 'Bearer ' + user.token, 'Content-Type': 'application/json' },
    body: JSON.stringify({ endpoint, ...keys, publicKey }),
  })
  const result = await response.json()
  if (!response.ok || !result.data?.id) throw new Error(result.error?.message || '알림을 저장하지 못했어요')
  if (device()?.dropping || savedUserId() !== user.id) {
    await cancelSubscription(sub)
    return
  }
  rememberDevice({ user: user.id, id: result.data.id, publicKey })
}

export function syncLogin(user, previousToken, refresh = false) {
  const old = device()
  if (!old) return
  if (old.dropping || old.user !== user?.id) return dropPush(previousToken)
  if (refresh) withDevice(async () => {
    const record = device()
    if (record?.user !== user.id || record.dropping) return
    const sub = await currentSubscription()
    if (sub) await saveSubscription(user, sub, record.publicKey)
  }).catch(() => {}) // /m 에서 다시 저장해요.
}

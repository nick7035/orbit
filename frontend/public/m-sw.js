// /m 홈은 등록 범위 밖이라 아직 제어하지 않는 창도 찾아요.
async function screens() {
  const windows = await self.clients.matchAll({ type: 'window', includeUncontrolled: true })
  return windows.filter(w => /^\/m(?:\/|$)/.test(new URL(w.url).pathname))
}

const id = value => Number.isSafeInteger(value) && value > 0

async function show(event) {
  let data
  try { data = event.data.json() } catch { /* 아래 기본 문구로 보여 줘요 */ }
  if (!data || typeof data.title !== 'string' || typeof data.body !== 'string') data = {}
  const { title, body, tag, upload, t, dm, n, room } = data
  const direct = id(t) && id(dm)
  const path = direct ? '/m/open?t=' + t + '&dm=' + dm : id(n) ? '/m/open?n=' + n : '/m'
  // 받는 사람 번호는 따로 둬요. 배포 직후 떠 있는 옛 화면도 path 는 그대로 알아들어요.
  const target = direct && id(data.u) ? { path, user: data.u } : path
  if (direct || (id(t) && id(room))) {
    const chat = '/m/t/' + t + (direct ? '/dm/' + dm : '/chat/' + room)
    if ((await screens()).some(w => w.visibilityState === 'visible' && new URL(w.url).pathname === chat)) return
  }
  await self.registration.showNotification(title || '새 알림이 있어요', {
    body: body || '', tag: tag || '', renotify: !!tag && !upload, data: target,
    icon: '/mobile/icon-192.png', badge: '/mobile/badge-96.png',
  })
}

self.addEventListener('push', event => event.waitUntil(show(event)))

async function openPush(data) {
  const { path, user } = typeof data === 'string' ? { path: data } : data
  const url = user ? path + '&u=' + user : path
  const windows = await screens()
  const target = windows.find(w => w.focused) || windows[0]
  if (!target) return self.clients.openWindow(url)
  try {
    await target.focus()
    target.postMessage({ type: 'orbit-push', path, ...(user && { user }) })
  } catch {
    await self.clients.openWindow(url)
  }
}

self.addEventListener('notificationclick', event => {
  event.notification.close()
  event.waitUntil(openPush(event.notification.data))
})

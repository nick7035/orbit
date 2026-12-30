import test from 'node:test'
import { readFileSync } from 'node:fs'
import { runInNewContext } from 'node:vm'
import assert from 'node:assert/strict'
import { pushTarget } from './rules.js'
import { saveLogin, wasExpired } from '../../../src/auth.js'
import { device, dropPush, syncLogin } from '../../../src/pushDevice.js'

test('창이나 서비스 워커 없이도 로그인 코드를 읽어요', async () => {
  assert.equal(device(), null)
  await dropPush('token')
  syncLogin(null)
})

test('로그아웃 때 서버 응답과 무관하게 기기에서 끊고 실패한 경우만 다음 화면에서 재시도해요', async t => {
  const saved = new Map()
  const calls = []
  let offline = true
  const sub = {
    async unsubscribe() {
      calls.push('unsubscribe')
      if (offline) throw new Error()
      return true
    },
  }
  const globals = {
    localStorage: { getItem: k => saved.get(k), setItem: (k, v) => saved.set(k, v), removeItem: k => saved.delete(k) },
    window: new EventTarget(),
    navigator: {
      serviceWorker: {
        async getRegistration(scope) {
          return { scope: 'https://example.org' + scope, pushManager: { getSubscription: () => sub } }
        },
      },
    },
    fetch: async (url, options) => {
      calls.push([url, options.method, options.keepalive])
      return { status: 401 }
    },
  }
  for (const [key, value] of Object.entries(globals)) {
    const old = Object.getOwnPropertyDescriptor(globalThis, key)
    Object.defineProperty(globalThis, key, { value, configurable: true })
    t.after(() => old ? Object.defineProperty(globalThis, key, old) : delete globalThis[key])
  }
  saved.set('orbit.push', JSON.stringify({ user: 1, id: 7 }))
  await dropPush('test')
  assert.equal(device().dropping, true)
  offline = false
  await syncLogin({ id: 2 })
  assert.equal(device(), null)
  await syncLogin(null)
  assert.deepEqual(calls, [['/api/push/subscriptions/7', 'DELETE', true], 'unsubscribe', 'unsubscribe'])
})

test('만료된 이전 로그인과 기기 기록이 있어도 새 로그인은 만료되지 않아요', t => {
  const saved = new Map([
    ['orbit.push', JSON.stringify({ user: 1, id: 7 })],
    ['orbit.auth', JSON.stringify({ id: 1, token: 'old', expiresAt: new Date(0).toISOString() })],
  ])
  const before = Object.getOwnPropertyDescriptor(globalThis, 'localStorage')
  Object.defineProperty(globalThis, 'localStorage', { configurable: true, value: {
    getItem: key => saved.get(key), setItem: (key, value) => saved.set(key, value), removeItem: key => saved.delete(key),
  } })
  globalThis.window = new EventTarget()
  t.after(() => {
    delete globalThis.window
    if (before) Object.defineProperty(globalThis, 'localStorage', before)
    else delete globalThis.localStorage
  })
  saveLogin({ accessToken: 'new', expiresAt: new Date(Date.now() + 60000).toISOString(), user: { id: 2 } })
  assert.equal(wasExpired(), false)
})

function serviceWorker(paths) {
  const shown = []
  const opened = []
  const messages = []
  const listeners = {}
  const clients = paths.map(path => ({
    url: 'https://example.org' + path, visibilityState: 'visible',
    focus: () => opened.push(path),
    postMessage: message => {
      messages.push({ ...message })
      opened.push(message.path)
    },
  }))
  const self = {
    registration: { showNotification: (title, options) => shown.push({ title, ...options }) },
    clients: {
      matchAll(options) {
        assert.equal(options.includeUncontrolled, true)
        return clients
      },
      openWindow: url => opened.push(url),
    },
    addEventListener: (type, fn) => { listeners[type] = fn },
  }
  const code = readFileSync(new URL('../../../public/m-sw.js', import.meta.url), 'utf8')
  runInNewContext(code, { self, URL })
  assert.equal(listeners.fetch, undefined)
  return {
    shown, opened, messages,
    push: data => listeners.push({ data: { json: () => JSON.parse(data) }, waitUntil: p => p }),
    click(data) {
      let done
      listeners.notificationclick({ notification: { data, close() {} }, waitUntil: p => { done = p } })
      return done
    },
  }
}

test('보고 있는 대화는 생략하고 파일은 소리 반복 없이 묶어요', async () => {
  const sw = serviceWorker(['/m/t/2/dm/4', '/m/t/2/chat/6'])
  const payload = { title: '하늘', body: '작품', t: 2 }
  await sw.push(JSON.stringify({ ...payload, dm: 4 }))
  await sw.push(JSON.stringify({ ...payload, room: 6, n: 3 }))
  assert.equal(sw.shown.length, 0)
  await sw.push(JSON.stringify({ ...payload, upload: true, tag: 'file-2', n: 5 }))
  assert.equal(sw.shown[0].renotify, false)
  assert.equal(sw.shown[0].data, '/m/open?n=5')
  await sw.push('invalid')
  assert.equal(sw.shown[1].title, '새 알림이 있어요')
})

test('홈을 앞에 가져오고 마켓이나 내 정보 웹 화면은 건드리지 않아요', async () => {
  const sw = serviceWorker(['/market', '/messages', '/me', '/m'])
  await sw.click('/m/open?n=5')
  assert.deepEqual(sw.opened, ['/m', '/m/open?n=5'])
  const closed = serviceWorker(['/market'])
  await closed.push(JSON.stringify({ title: '하늘', body: '작품', t: 2, dm: 4, link: '//example.com' }))
  await closed.click(closed.shown[0].data)
  assert.deepEqual(closed.opened, ['/m/open?t=2&dm=4'])
})

for (const [link, expected, meetingRoom] of [
  ['/teams/1/chat?room=2&message=3', '/m/t/1/chat/2'],
  ['/teams/1/chat?room=2&message=3', '/teams/1/chat?room=2&message=3', true],
  ['/teams/1/cloud?file=2', '/m/t/1/files/2'],
  ['/teams/1/cloud?folder=2', '/m/t/1/files?folder=2'],
  ['/teams/1/settings?tab=requests', '/m'],
  ['/teams/1/settings?tab=members', '/m'],
  ['/teams', '/m'],
  [null, '/m'],
  ['/teams/1/chat?notice=4', '/m/t/1/notices/4'],
  ['/teams/1/board?task=4', '/m/t/1/tasks/4'],
  ['/teams/1/board?task=x', '/teams/1/board?task=x'],
  ['/teams/2/board?task=4', '/teams/2/board?task=4'],
  ['/teams/1/board', '/teams/1/board'],
  ['/teams/1/meeting?meeting=4', '/teams/1/meeting?meeting=4'],
  ['/contracts/3', '/contracts/3'],
  ['//example.com', '/m'],
  ['https://example.com', '/m'],
]) {
  test('푸시 이동 ' + link + ' → ' + expected, () => {
    assert.equal(pushTarget({ link, teamId: 1, meetingRoom }), expected)
  })
}

test('1:1 알림은 새 창 주소에 받는 사람을 붙이고, 열린 화면에는 옛 모양 path 와 user 를 따로 보내요', async () => {
  const payload = JSON.stringify({ title: '하늘', body: '작품', t: 2, dm: 4, u: 7 })
  const closed = serviceWorker(['/market'])
  await closed.push(payload)
  await closed.click(closed.shown[0].data)
  assert.deepEqual(closed.opened, ['/m/open?t=2&dm=4&u=7'])
  const open = serviceWorker(['/m'])
  await open.push(payload)
  await open.click(open.shown[0].data)
  assert.deepEqual(open.messages, [{ type: 'orbit-push', path: '/m/open?t=2&dm=4', user: 7 }])
})

// 브라우저의 저장소·알림·구독을 흉내 내요.
function fakeDevice(t, { closeFails = false, unsubscribeFails = false } = {}) {
  const saved = new Map([
    ['orbit.push', JSON.stringify({ user: 1, id: 7 })],
    ['orbit.push.asked.1', '1'],
  ])
  const calls = []
  const state = { unsubscribeFails }
  const sub = {
    async unsubscribe() {
      calls.push('unsubscribe')
      if (state.unsubscribeFails) throw new Error()
      return true
    },
  }
  const globals = {
    localStorage: { getItem: k => saved.get(k) ?? null, setItem: (k, v) => saved.set(k, v), removeItem: k => saved.delete(k) },
    window: new EventTarget(),
    navigator: {
      serviceWorker: {
        async getRegistration(scope) {
          return {
            scope: 'https://example.org' + scope,
            pushManager: { getSubscription: () => sub },
            async getNotifications() {
              if (closeFails) {
                calls.push('close failed')
                throw new Error()
              }
              return [{ close: () => calls.push('close') }]
            },
          }
        },
      },
    },
    fetch: async () => ({ status: 200 }),
  }
  for (const [key, value] of Object.entries(globals)) {
    const old = Object.getOwnPropertyDescriptor(globalThis, key)
    Object.defineProperty(globalThis, key, { value, configurable: true })
    t.after(() => old ? Object.defineProperty(globalThis, key, old) : delete globalThis[key])
  }
  return { saved, calls, state }
}

test('로그인이 끊겨 끊을 때는 물어본 표시를 그 자리에서 지우고 떠 있는 알림을 닫아요', async t => {
  const fake = fakeDevice(t)
  const done = dropPush('token')
  assert.equal(fake.saved.has('orbit.push.asked.1'), false)
  await done
  assert.deepEqual(fake.calls, ['close', 'unsubscribe'])
  assert.equal(device(), null)
})

test('직접 끄면 다시 묻지 않지만 떠 있는 알림은 닫아요', async t => {
  const fake = fakeDevice(t)
  await dropPush('token', { ask: false })
  assert.equal(fake.saved.has('orbit.push.asked.1'), true)
  assert.deepEqual(fake.calls, ['close', 'unsubscribe'])
})

test('직접 끄기에 실패한 뒤 다음 화면에서 다시 해도 표시가 남아요', async t => {
  const fake = fakeDevice(t, { unsubscribeFails: true })
  await dropPush('token', { ask: false })
  assert.equal(device().ask, false)
  fake.state.unsubscribeFails = false
  await syncLogin({ id: 1 })
  assert.equal(device(), null)
  assert.equal(fake.saved.has('orbit.push.asked.1'), true)
  assert.deepEqual(fake.calls, ['close', 'unsubscribe', 'close', 'unsubscribe'])
})

test('기기 기록이 없으면 물어본 표시를 건드리지 않아요', async t => {
  const fake = fakeDevice(t)
  fake.saved.delete('orbit.push')
  await dropPush('token')
  assert.equal(fake.saved.has('orbit.push.asked.1'), true)
  assert.deepEqual(fake.calls, [])
})

test('알림 닫기에 실패해도 구독은 끊어요', async t => {
  const fake = fakeDevice(t, { closeFails: true })
  await dropPush('token')
  assert.deepEqual(fake.calls, ['close failed', 'unsubscribe'])
  assert.equal(device(), null)
})

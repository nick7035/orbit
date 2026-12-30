/**
 * 실시간 연결 (STOMP over WebSocket). 앱 전체에서 연결 하나를 같이 써요.
 *
 *   const off = subscribe('/topic/rooms/1', (event) => { ... })
 *   off() // 구독 해제
 *
 * 연결이 끊기면 자동으로 다시 붙고, 구독도 다시 걸어요.
 * 끊겨 있던 동안 놓친 것은 onStatus 로 'connected' 를 받아 다시 불러오세요.
 */
import { Client } from '@stomp/stompjs'
import { api, authHeaders } from './api.js'
import { getLoginUser, onAuthChange } from './auth.js'

let client = null
const subs = new Map() // key → { destination, handler, stompSub, denied, onDenied }
const statusListeners = new Set()
let seq = 0
let status = 'idle'
let connectedToken = null // 지금 연결에 쓴 출입증
let checkingLogin = false

function setStatus(s) {
  status = s
  statusListeners.forEach((fn) => fn(s))
}

/**
 * 구독을 걸어요. receipt 를 붙여 두면 서버가 거절했을 때 오류에 같은 값이 돌아와서 어떤 구독이 거절됐는지 알 수 있어요
 */
function attach(key, entry) {
  entry.stompSub = client.subscribe(entry.destination, (msg) => deliver(entry.handler, msg), { receipt: `sub-${key}` })
}

/** 깨진 메시지는 무시해요 */
function deliver(handler, msg) {
  let body
  try {
    body = JSON.parse(msg.body)
  } catch (e) {
    console.warn('[realtime] 읽을 수 없는 메시지', e)
    return
  }
  handler(body)
}

function wsUrl() {
  const proto = location.protocol === 'https:' ? 'wss' : 'ws'
  return `${proto}://${location.host}/api/ws`
}

function ensureClient() {
  if (client) {
    activateIfOff()
    return client
  }
  client = new Client({
    brokerURL: wsUrl(),
    reconnectDelay: 2000,
    // 10초마다 서버와 신호를 주고받아요. 연결이 조용히 죽으면(와이파이 변경, 노트북 잠자기 등) 알아채고 다시 붙어요
    heartbeatIncoming: 10000,
    heartbeatOutgoing: 10000,
    beforeConnect: () => {
      connectedToken = getLoginUser()?.token ?? null
      client.connectHeaders = { ...authHeaders() }
    },
    onConnect: () => {
      // 서버가 거절한 구독(권한 없는 방·팀)은 다시 걸지 않아요. 다시 걸면 서버가 또 연결을 끊어서 2초마다 끊기기를 되풀이해요
      subs.forEach((s, key) => {
        if (!s.denied) attach(key, s)
      })
      // 다시 구독한 뒤에 알려요. 먼저 알리면 그 콜백에서 건 구독이 한 번 더 걸려서 해제할 수 없게 돼요
      setStatus('connected')
    },
    // 로그아웃으로 우리가 끈 것은 다시 붙지 않아요
    // 끊긴 연결의 구독은 버려요 (끊긴 뒤에 해제하면 예외가 나요). 다시 붙으면 onConnect 가 새로 걸어요
    onWebSocketClose: () => {
      dropSubs()
      setStatus(client.active ? 'reconnecting' : 'idle')
    },
    onStompError: (frame) => {
      console.warn('[realtime]', frame.headers.message)
      if (frame.headers.message?.includes('로그인이 필요해요')) {
        checkLogin()
        return
      }
      denySub(frame.headers['receipt-id'], frame.headers.message)
    },
  })
  setStatus('connecting')
  client.activate()
  return client
}

/**
 * 서버가 출입증을 거절했어요(끝났거나 비밀번호가 바뀜). 같은 출입증으로 계속 다시 붙지 않게 멈추고 내 정보를 불러 봐요.
 * 401 이면 api.js 가 로그아웃해요. 아직 괜찮으면 잠시 뒤 다시 연결해요.
 */
async function checkLogin() {
  if (checkingLogin) return
  checkingLogin = true
  try {
    dropSubs()
    await client.deactivate()
    setStatus('idle')
    await api('/api/users/me')
    setTimeout(activateIfOff, 2000)
  } catch (e) {
    if (e.status !== 401) setTimeout(activateIfOff, 5000)
    else if (getLoginUser()) activateIfOff() // 401 인데 로그인이 남아 있으면 그사이 새 출입증을 받은 거예요
  } finally {
    checkingLogin = false
  }
}

/** 서버가 구독을 거절했어요 (권한 없음). 그 구독은 해제될 때까지 다시 걸지 않아요 */
function denySub(receiptId, message) {
  if (!receiptId?.startsWith('sub-')) return
  const entry = subs.get(Number(receiptId.slice(4)))
  if (!entry || entry.denied) return
  entry.denied = true
  entry.stompSub = null
  console.warn('[realtime] 구독 거절:', entry.destination, message)
  entry.onDenied?.(message)
}

/**
 * @param destination 구독할 주소
 * @param handler(body) 받은 메시지
 * @param options.onDenied(message) 서버가 권한 없다고 거절했을 때 (선택)
 * @returns 구독 해제 함수 (여러 번 불러도 괜찮아요)
 */
export function subscribe(destination, handler, { onDenied } = {}) {
  const c = ensureClient()
  const key = ++seq
  const entry = { destination, handler, stompSub: null, denied: false, onDenied }
  subs.set(key, entry)
  if (c.connected) attach(key, entry)
  return () => {
    // 목록에서 먼저 빼요. 끊긴 사이 해제가 예외를 내도 다시 붙을 때 되살아나지 않게
    subs.delete(key)
    const sub = entry.stompSub
    entry.stompSub = null
    if (!sub || !client?.connected) return
    try {
      sub.unsubscribe()
    } catch (e) {
      console.warn('[realtime] 구독 해제 실패', e)
    }
  }
}

/**
 * 서버로 보내기. 서버가 받는 주소: /app/presence (이 탭의 자리 비움 여부), /app/rooms/{roomId}/typing (채팅 입력 중).
 * 연결돼 있지 않으면 보내지 않고 false. 다시 붙을 때 onStatus('connected') 에서 다시 보내세요.
 */
export function publish(destination, body) {
  if (!client?.connected) return false
  try {
    client.publish({ destination, body: JSON.stringify(body) })
    return true
  } catch {
    return false
  }
}

let connectedAs = null

/** 로그아웃으로 꺼 둔 연결을 로그인한 뒤 다시 켜요 (출입증은 beforeConnect 가 새로 담아요) */
function activateIfOff() {
  if (!client || client.active || reconnecting || !getLoginUser()) return
  setStatus('connecting')
  client.activate()
}

/** 이 사용자의 출입증으로 연결돼 있게 해요. 다른 계정으로 다시 로그인했거나 출입증이 바뀌었으면 새로 연결해요 */
export function ensureConnectedAs(userId) {
  if ((connectedAs !== null && connectedAs !== userId) || tokenChanged()) reconnect()
  else activateIfOff()
  connectedAs = userId
}

/** 로그아웃: 연결을 끊어요. 구독 목록은 남겨서 다음 연결 때 다시 걸어요 */
export function disconnect() {
  connectedAs = null
  connectedToken = null
  if (!client) return
  dropSubs()
  clearDenied()
  client.deactivate()
  setStatus('idle')
}

/** 끊기 전에 지난 연결의 구독을 버려요 (끊긴 연결에서 해제하면 예외가 나요) */
function dropSubs() {
  subs.forEach((s) => {
    s.stompSub = null
  })
}

/** 다른 계정으로 바뀌면 이전 계정에서 거절된 구독도 다시 걸어 봐요 */
function clearDenied() {
  subs.forEach((s) => {
    s.denied = false
  })
}

function tokenChanged() {
  const token = getLoginUser()?.token
  return !!client?.active && !!token && !!connectedToken && token !== connectedToken
}

onAuthChange(() => {
  if (!getLoginUser()) disconnect()
  // 비밀번호를 바꿔 새 출입증을 받으면 (다른 탭에서도) 새로 연결해요
  else if (tokenChanged()) reconnect()
  // 예전 출입증이 거절돼 멈춰 있었으면 다시 켜요
  else if (client && !client.active && !checkingLogin && subs.size > 0) activateIfOff()
})

/** 다른 계정으로 로그인했을 때 새 출입증으로 연결을 새로 맺어요 */
let reconnecting = false // 끊었다 다시 붙는 중이면 activateIfOff 가 먼저 켜지 않게 해요

export async function reconnect() {
  if (!client || reconnecting) return
  reconnecting = true
  connectedToken = null // 다시 붙는 동안 또 부르지 않게
  dropSubs()
  clearDenied()
  try {
    await client.deactivate()
  } finally {
    reconnecting = false
  }
  if (!getLoginUser() || client.active) return // 그사이 로그아웃했거나 이미 켜졌으면 그대로 둬요
  setStatus('connecting')
  client.activate()
}

export function onStatus(fn) {
  statusListeners.add(fn)
  fn(status)
  return () => statusListeners.delete(fn)
}

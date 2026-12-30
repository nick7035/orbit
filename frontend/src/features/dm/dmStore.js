import { useSyncExternalStore } from 'react'
import { api, post, upload } from '../../api.js'
import { getLoginUser, onAuthChange } from '../../auth.js'
import { toId } from '../../avatars.js'
import { onStatus, subscribe } from '../../realtime.js'
import { isScreenShared } from '../meeting/meetingSession.js'
import { chatNotifyOn, userAway } from '../chat/chatDesktopNotify.js'
import { notifyOnce } from '../../notifyOnce.js'
import { newClientKey } from '../../sendOnce.js'

/**
 * 1:1 대화의 앱 전체 상태: 안 읽은 수, 실시간(/user/queue/dm), 미리보기, 보내는 중인 것, 쓰던 글.
 * 모두 메모리에만 두고, 로그인한 사람이 바뀌면 비워요.
 *
 * 대화는 프로젝트(팀)마다 따로예요. setDmTeam 으로 정한 지금 프로젝트의 대화만 보여 주고,
 * 다른 프로젝트에 온 메시지는 안 읽은 수(others)만 세요. 주소는 dmUrl 로 만들어요 (?teamId= 를 붙여요).
 *
 *   const dm = useDm()                 // { ready, team, unread, others: [{ teamId, count }], preview, request }
 *   setDmTeam(teamId)                  // 지금 고른 프로젝트 (ChatDock 이 불러요)
 *   openDm({ id, name }, teamId)       // 대화 창에서 그 사람 대화를 열어요 (ready 일 때만 부르세요). teamId 를 안 주면 지금 프로젝트
 *   const off = onDm((event) => {})    // MESSAGE | READ | HIDDEN | SENT | OUTBOX | STALE | RESYNC
 */
const TEAMS_CHANGED_EVENT = 'orbit:teams-changed' // AppShell 과 같아요 (서로 불러서 import 하지 않아요)
const PREVIEW_MS = 8000
export const MAX_TEXT = 2000
const MAX_FILE_BYTES = 50 * 1024 * 1024

// ready: null(아직 모름) | true | false(예전 서버이거나 DB 에 표가 없어요)
// failed: 아직 모르는데 물어보다 실패했어요 (화면이 "다시 시도" 를 보여 줘요)
const EMPTY = { userId: null, ready: null, failed: false, team: null, unread: 0, others: [], preview: null, request: null }
let state = EMPTY
const watchers = new Set()
const listeners = new Set()

let generation = 0 // 로그인한 사람이 바뀌면 올려서, 늦게 온 응답을 버려요
let unreadSeq = 0
let previewTimer = null
let requestSeq = 0
let team = null // 지금 고른 프로젝트 id (state.team 과 같아요)
let viewing = null // 지금 열어 둔 대화의 상대 id
let lastView = null
let listCache = null
let outSeq = 0
let fileChain = Promise.resolve()
// 아래 셋은 "프로젝트:상대" 로 찾아요 (다른 프로젝트의 같은 사람과 섞이지 않게)
const textChains = new Map() // → Promise (보낸 순서대로 도착하게)
const outbox = new Map() // → [{ key, sendKey(다시 보내도 같은 번호), text | file, status, progress, error }]
const drafts = new Map()
const slot = (peerId, t = team) => `${t}:${peerId}`

/** 1:1 주소에 지금(또는 t) 프로젝트를 붙여요 */
export const dmUrl = (path, t = team) => `${path}${path.includes('?') ? '&' : '?'}teamId=${t}`
const aborts = new Set()
const fileAborts = new Map()

function set(patch) {
  state = { ...state, ...patch }
  watchers.forEach((fn) => fn())
}

const watch = (fn) => {
  watchers.add(fn)
  return () => watchers.delete(fn)
}

export const getDm = () => state
export const useDm = () => useSyncExternalStore(watch, getDm, () => EMPTY)

export function onDm(fn) {
  listeners.add(fn)
  return () => listeners.delete(fn)
}

const emit = (event) => listeners.forEach((fn) => fn(event))

export function loadUnread() {
  const gen = generation
  const seq = ++unreadSeq
  return api(team === null ? '/api/dm/unread' : dmUrl('/api/dm/unread'))
    .then((r) => {
      if (gen !== generation || seq !== unreadSeq) return
      set({ ready: !!r?.ready, failed: false, unread: r?.ready ? r.count : 0, others: r?.ready ? r.others ?? [] : [] })
    })
    .catch((e) => {
      // 예전 서버에는 이 주소가 없어요. 그 밖의 실패(네트워크)는 아는 값을 그대로 둬요
      if (gen !== generation || seq !== unreadSeq) return
      if (e.status === 404) set({ ready: false, failed: false, unread: 0, others: [] })
      else if (state.ready === null) set({ failed: true })
    })
}

/**
 * 지금 고른 프로젝트를 바꿔요. 열어 둔 대화·목록·미리보기는 그 프로젝트 것이라 비워요
 * (보내는 중인 것과 쓰던 글은 프로젝트별로 남아요)
 */
export function setDmTeam(teamId) {
  const next = teamId ?? null
  if (next === team) return
  team = next
  viewing = null
  lastView = null
  listCache = null
  clearTimeout(previewTimer)
  // 다른 프로젝트의 알림을 눌러 옮겨 온 것이면, 열려던 대화는 남겨요
  const request = state.request?.team === next ? state.request : null
  set({ team: next, unread: 0, others: [], preview: null, request })
  if (state.userId !== null) {
    loadUnread()
    emit({ type: 'RESYNC' })
  }
}

function resync() {
  loadUnread()
  if (state.preview && isViewing(state.preview.peer.id)) dismissPreview()
  emit({ type: 'RESYNC' })
}

/** 이 대화를 보고 있는지. 창이 보여도 다른 프로그램을 쓰는 중이면 아니에요 (읽음 처리와 같은 기준) */
const isViewing = (peerId) => viewing === peerId && !userAway()

/** 대화 화면이 열려 있는 동안 불러요. 돌려준 함수로 끝내요 */
export function setViewing(peerId) {
  viewing = peerId
  if (state.preview?.peer.id === peerId) dismissPreview()
  return () => {
    if (viewing === peerId) viewing = null
  }
}

export function dismissPreview() {
  clearTimeout(previewTimer)
  if (state.preview) set({ preview: null })
}

const previewText = (m) => m.body || (m.file?.kind === 'IMAGE' ? '사진' : `파일 · ${m.file?.name ?? ''}`)

function notify(peer, message) {
  const text = previewText(message)
  clearTimeout(previewTimer)
  set({ preview: { id: message.id, peer, text } })
  previewTimer = setTimeout(() => set({ preview: null }), PREVIEW_MS)

  // 창을 보고 있지 않고 알림 권한이 이미 있으면 OS 알림도 (권한을 새로 묻지 않아요).
  // 알림 설정의 "새 메시지 알림" 을 끄면 팀 대화와 함께 이것도 안 띄워요. 화면 안 미리보기와 안 읽은 수는 그대로예요
  if (!chatNotifyOn()) return
  if (typeof Notification === 'undefined' || Notification.permission !== 'granted' || !userAway()) return
  notifyOnce(`dm-${message.id}`, () => showOsNotice(peer, message, text)) // 창이 여러 개여도 한 번만
}

function showOsNotice(peer, message, text) {
  const sharing = isScreenShared() // 화면 공유 중이면 이름과 내용을 빼요
  const gen = generation
  const from = team // 누를 때는 다른 프로젝트를 보고 있을 수 있어요
  try {
    const n = new Notification(sharing ? 'Orbit' : peer.name, {
      body: sharing ? '새 메시지' : text,
      tag: `orbit-dm-${message.id}`,
      icon: '/orbit.svg',
    })
    n.onclick = () => {
      window.focus()
      if (gen === generation) openDm(peer, from) // 그사이 다른 계정으로 바뀌었으면 열지 않아요
      n.close()
    }
  } catch {
    // 알림을 직접 만들 수 없는 브라우저(모바일 등)
  }
}

function onEvent(event) {
  // 다른 프로젝트의 대화: 화면에는 보내지 않고 안 읽은 수(others)만 다시 세요
  if (event.teamId !== undefined && event.teamId !== team) {
    if (event.type === 'MESSAGE' || event.type === 'READ' || event.type === 'HIDDEN') loadUnread()
    return
  }
  if (event.type === 'MESSAGE') {
    emit(event)
    const mine = event.message.senderId === state.userId
    if (!mine && !event.quiet && !isViewing(event.peer.id)) notify(event.peer, event.message)
  } else if (event.type === 'READ') {
    emit(event)
    if (event.readerId !== state.userId) return
    if (state.preview?.peer.id === event.peerId) dismissPreview()
  } else if (event.type === 'HIDDEN') {
    if (lastView?.kind === 'person' && lastView.peer.id === event.peerId) lastView = { kind: 'list' }
    if (state.preview?.peer.id === event.peerId) dismissPreview()
    emit(event)
  } else {
    return
  }
  loadUnread()
}

/** ChatDock 이 떠 있는 동안 켜 둬요. 놓친 것은 재연결·탭 복귀·30초 확인으로 채워요 */
export function startDm(userId) {
  if (state.userId !== userId) {
    reset()
    set({ userId })
  }
  let last = 0
  const back = () => {
    // 탭에 돌아오면 focus 와 visibilitychange 가 같이 와서 1초 안의 것은 한 번만
    if (document.visibilityState !== 'visible' || Date.now() - last < 1000) return
    last = Date.now()
    resync()
  }
  const offDm = subscribe('/user/queue/dm', onEvent)
  const offStatus = onStatus((s) => s === 'connected' && resync())
  const timer = setInterval(() => document.visibilityState === 'visible' && resync(), 30000)
  document.addEventListener('visibilitychange', back)
  window.addEventListener('focus', back)
  window.addEventListener(TEAMS_CHANGED_EVENT, resync) // 사람 목록·보낼 수 있는지가 바뀌어요
  loadUnread()
  return () => {
    offDm()
    offStatus()
    clearInterval(timer)
    document.removeEventListener('visibilitychange', back)
    window.removeEventListener('focus', back)
    window.removeEventListener(TEAMS_CHANGED_EVENT, resync)
  }
}

function reset() {
  generation += 1
  clearTimeout(previewTimer)
  aborts.forEach((abort) => abort())
  aborts.clear()
  fileAborts.clear()
  outbox.clear()
  drafts.clear()
  textChains.clear()
  fileChain = Promise.resolve()
  viewing = null
  lastView = null
  listCache = null
  state = { ...EMPTY, team } // 고른 프로젝트는 화면(ChatDock)이 정해서 그대로 둬요
  watchers.forEach((fn) => fn())
}

onAuthChange(() => {
  if (state.userId !== null && toId(getLoginUser()?.id) !== state.userId) reset()
})

export function openDm(user, t = team) {
  const id = toId(user?.id)
  if (id === null) return
  set({ request: { id, name: user.name, team: t, seq: ++requestSeq } })
}

export const clearRequest = () => set({ request: null })

// ── 화면이 기억해 둘 것 (메모리에만) ──
export const getLastView = () => lastView
export const setLastView = (view) => { lastView = view }
export const getListCache = () => listCache
export const setListCache = (value) => { listCache = value }
export const getDraft = (peerId) => drafts.get(slot(peerId)) ?? ''
export const setDraft = (peerId, text) => {
  if (text) drafts.set(slot(peerId), text)
  else drafts.delete(slot(peerId))
}

// ── 보내기 (창을 닫거나 다른 사람을 열어도 계속 보내고, 실패한 것은 남아요) ──
// 보낼 것은 보낼 때의 프로젝트(t)에 묶여요. 화면은 지금 프로젝트 것만 봐요
export const outboxOf = (peerId, t = team) => outbox.get(slot(peerId, t)) ?? []

function putOut(peerId, items, t = team) {
  if (items.length) outbox.set(slot(peerId, t), items)
  else outbox.delete(slot(peerId, t))
  if (t === team) emit({ type: 'OUTBOX', peerId })
}

const patchOut = (peerId, key, patch, t = team) =>
  putOut(peerId, outboxOf(peerId, t).map((o) => (o.key === key ? { ...o, ...patch } : o)), t)

export const removeOut = (peerId, key, t = team) =>
  putOut(peerId, outboxOf(peerId, t).filter((o) => o.key !== key), t)

export function cancelOut(peerId, key) {
  if (!outboxOf(peerId).some(o => o.key === key && o.file)) return
  fileAborts.get(key)?.()
  removeOut(peerId, key)
}

async function transmit(peerId, key, gen, t) {
  const item = gen === generation && outboxOf(peerId, t).find((o) => o.key === key)
  if (!item) return
  const path = `/api/dm/with/${peerId}`
  let abort = null
  try {
    let message
    if (item.file) {
      if (item.file.size > MAX_FILE_BYTES) throw new Error('파일은 50MB 까지 보낼 수 있어요')
      const up = upload(dmUrl(`${path}/files?clientKey=${item.sendKey}`, t), item.file, {},
        (progress) => gen === generation && patchOut(peerId, key, { progress }, t))
      abort = up.abort
      aborts.add(abort)
      fileAborts.set(key, abort)
      message = await up.promise
    } else {
      message = await post(dmUrl(`${path}/messages`, t), { body: item.text, clientKey: item.sendKey })
    }
    if (gen !== generation) return
    // 화면이 두 알림을 한 번에 그리도록, 메시지를 먼저 넣고 '보내는 중' 줄을 빼요
    if (t === team) emit({ type: 'SENT', peerId, message })
    removeOut(peerId, key, t)
    loadUnread()
  } catch (e) {
    if (gen !== generation) return
    patchOut(peerId, key, { status: 'failed', error: e.message || '보내지 못했어요', code: e.code }, t)
    if (e.code === 'DM_NOT_TEAMMATE' && t === team) emit({ type: 'STALE', peerId })
  } finally {
    fileAborts.delete(key)
    if (abort) aborts.delete(abort)
  }
}

function enqueue(peerId, key, isFile, t) {
  const gen = generation
  const run = () => transmit(peerId, key, gen, t)
  if (isFile) fileChain = fileChain.then(run) // 파일은 한 번에 하나씩 차례로
  else textChains.set(slot(peerId, t), (textChains.get(slot(peerId, t)) ?? Promise.resolve()).then(run))
}

function add(peerId, item) {
  if (team === null) return
  const key = ++outSeq
  putOut(peerId, [...outboxOf(peerId), { key, sendKey: newClientKey(), status: 'sending', progress: 0, ...item }])
  enqueue(peerId, key, !!item.file, team)
}

export const sendText = (peerId, text) => add(peerId, { text })
export const sendFiles = (peerId, files) => [...files].forEach((file) => add(peerId, { file }))

export function retryOut(peerId, key) {
  const item = outboxOf(peerId).find((o) => o.key === key)
  if (!item || item.status !== 'failed') return
  patchOut(peerId, key, { status: 'sending', progress: 0, error: undefined })
  enqueue(peerId, key, !!item.file, team)
}

import { useSyncExternalStore } from 'react'
import { upload } from '../../api.js'
import { getLoginUser, onAuthChange } from '../../auth.js'

/**
 * 녹음 조각 올리기. 회의에서 나가도 이어서 올리게 화면 밖(모듈)에 둬요.
 * 실패하면 몇 번 다시 해 보고, 그래도 안 되면 items 에 남겨서 사용자가 다시 보낼 수 있어요.
 *
 *   item = { id, userId, meetingId, sessionId, blob, offsetMs, durationSec, status: sending | failed, error, canRetry }
 */
const RETRY_MS = [2000, 6000, 15000]

let items = []
let recording = false
const listeners = new Set()

function set(next) {
  items = next
  watchUnload()
  listeners.forEach((fn) => fn())
}

const patch = (id, change) => set(items.map((x) => (x.id === id ? { ...x, ...change } : x)))

// ── 탭을 닫기 전에 물어보기 (아직 안 올라간 소리가 사라지니까요) ──
const onBeforeUnload = (e) => {
  e.preventDefault()
  e.returnValue = ''
}
function watchUnload() {
  const needed = hasUnsentRecording()
  window.removeEventListener('beforeunload', onBeforeUnload)
  if (needed) window.addEventListener('beforeunload', onBeforeUnload)
}

/** 아직 서버에 다 못 올린 녹음이 있는지 (녹음 중 포함). 지금 로그아웃하면 사라져요 */
export function hasUnsentRecording() {
  return recording || items.length > 0
}

/** 지금 내 목소리를 녹음하고 있는지 */
export function setRecordingNow(on) {
  recording = on
  watchUnload()
}

// 로그아웃하거나 다른 사람이 로그인하면 남은 녹음을 버려요 (다른 사람 이름으로 올라가지 않게)
// 올리는 중인 요청도 멈춰요 (로그아웃 뒤에 앞 사람 출입증으로 계속 올라가지 않게)
const inflight = new Map() // item id → abort
onAuthChange(() => {
  const id = getLoginUser()?.id
  for (const x of items) {
    if (String(x.userId) === String(id)) continue
    inflight.get(x.id)?.()
    inflight.delete(x.id)
  }
  if (items.some((x) => String(x.userId) !== String(id))) set(items.filter((x) => String(x.userId) === String(id)))
})

const wait = (ms) => new Promise((resolve) => setTimeout(resolve, ms))
const alive = (id) => items.some((x) => x.id === id)

/** 다시 보내도 소용없는 오류 (권한 없음, 너무 큼 등) */
const permanent = (e) => e.status >= 400 && e.status < 500 && ![401, 408, 429].includes(e.status)

async function send(item) {
  for (let i = 0; ; i++) {
    if (!alive(item.id) || String(getLoginUser()?.id) !== String(item.userId)) return
    try {
      const job = upload(`/api/meetings/${item.meetingId}/recording/${item.sessionId}/parts`, item.blob,
        { clientKey: item.id, offsetMs: item.offsetMs, durationSec: item.durationSec })
      inflight.set(item.id, job.abort)
      await job.promise
      inflight.delete(item.id)
      set(items.filter((x) => x.id !== item.id))
      return
    } catch (e) {
      inflight.delete(item.id)
      if (!alive(item.id)) return // 로그아웃 등으로 버린 조각이에요
      const giveUp = permanent(e)
      if (giveUp || i >= RETRY_MS.length) {
        if (alive(item.id)) patch(item.id, { status: 'failed', error: e.message, canRetry: !giveUp })
        return
      }
      await wait(RETRY_MS[i])
    }
  }
}

export function addRecordingPart(part) {
  const id = crypto.randomUUID()
  const item = { ...part, id, status: 'sending', error: '', canRetry: true }
  set([...items, item])
  send(item)
}

export function retryFailedParts() {
  const failed = items.filter((x) => x.status === 'failed' && x.canRetry)
  failed.forEach((x) => {
    patch(x.id, { status: 'sending', error: '' })
    send(x)
  })
}

export function discardFailedParts() {
  set(items.filter((x) => x.status !== 'failed'))
}

export function useRecordingUploads() {
  return useSyncExternalStore(
    (fn) => { listeners.add(fn); return () => listeners.delete(fn) },
    () => items,
  )
}

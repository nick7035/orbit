/**
 * 채팅방 "입력 중" 표시 (카톡처럼).
 *
 *   const notify = useTypingNotifier(roomId)   // 입력칸이 바뀔 때 notify(text), 보낼 때 notify('')
 *   const typers = useTypingUsers(roomId, meId) // 지금 입력 중인 사람 id (먼저 시작한 순서)
 *
 * - 입력하는 동안 1.5초마다 "입력 중"을 보내고, 3초 동안 입력이 없거나 보내거나 다 지우면 "멈춤"을 보내요
 * - 받는 쪽은 4초 동안 신호가 없으면 스스로 지워요 (멈춤 신호를 놓쳐도 남지 않게)
 * - "메시지 입력 중 상태 보기"를 끄면 보내지도 받지도 않아요. 그래서 켠 사람끼리만 보여요.
 *   이 설정은 이 기기(브라우저)에만 저장돼요 (카톡 PC 판처럼 기기마다 따로)
 */
import { useEffect, useRef, useState, useSyncExternalStore } from 'react'
import { onStatus, publish, subscribe } from '../../realtime.js'

const SETTING_KEY = 'orbit.chat.typingIndicator'
const SEND_EVERY_MS = 1500
const STOP_AFTER_MS = 3000
const EXPIRE_MS = 4000

// ── 설정: 메시지 입력 중 상태 보기 (기본 켜짐) ──

const settingListeners = new Set()

export function typingIndicatorOn() {
  try {
    return localStorage.getItem(SETTING_KEY) !== 'off'
  } catch {
    return true
  }
}

export function setTypingIndicator(on) {
  try {
    localStorage.setItem(SETTING_KEY, on ? 'on' : 'off')
  } catch {
    // 저장이 막혀 있으면 이번 화면에서만
  }
  settingListeners.forEach((fn) => fn())
}

function subscribeSetting(fn) {
  settingListeners.add(fn)
  // 다른 탭에서 바꿔도 따라가요
  const onStorage = (e) => e.key === SETTING_KEY && fn()
  window.addEventListener('storage', onStorage)
  return () => {
    settingListeners.delete(fn)
    window.removeEventListener('storage', onStorage)
  }
}

export function useTypingIndicatorSetting() {
  return useSyncExternalStore(subscribeSetting, typingIndicatorOn)
}

// ── 보내기 ──

/** 입력칸 글이 바뀔 때마다 부르는 함수를 돌려줘요. 방을 바꾸거나 화면을 떠나면 "멈춤"을 보내요 */
export function useTypingNotifier(roomId) {
  const on = useTypingIndicatorSetting()
  const state = useRef({ typing: false, sentAt: 0, timer: null })

  useEffect(() => {
    const s = state.current
    const stop = () => {
      clearTimeout(s.timer)
      if (s.typing && roomId != null) publish(`/app/rooms/${roomId}/typing`, { typing: false })
      s.typing = false
      s.sentAt = 0
    }
    s.stop = stop
    return stop
  }, [roomId, on])

  return (text) => {
    const s = state.current
    if (!on || roomId == null) return
    if (!text || !text.trim()) {
      s.stop?.()
      return
    }
    const now = Date.now()
    if (!s.typing || now - s.sentAt >= SEND_EVERY_MS) {
      if (publish(`/app/rooms/${roomId}/typing`, { typing: true })) {
        s.typing = true
        s.sentAt = now
      }
    }
    clearTimeout(s.timer)
    s.timer = setTimeout(() => s.stop?.(), STOP_AFTER_MS)
  }
}

// ── 받기 ──

/** 이 방에서 지금 입력 중인 사람들의 id. 먼저 입력을 시작한 사람이 앞이에요. 나는 빼요 */
export function useTypingUsers(roomId, meId) {
  const on = useTypingIndicatorSetting()
  const [typers, setTypers] = useState([])

  useEffect(() => {
    setTypers([])
    if (!on || roomId == null) return undefined
    const seen = new Map() // userId → { since, timer }
    const publishList = () => setTypers([...seen.entries()].sort((a, b) => a[1].since - b[1].since).map(([id]) => id))
    const drop = (id) => {
      const t = seen.get(id)
      if (!t) return
      clearTimeout(t.timer)
      seen.delete(id)
      publishList()
    }
    const off = subscribe(`/topic/rooms/${roomId}/typing`, (e) => {
      if (e?.type !== 'TYPING') return
      const id = Number(e.userId)
      if (String(id) === String(meId)) return
      if (!e.typing) {
        drop(id)
        return
      }
      const cur = seen.get(id)
      if (cur) clearTimeout(cur.timer)
      seen.set(id, { since: cur?.since ?? Date.now(), timer: setTimeout(() => drop(id), EXPIRE_MS) })
      if (!cur) publishList()
    })
    // 연결이 끊기면 멈춤 신호를 놓칠 수 있어서 비워요
    const offStatus = onStatus((st) => {
      if (st !== 'connected' && seen.size) {
        seen.forEach((t) => clearTimeout(t.timer))
        seen.clear()
        publishList()
      }
    })
    return () => {
      off()
      offStatus()
      seen.forEach((t) => clearTimeout(t.timer))
    }
  }, [roomId, meId, on])

  return typers
}

/** "김철수님이" · "김철수님, 이영희님이" · "김철수님 외 2명이" (+ " 입력 중") */
export function typingText(names) {
  if (!names.length) return ''
  if (names.length === 1) return `${names[0]}님이 입력 중`
  if (names.length === 2) return `${names[0]}님, ${names[1]}님이 입력 중`
  return `${names[0]}님 외 ${names.length - 1}명이 입력 중`
}

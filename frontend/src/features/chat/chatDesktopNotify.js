/**
 * 팀 대화 새 메시지 브라우저 알림 (카톡처럼).
 *
 * - 화면을 보고 있지 않을 때만 (탭이 숨겨졌거나 창에 포커스가 없을 때) 알려요
 * - Orbit 창을 여러 개 열어 두어도 메시지 하나에 한 번만 알려요 (notifyOnce.js)
 * - 내가 보낸 메시지와 시스템 메시지는 알리지 않아요
 * - 알림을 누르면 창으로 돌아와 그 팀의 그 대화방을 열어요
 * - 켜고 끄기는 1:1 대화 알림(dm/dmStore.js)과 같이 써요. 이 기기(브라우저)에만 저장돼요 (기본 켜짐). 브라우저 권한은 사용자가 버튼을 누를 때만 물어요
 */
import { useSyncExternalStore } from 'react'
import { isScreenShared } from '../meeting/meetingSession.js'
import { notifyOnce } from '../../notifyOnce.js'

const SETTING_KEY = 'orbit.chat.desktopNotify'
const DISMISS_KEY = 'orbit.chat.desktopNotifyAsked'

const listeners = new Set()
const emit = () => listeners.forEach((fn) => fn())

export const canChatNotify = () => typeof window !== 'undefined' && 'Notification' in window

/** 'granted' | 'denied' | 'default' | 'unsupported' */
export function chatNotifyPermission() {
  return canChatNotify() ? Notification.permission : 'unsupported'
}

export function chatNotifyOn() {
  try {
    return localStorage.getItem(SETTING_KEY) !== 'off'
  } catch {
    return true
  }
}

export function setChatNotify(on) {
  try {
    localStorage.setItem(SETTING_KEY, on ? 'on' : 'off')
  } catch {
    // 저장이 막혀 있으면 이번 화면에서만
  }
  if (on) askChatNotifyPermission()
  emit()
}

/** 대화 화면의 "알림 켜기" 안내를 닫았는지 */
export function chatNotifyAskDismissed() {
  try {
    return localStorage.getItem(DISMISS_KEY) === '1'
  } catch {
    return false
  }
}

export function dismissChatNotifyAsk() {
  try {
    localStorage.setItem(DISMISS_KEY, '1')
  } catch {
    // 무시
  }
  emit()
}

/** 브라우저 알림 권한을 물어요. 버튼을 누를 때(사용자 동작) 불러야 해요 */
export function askChatNotifyPermission() {
  if (!canChatNotify() || Notification.permission !== 'default') return
  try {
    const done = Notification.requestPermission(() => emit())
    if (done && typeof done.then === 'function') done.then(emit, () => {})
  } catch {
    // 옛 브라우저
  }
}

const snapshot = () => `${chatNotifyOn() ? 1 : 0}|${chatNotifyPermission()}|${chatNotifyAskDismissed() ? 1 : 0}`
const subscribeSetting = (fn) => {
  listeners.add(fn)
  // 다른 탭에서 바꾸거나, 브라우저 설정에서 권한을 바꾸고 돌아오면 다시 읽어요
  window.addEventListener('storage', fn)
  window.addEventListener('focus', fn)
  return () => {
    listeners.delete(fn)
    window.removeEventListener('storage', fn)
    window.removeEventListener('focus', fn)
  }
}

/** { on, permission, dismissed } */
export function useChatNotifySetting() {
  const s = useSyncExternalStore(subscribeSetting, snapshot, () => '1|unsupported|0')
  const [on, permission, dismissed] = s.split('|')
  return { on: on === '1', permission, dismissed: dismissed === '1' }
}

// ── 알림을 눌렀을 때 대화방으로 가기 (AppShell 이 라우터 이동 함수를 넣어 줘요) ──

let openRoom = null

/** fn(teamId, roomId). 화면을 떠날 때는 null */
export function setChatNotifyOpener(fn) {
  openRoom = fn
}

/** 사용자가 지금 화면을 보고 있지 않은지 */
export function userAway() {
  if (typeof document === 'undefined') return false
  return document.visibilityState === 'hidden' || !document.hasFocus()
}

const textOf = (m) => {
  if (m.type === 'VOTE') return `투표 · ${m.content ?? ''}`.trim()
  if (m.content) return m.content
  if (m.file) return `파일 · ${m.file.name ?? ''}`.trim()
  return '새 메시지'
}

/**
 * 새 팀 대화 메시지를 알려요. 보고 있거나, 꺼 두었거나, 권한이 없으면 아무것도 안 해요.
 */
export function notifyTeamChat({ teamId, teamName, roomId, roomName, message, meId }) {
  if (!message || !message.sender || message.deleted) return
  if (String(message.sender.id) === String(meId)) return
  if (!userAway() || !chatNotifyOn() || chatNotifyPermission() !== 'granted') return
  notifyOnce(`chat-${message.id}`, () => showTeamChat({ teamId, teamName, roomId, roomName, message }))
}

function showTeamChat({ teamId, teamName, roomId, roomName, message }) {
  const sharing = isScreenShared() // 화면 공유 중이면 이름과 내용을 빼요
  const where = [teamName, roomName].filter(Boolean).join(' · ')
  try {
    const n = new Notification(sharing ? 'Orbit' : `${message.sender.name}${where ? ` (${where})` : ''}`, {
      body: sharing ? '새 팀 대화 메시지' : textOf(message).slice(0, 200),
      tag: `orbit-chat-${roomId}`, // 같은 방은 마지막 알림 하나만 남겨요
      renotify: true,
      icon: '/orbit.svg',
    })
    n.onclick = () => {
      window.focus()
      openRoom?.(teamId, roomId)
      n.close()
    }
  } catch {
    // 알림을 직접 만들 수 없는 브라우저(모바일 등)
  }
}

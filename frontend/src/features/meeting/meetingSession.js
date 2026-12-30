import { useSyncExternalStore } from 'react'
import { sharingTabs } from './sharingTabs.js'

/**
 * 지금 참여 중인 회의 (앱 전체에서 하나).
 *
 * 회의 연결(WebRTC)은 AppShell 의 MeetingHost 가 계속 붙잡고 있어서,
 * 사이드바에서 실시간 코딩·캘린더 등으로 옮겨 가도 회의가 끊기지 않아요.
 * 회의실 화면은 "자리(slot)"만 내어 주고, MeetingHost 가 그 자리 위에 회의 화면을 그려요.
 *
 *   session = { teamId, meetingId, micOn, camOn, canSpeak, camBusy, me, isLeader, title, startedAt, ended, recording, failed,
 *               cameraStream (내 카메라 MediaStream, 팝업 미리보기용), sharing (내 화면 공유 중), deviceError (장치를 바꾸다 생긴 문제) }
 */
let session = null
let slot = null // { el, teamId }
let controls = null // { toggleMic, toggleCam, openDevices }
const listeners = new Set()

const tabs = sharingTabs(() => listeners.forEach((fn) => fn()))

function emit() {
  tabs.set(!!session?.sharing)
  listeners.forEach((fn) => fn())
}

function subscribe(fn) {
  listeners.add(fn)
  return () => listeners.delete(fn)
}

export function getMeetingSession() {
  return session
}

/** 이 탭이나 다른 탭에서 내 화면을 공유하는 중인지. 그동안은 새 메시지의 이름과 내용을 보여 주지 않아요 */
export const isScreenShared = () => !!session?.sharing || tabs.get()
export const useScreenShared = () => useSyncExternalStore(subscribe, isScreenShared)

/** 회의 들어가기 (이미 다른 회의에 있으면 그 회의에서는 나가요) */
export function startMeetingSession({ teamId, meetingId, micOn = true, camOn = false, me, isLeader = false, title = '' }) {
  session = {
    teamId: Number(teamId), meetingId: Number(meetingId),
    micOn, camOn, canSpeak: micOn, camBusy: false,
    me, isLeader, title, startedAt: null, ended: null,
  }
  emit()
}

/** 회의 화면이 알려 주는 제목·시작 시각·미디어 상태·종료 여부 */
export function updateMeetingSession(patch) {
  if (!session) return
  const next = { ...session, ...patch }
  if (Object.keys(patch).every((k) => session[k] === next[k])) return
  session = next
  emit()
}

/** 회의실 밖 팝업에서 마이크·카메라를 끄고 켤 수 있게 조작 함수를 등록해요 */
export function setMeetingControls(next) {
  controls = next
}

export function toggleSessionMic() {
  controls?.toggleMic?.()
}

export function toggleSessionCam() {
  controls?.toggleCam?.()
}

/** 팝업의 마이크(mic)·카메라(cam) 아이콘 우클릭: 장치 고르기 */
export function openSessionDevices(e, button) {
  controls?.openDevices?.(e, button)
}

/** 회의에서 나가기 (MeetingHost 가 회의 화면을 내리면서 서버에 나가기를 보내요) */
export function endMeetingSession() {
  if (!session) return
  session = null
  controls = null
  emit()
}

export function useMeetingSession() {
  return useSyncExternalStore(subscribe, getMeetingSession)
}

/** 회의실 화면이 회의를 보여 줄 자리를 등록해요. 자리가 없으면 회의는 숨겨진 채 계속돼요 */
export function setMeetingSlot(el, teamId) {
  const next = el ? { el, teamId: Number(teamId) } : null
  if (slot?.el === next?.el) return
  slot = next
  emit()
}

export function useMeetingSlot() {
  return useSyncExternalStore(subscribe, () => slot)
}

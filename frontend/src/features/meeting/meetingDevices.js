import { useEffect, useState, useSyncExternalStore } from 'react'
import { openContextMenu } from '../../components/AppContextMenu.jsx'

/**
 * 회의에서 쓸 장치(마이크·헤드셋/스피커·카메라) 고르기.
 * 고른 장치는 이 브라우저에 저장해서 다음 회의에서도 써요. 빈 값('')은 "컴퓨터 기본 장치"예요.
 * 저장한 장치가 빠져 있으면 기본 장치를 쓰고, 저장한 값은 그대로 둬요 (다시 꽂으면 다음에 또 써요).
 */
const KEY = 'orbit.meeting.devices'
const AUDIO_CONSTRAINTS = { echoCancellation: true, noiseSuppression: true, autoGainControl: true }
const VIDEO_CONSTRAINTS = { width: { ideal: 1280 }, height: { ideal: 720 } }

export const canPickSpeaker = typeof HTMLMediaElement !== 'undefined' && 'setSinkId' in HTMLMediaElement.prototype

function load() {
  let v = null
  try { v = JSON.parse(localStorage.getItem(KEY) || 'null') } catch { /* 저장이 막혔거나 깨졌으면 기본 장치 */ }
  const id = (x) => (typeof x === 'string' ? x : '')
  return { mic: id(v?.mic), speaker: id(v?.speaker), cam: id(v?.cam) }
}

let saved = load()
const listeners = new Set()

export const savedDevice = (kind) => saved[kind]

/** kind: mic | speaker | cam */
export function saveDevice(kind, id) {
  saved = { ...saved, [kind]: id }
  try { localStorage.setItem(KEY, JSON.stringify(saved)) } catch { /* 저장이 막혀도 이번 회의에서는 바뀌어요 */ }
  listeners.forEach((fn) => fn())
}

/**
 * 마이크(mic)나 카메라(cam)를 켜요.
 * strict: 방금 직접 고른 장치라 다른 장치로 대신하지 않아요. 아니면 저장한 장치가 없을 때 기본 장치를 써요
 */
export async function openDevice(kind, id, { strict = false } = {}) {
  const ask = (extra) => navigator.mediaDevices.getUserMedia(kind === 'mic'
    ? { audio: { ...AUDIO_CONSTRAINTS, ...extra } }
    : { video: { ...VIDEO_CONSTRAINTS, ...extra } })
  if (id) {
    try {
      return await ask({ deviceId: { exact: id } })
    } catch (e) {
      if (strict || !['OverconstrainedError', 'NotFoundError'].includes(e?.name)) throw e
    }
  }
  return ask(kind === 'cam' ? { facingMode: 'user' } : {})
}

/** 지금 쓰는 장치 ('' 은 기본 장치, 꺼져 있으면 null) */
export function deviceIdOf(stream) {
  const track = stream?.getTracks()[0]
  if (!track || track.readyState !== 'live') return null
  const id = track.getSettings().deviceId
  return id === 'default' ? '' : id ?? null
}

/** 소리를 내보낼 장치. 고른 장치가 빠지면 기본 장치로, 다시 꽂으면 그 장치로 돌아가요. mic: 권한이 생기면 목록이 바뀌어서 다시 봐요 */
export function useSpeakerId(mic) {
  const wanted = useSyncExternalStore((fn) => { listeners.add(fn); return () => listeners.delete(fn) }, () => saved.speaker)
  const [id, setId] = useState('')
  useEffect(() => {
    const media = navigator.mediaDevices
    if (!wanted || !canPickSpeaker || !media) { setId(''); return undefined }
    let off = false
    const check = async () => {
      const list = await media.enumerateDevices().catch(() => [])
      if (!off) setId(list.some((d) => d.kind === 'audiooutput' && d.deviceId === wanted) ? wanted : '')
    }
    check()
    media.addEventListener('devicechange', check)
    return () => { off = true; media.removeEventListener('devicechange', check) }
  }, [wanted, mic])
  return id
}

/** 아직 이름을 못 보는 장치 종류 ('audio' · 'video'). 연결된 장치가 없는 종류는 빼요 */
export function lockedKinds(list) {
  return [['audio', 'audioinput'], ['video', 'videoinput']]
    .filter(([, kind]) => list.some((d) => d.kind === kind) && list.every((d) => d.kind !== kind || !d.label))
    .map(([name]) => name)
}

/** 권한을 못 받은 이유. failed: [{ kind: 'audio' | 'video', denied }] */
export function unlockError(failed) {
  const names = failed.map((f) => (f.kind === 'audio' ? '마이크' : '카메라')).join('와 ')
  return failed.some((f) => f.denied)
    ? `${names} 권한이 꺼져 있어요. 주소창 왼쪽의 사이트 설정에서 허용해 주세요. 허용하지 않아도 회의에는 들어갈 수 있어요.`
    : `${names}를 열지 못했어요. 다른 프로그램이 쓰고 있는지, 잘 연결돼 있는지 확인해 주세요.`
}

// ── 입장 전 고르기 ───────────────────────────────────────────────

/**
 * 입장 창에서 쓰는 장치 목록. { mics, speakers, cams, locked, unlock, error, saved }
 * locked: 권한을 허용하기 전이라 장치 이름이 비어 있어요. unlock() 으로 권한을 물어보고 목록을 다시 받아요
 */
export function useDeviceChoices() {
  const current = useSyncExternalStore((fn) => { listeners.add(fn); return () => listeners.delete(fn) }, () => saved)
  const [all, setAll] = useState([])
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  useEffect(() => {
    const media = navigator.mediaDevices
    if (!media?.enumerateDevices) return undefined
    let off = false
    const read = async () => {
      const list = await media.enumerateDevices().catch(() => [])
      if (!off) setAll(list)
    }
    read()
    media.addEventListener('devicechange', read)
    return () => { off = true; media.removeEventListener('devicechange', read) }
  }, [])
  const real = (kind) => all.filter((d) => d.kind === kind && d.deviceId && !['default', 'communications'].includes(d.deviceId))
    .map((d, i) => ({ id: d.deviceId, label: clean(d.label) || `장치 ${i + 1}` }))
  // 마이크와 카메라는 권한이 따로라서, 이름을 못 보는 쪽만 물어봐요
  const locked = lockedKinds(all)
  const unlock = async () => {
    if (busy) return
    setBusy(true)
    setError('')
    const failed = []
    for (const kind of locked) {
      try {
        const stream = await navigator.mediaDevices.getUserMedia({ [kind]: true })
        const list = await navigator.mediaDevices.enumerateDevices().catch(() => null) // 쓰는 동안만 이름을 주는 브라우저가 있어요
        stream.getTracks().forEach((t) => t.stop())
        if (list) setAll(list)
      } catch (e) {
        failed.push({ kind, denied: e?.name === 'NotAllowedError' })
      }
    }
    if (failed.length) setError(unlockError(failed))
    setBusy(false)
  }
  return {
    mics: real('audioinput'),
    speakers: real('audiooutput'),
    cams: real('videoinput'),
    locked: locked.length > 0,
    unlock,
    busy,
    error,
    saved: current,
  }
}

// ── 우클릭 메뉴 ──────────────────────────────────────────────────

/** "마이크(USB Audio) (046d:0825)" 처럼 뒤에 붙는 제품 번호는 빼요 */
const clean = (label) => label.replace(/\s*\([0-9a-f]{4}:[0-9a-f]{4}\)$/i, '')

/** 장치 한 종류의 메뉴 항목. current: 지금 쓰는 장치 */
function deviceItems(kind, list, current, onPick) {
  // Chrome 은 "기본값 - 이름", "커뮤니케이션 - 이름" 을 같은 장치로 한 번 더 넣어 줘요
  const real = list.filter((d) => d.deviceId && !['default', 'communications'].includes(d.deviceId))
  const item = (id, label) => ({
    key: `${kind}-${id || 'default'}`, label, tip: label,
    icon: current === id ? 'check' : undefined, hint: current === id ? '사용 중' : undefined,
    onSelect: () => onPick(id),
  })
  const items = real.map((d, i) => item(d.deviceId, clean(d.label) || `장치 ${i + 1}`))
  if (kind === 'cam') return items // 카메라는 컴퓨터 기본 장치라는 게 따로 없어요
  const name = clean(list.find((d) => d.deviceId === 'default')?.label ?? '').replace(/^.*? - /, '')
  return [item('', name ? `기본 장치 · ${name}` : '기본 장치'), ...items]
}

const note = (key, label) => ({ key, label, tip: label, disabled: true, onSelect: () => {} })

/**
 * 장치 아이콘 우클릭 메뉴. 마이크 아이콘(mic)은 마이크와 헤드셋·스피커를, 카메라 아이콘(cam)은 카메라를 골라요.
 * rtc: useMeetingRtc 가 돌려준 값 / speakerId: 지금 소리가 나오는 장치
 */
export async function openDeviceMenu(e, button, { rtc, speakerId }) {
  e.preventDefault()
  e.stopPropagation()
  // 목록을 기다리는 동안 이벤트가 비워져서 자리를 먼저 적어 둬요
  const at = {
    preventDefault() {}, stopPropagation() {}, currentTarget: e.currentTarget, clientX: e.clientX, clientY: e.clientY,
  }
  const all = await navigator.mediaDevices?.enumerateDevices().catch(() => []) ?? []
  const of = (kind) => all.filter((d) => d.kind === kind)
  const locked = (list) => list.length > 0 && list.every((d) => !d.label) // 권한을 허용하기 전에는 이름이 비어 있어요

  const unlock = (kind, icon) => ({
    key: `${kind}-unlock`, label: '권한을 허용하고 고르기', icon,
    onSelect: async () => {
      try {
        const stream = await openDevice(kind, '')
        stream.getTracks().forEach((t) => t.stop())
      } catch (err) {
        rtc.deviceFailed(kind, err)
        return
      }
      openDeviceMenu(at, button, { rtc, speakerId })
    },
  })

  if (button === 'cam') {
    const cams = of('videoinput')
    const current = deviceIdOf(rtc.cameraStream) ?? savedDevice('cam')
    openContextMenu(at, [
      { title: '카메라' },
      ...(cams.length === 0 ? [note('cam-none', '연결된 카메라가 없어요')]
        : locked(cams) ? [unlock('cam', 'video')]
          : deviceItems('cam', cams, current, rtc.pickCam)),
    ], '카메라 고르기')
    return
  }

  const mics = of('audioinput')
  const speakers = of('audiooutput')
  const wantedMic = mics.some((d) => d.deviceId === savedDevice('mic')) ? savedDevice('mic') : ''
  openContextMenu(at, [
    { title: '마이크' },
    ...(mics.length === 0 ? [note('mic-none', '연결된 마이크가 없어요')]
      : locked(mics) ? [unlock('mic', 'mic')]
        : deviceItems('mic', mics, deviceIdOf(rtc.localAudio) ?? wantedMic, rtc.pickMic)),
    { divider: true },
    { title: '헤드셋 · 스피커' },
    ...(!canPickSpeaker ? [note('speaker-none', '이 브라우저에서는 바꿀 수 없어요')]
      : locked(speakers) ? [note('speaker-locked', '마이크 권한을 허용하면 고를 수 있어요')]
        : deviceItems('speaker', speakers, speakerId, rtc.pickSpeaker)),
  ], '마이크와 헤드셋 고르기')
}

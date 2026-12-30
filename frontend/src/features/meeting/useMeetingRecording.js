import { useCallback, useEffect, useRef, useState } from 'react'
import { get, post } from '../../api.js'
import { onStatus, subscribe } from '../../realtime.js'
import { addRecordingPart, setRecordingNow } from './recordingUploads.js'

/** 이만큼씩 끊어 올려요. 브라우저가 갑자기 꺼져도 마지막 조각만 잃어요 */
const PART_MS = 5 * 60 * 1000
/** 이보다 짧으면 말이 들어 있을 수 없어요 */
const MIN_MS = 700
const MIC_LOST = '마이크 연결이 끊겨서 내 녹음을 멈췄어요.'
const TYPES = ['audio/webm;codecs=opus', 'audio/webm', 'audio/mp4', 'audio/ogg;codecs=opus']

/**
 * 회의 녹음. 회의 전체의 켜짐·꺼짐은 서버가 알고, 내 목소리는 내가 동의했을 때만 이 브라우저에서 녹음해요.
 * 마이크를 끄면(음소거) 그동안은 조용한 소리만 녹음돼요. 화면 공유 소리와 다른 사람 목소리는 녹음하지 않아요.
 * 처음부터 끝까지 마이크가 꺼져 있던 조각은 올리지 않아요 (음성 변환은 길이만큼 요금과 한도를 써요).
 */
export default function useMeetingRecording({ meetingId, me, joined, stream, micOn }) {
  const [state, setState] = useState(null) // { available, sessionId, startedBy, startedAt, zero }
  const [consent, setConsent] = useState({}) // sessionId → agree | decline
  const [recordingMine, setRecordingMine] = useState(false)
  const [notice, setNotice] = useState('')
  const [busy, setBusy] = useState(false)
  const seq = useRef(0)
  const micNow = useRef(micOn)
  const partNow = useRef(null) // 지금 녹음 중인 조각 { heard: 마이크가 한 번이라도 켜져 있었는지 }

  useEffect(() => {
    micNow.current = micOn
    if (micOn && partNow.current) partNow.current.heard = true
  }, [micOn])

  const apply = useCallback((s, askedAt) => {
    // zero: 녹음이 시작된 때 (이 브라우저의 performance.now 기준)
    setState((prev) => (prev?.sessionId && prev.sessionId === s.sessionId
      ? { ...s, zero: prev.zero }
      : { ...s, zero: askedAt - s.elapsedMs }))
  }, [])

  const load = useCallback(async () => {
    const n = ++seq.current
    try {
      const s = await get(`/api/meetings/${meetingId}/recording`)
      if (n === seq.current) apply(s, performance.now())
    } catch (e) {
      console.warn('[meeting] 녹음 상태를 불러오지 못했어요', e)
    }
  }, [meetingId, apply])

  useEffect(() => {
    if (!joined) return undefined
    load()
    const off = subscribe('/user/queue/meetings', (e) => {
      if (String(e.meetingId) !== String(meetingId)) return
      if (e.event === 'RECORDING_STARTED') load()
      else if (e.event === 'RECORDING_STOPPED') {
        seq.current += 1
        setState((prev) => (prev ? { ...prev, sessionId: null } : prev))
        setNotice(`${e.user ? `${e.user.name}님이 ` : ''}녹음을 멈췄어요. 회의가 끝나면 '회의 내역'에서 글로 볼 수 있어요.`)
        load()
      }
    })
    // 연결이 끊긴 사이에 켜졌거나 꺼졌을 수 있어요
    // onStatus 는 지금 상태로 바로 한 번 불러요. 위에서 이미 불렀으니 그건 건너뛰고, 다시 붙을 때만 새로 받아요
    let firstStatus = true
    const offStatus = onStatus((s) => {
      const init = firstStatus
      firstStatus = false
      if (s === 'connected' && !init) load()
    })
    return () => { seq.current += 1; off(); offStatus() }
  }, [joined, meetingId, load])

  useEffect(() => {
    if (!notice) return undefined
    const t = setTimeout(() => setNotice(''), 9000)
    return () => clearTimeout(t)
  }, [notice])

  const sessionId = state?.sessionId ?? null
  const zero = state?.zero
  const agreed = !!sessionId && consent[sessionId] === 'agree'

  // ── 내 마이크 녹음 ──
  useEffect(() => {
    if (!agreed || !joined || !stream) return undefined
    if (typeof MediaRecorder === 'undefined') {
      setNotice('이 브라우저는 녹음을 지원하지 않아서 내 목소리는 녹음되지 않아요.')
      return undefined
    }
    const mimeType = TYPES.find((t) => MediaRecorder.isTypeSupported(t))
    let current = null
    let timer = null

    const begin = () => {
      const rec = new MediaRecorder(stream, { ...(mimeType ? { mimeType } : {}), audioBitsPerSecond: 32000 })
      const from = performance.now()
      const chunks = []
      const part = { heard: micNow.current }
      rec.ondataavailable = (e) => { if (e.data.size > 0) chunks.push(e.data) }
      rec.onstop = () => {
        const ms = performance.now() - from
        const blob = new Blob(chunks, { type: rec.mimeType || mimeType || 'audio/webm' })
        if (blob.size === 0) {
          setNotice('녹음된 소리가 없어요. 마이크가 연결돼 있는지 확인해 주세요.')
          return
        }
        if (ms < MIN_MS || !part.heard) return
        addRecordingPart({
          userId: me.id, meetingId, sessionId, blob,
          offsetMs: Math.max(0, Math.round(from - zero)), durationSec: Math.round(ms / 1000),
        })
      }
      // 녹음기가 멈추면 다음 조각을 만들지 않고 녹음 표시·이탈 경고도 바로 꺼요 (5분 타이머까지 기다리지 않게)
      rec.onerror = () => halt('녹음 중에 문제가 생겨 내 녹음을 멈췄어요. 내 목소리가 일부 빠졌을 수 있어요.')
      rec.start()
      current = rec
      partNow.current = part
      timer = setTimeout(() => {
        const old = rec
        try { begin() } catch { failed() }
        if (old.state !== 'inactive') old.stop()
      }, PART_MS)
    }
    const failed = () => {
      setRecordingMine(false)
      setRecordingNow(false)
      setNotice('녹음을 시작하지 못했어요. 마이크 설정을 확인해 주세요.')
    }
    let halted = false
    const halt = (message) => {
      if (halted) return
      halted = true
      clearTimeout(timer)
      try {
        if (current && current.state !== 'inactive') current.stop() // 지금까지 녹음한 조각은 올려요
      } catch {
        // 이미 멈췄어요
      }
      setRecordingMine(false)
      setRecordingNow(false)
      setNotice(message)
    }
    // 마이크(USB 등)를 뽑으면 소리 트랙이 끝나요
    const tracks = stream.getAudioTracks()
    const onEnded = () => halt(MIC_LOST)
    tracks.forEach((t) => t.addEventListener('ended', onEnded))

    try {
      begin()
      setRecordingMine(true)
      setRecordingNow(true)
      setNotice((now) => (now === MIC_LOST ? '다른 마이크로 녹음을 이어가고 있어요.' : now))
    } catch {
      failed()
    }
    return () => {
      halted = true
      tracks.forEach((t) => t.removeEventListener('ended', onEnded))
      clearTimeout(timer)
      if (current && current.state !== 'inactive') current.stop()
      setRecordingMine(false)
      setRecordingNow(false)
    }
  }, [agreed, joined, stream, sessionId, zero, meetingId, me.id])

  // ── 조작 ──
  const answer = useCallback((value) => {
    if (sessionId) setConsent((c) => ({ ...c, [sessionId]: value }))
  }, [sessionId])

  const run = async (fn, fallback) => {
    setBusy(true)
    setNotice('')
    try {
      await fn()
    } catch (e) {
      setNotice(e.message || fallback)
      load()
    } finally {
      setBusy(false)
    }
  }

  /** 시작을 누른 사람은 동의한 것으로 봐요 (시작 전에 안내 창에서 확인해요) */
  const start = () => run(async () => {
    seq.current += 1
    const s = await post(`/api/meetings/${meetingId}/recording/start`)
    seq.current += 1
    setConsent((c) => ({ ...c, [s.sessionId]: 'agree' }))
    apply(s, performance.now())
  }, '녹음을 시작하지 못했어요.')

  const stop = () => run(() => post(`/api/meetings/${meetingId}/recording/stop`), '녹음을 멈추지 못했어요.')

  return {
    available: state?.available ?? false,
    loaded: state !== null,
    active: !!sessionId,
    startedBy: state?.startedBy,
    startedAt: state?.startedAt,
    consent: sessionId ? consent[sessionId] : undefined,
    recordingMine, notice, busy, answer, start, stop,
  }
}

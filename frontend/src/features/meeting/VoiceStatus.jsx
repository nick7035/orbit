import { useCallback, useEffect, useRef, useState } from 'react'
import { get, post } from '../../api.js'
import { onStatus, subscribe } from '../../realtime.js'
import Icon from '../../components/Icon.jsx'

const EVENTS = ['TRANSCRIPT_CHANGED', 'RECORDING_STARTED', 'RECORDING_STOPPED', 'MEETING_ENDED']

/** 녹음을 글로 바꾸는 상태 한 줄: 기다리는 중·실패(다시 변환)·말소리 없음. 다 바뀌었으면 아무것도 보여 주지 않아요 */
export default function VoiceStatus({ meetingId }) {
  const [data, setData] = useState(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const seq = useRef(0)

  const load = useCallback(async () => {
    const n = ++seq.current
    try {
      const t = await get(`/api/meetings/${meetingId}/transcript`)
      if (n === seq.current) setData(t)
    } catch (e) {
      // 곁들이는 안내라서 못 불러와도 회의록은 그대로 보여 줘요
      console.warn('[meeting] 음성 변환 상태를 불러오지 못했어요', e)
    }
  }, [meetingId])

  useEffect(() => {
    setData(null)
    setError('')
    load()
    const off = subscribe('/user/queue/meetings', (e) => {
      if (EVENTS.includes(e.event) && String(e.meetingId) === String(meetingId)) load()
    })
    // onStatus 는 지금 상태로 바로 한 번 불러요. 위에서 이미 불렀으니 그건 건너뛰고, 다시 붙을 때만 새로 받아요
    let firstStatus = true
    const offStatus = onStatus((s) => {
      const init = firstStatus
      firstStatus = false
      if (s === 'connected' && !init) load()
    })
    return () => { seq.current += 1; off(); offStatus() }
  }, [meetingId, load])

  const retry = async () => {
    setBusy(true)
    setError('')
    try {
      await post(`/api/meetings/${meetingId}/transcript/retry`)
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy(false)
      load()
    }
  }

  if (!data) return null
  const { waiting, failed } = data
  const silent = data.total > 0 && data.empty === data.total
  return (
    <>
      {waiting > 0 && (
        <p className="mt-voice-state" role="status">
          <Icon name="clock" size={15} />
          <span>
            {data.engineReady
              ? `녹음 ${waiting}개를 글로 바꾸고 있어요.`
              : `녹음 ${waiting}개가 변환을 기다리고 있어요. ${data.message ?? ''}`}
          </span>
        </p>
      )}
      {failed > 0 && (
        <p className="mt-voice-state is-bad" role="alert">
          <Icon name="alert" size={15} />
          <span>
            녹음 {failed}개를 글로 바꾸지 못했어요.{waiting === 0 && data.message ? ` (${data.message})` : ''}
            {!data.retryable && ' 음성 보관 기간(7일)이 지나서 다시 변환할 수 없어요.'}
            {error && ` ${error}`}
          </span>
          {data.retryable && <button type="button" className="btn btn-sm" disabled={busy} onClick={retry}>다시 변환</button>}
        </p>
      )}
      {silent && <p className="muted">녹음에서 말소리를 찾지 못했어요. 마이크가 꺼져 있었을 수 있어요.</p>}
    </>
  )
}

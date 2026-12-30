import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import Icon from '../../components/Icon.jsx'
import { useAsk } from '../../components/AskDialog.jsx'
import TeamScope from '../../components/TeamScope.jsx'
import { RecordingUploadNotice } from './MeetingRecordingUi.jsx'
import MeetingRoom from './MeetingRoom.jsx'
import {
  endMeetingSession,
  openSessionDevices,
  toggleSessionCam,
  toggleSessionMic,
  updateMeetingSession,
  useMeetingSession,
  useMeetingSlot,
} from './meetingSession.js'
import './meeting.css'
import './meeting-share.css'

/** 회의실 화면의 자리(slot)가 화면 어디에 있는지 따라가요 (사이드바 접기·창 크기 변경 포함) */
function useSlotRect(el) {
  const [rect, setRect] = useState(null)
  useLayoutEffect(() => {
    if (!el) { setRect(null); return undefined }
    let last = ''
    const measure = () => {
      const r = el.getBoundingClientRect()
      const key = `${r.top}|${r.left}|${r.width}|${r.height}`
      if (key !== last) {
        last = key
        setRect({ top: r.top, left: r.left, width: r.width, height: r.height })
      }
    }
    measure()
    const ro = new ResizeObserver(measure)
    ro.observe(el)
    if (document.body) ro.observe(document.body)
    window.addEventListener('resize', measure)
    window.addEventListener('scroll', measure, true)
    return () => {
      ro.disconnect()
      window.removeEventListener('resize', measure)
      window.removeEventListener('scroll', measure, true)
    }
  }, [el])
  return rect
}

function useElapsed(startedAt) {
  const [now, setNow] = useState(Date.now())
  useEffect(() => {
    if (!startedAt) return undefined
    const t = setInterval(() => setNow(Date.now()), 1000)
    return () => clearInterval(t)
  }, [startedAt])
  if (!startedAt) return ''
  const s = Math.max(0, Math.floor((now - new Date(startedAt).getTime()) / 1000))
  const h = Math.floor(s / 3600)
  const mm = String(Math.floor((s % 3600) / 60)).padStart(2, '0')
  const ss = String(s % 60).padStart(2, '0')
  return h > 0 ? `${h}:${mm}:${ss}` : `${mm}:${ss}`
}

const PILL_MARGIN = 12

/** 팝업 왼쪽의 내 카메라 화면 (회의실 타일처럼 거울 모드) */
function SelfCam({ stream }) {
  const ref = useRef(null)
  useEffect(() => {
    const el = ref.current
    if (!el) return undefined
    el.srcObject = stream
    el.play?.().catch(() => {})
    return () => { el.srcObject = null }
  }, [stream])
  return (
    <span className="mt-pill-cam">
      <video ref={ref} autoPlay playsInline muted aria-label="내 카메라" />
      <span className="mt-pill-cam-me" aria-hidden="true">나</span>
    </span>
  )
}

function clampPillPos(left, top, width, height) {
  const maxLeft = Math.max(PILL_MARGIN, window.innerWidth - width - PILL_MARGIN)
  const maxTop = Math.max(PILL_MARGIN, window.innerHeight - height - PILL_MARGIN)
  return {
    left: Math.round(Math.min(Math.max(PILL_MARGIN, left), maxLeft)),
    top: Math.round(Math.min(Math.max(PILL_MARGIN, top), maxTop)),
  }
}

/** 회의실 밖에 있을 때 떠 있는 "회의 참여 중" 팝업 (드래그로 이동 + 마이크·카메라 켜기/끄기) */
function MeetingPill({ session, pos, onPosChange, onReturn, onLeave }) {
  const elapsed = useElapsed(session.ended ? null : session.startedAt)
  const pillRef = useRef(null)
  const dragRef = useRef(null)
  const [dragging, setDragging] = useState(false)

  // 창 크기가 줄어들어도 팝업이 화면 밖으로 나가지 않게 보정해요
  useEffect(() => {
    if (!pos) return undefined
    const clamp = () => {
      const el = pillRef.current
      if (!el) return
      const r = el.getBoundingClientRect()
      const next = clampPillPos(pos.left, pos.top, r.width, r.height)
      if (next.left !== pos.left || next.top !== pos.top) onPosChange(next)
    }
    clamp()
    window.addEventListener('resize', clamp)
    return () => window.removeEventListener('resize', clamp)
  }, [pos, onPosChange, session.ended, session.recording, session.camOn, session.sharing])

  const onPointerDown = (e) => {
    if (e.button !== 0 && e.pointerType === 'mouse') return
    if (e.target.closest('button, a, input, [data-no-drag]')) return
    const el = pillRef.current
    if (!el) return
    const r = el.getBoundingClientRect()
    dragRef.current = {
      pointerId: e.pointerId,
      startX: e.clientX,
      startY: e.clientY,
      origLeft: r.left,
      origTop: r.top,
      width: r.width,
      height: r.height,
      moved: false,
    }
    el.setPointerCapture(e.pointerId)
  }

  const onPointerMove = (e) => {
    const d = dragRef.current
    if (!d || d.pointerId !== e.pointerId) return
    const dx = e.clientX - d.startX
    const dy = e.clientY - d.startY
    if (!d.moved && Math.hypot(dx, dy) < 3) return
    if (!d.moved) {
      d.moved = true
      setDragging(true)
    }
    onPosChange(clampPillPos(d.origLeft + dx, d.origTop + dy, d.width, d.height))
  }

  const onPointerUp = (e) => {
    const d = dragRef.current
    if (!d || d.pointerId !== e.pointerId) return
    try { pillRef.current?.releasePointerCapture(e.pointerId) } catch { /* ignore */ }
    dragRef.current = null
    setDragging(false)
  }

  const style = pos ? { left: pos.left, top: pos.top, right: 'auto', bottom: 'auto' } : undefined
  // 포인터를 놓친 경우(창 밖에서 놓기·다른 요소가 가져감)에도 끌기를 끝내요. 안 그러면 계속 끌리는 상태로 남아요
  const onLostPointerCapture = (e) => {
    const d = dragRef.current
    if (!d || d.pointerId !== e.pointerId) return
    dragRef.current = null
    setDragging(false)
  }
  const dragProps = { ref: pillRef, style, onPointerDown, onPointerMove, onPointerUp, onPointerCancel: onPointerUp, onLostPointerCapture }

  if (session.ended) {
    return (
      <div {...dragProps} className={`mt-pill ended ${dragging ? 'is-dragging' : ''}`} role="status">
        <span className="mt-pill-grip" aria-hidden="true" title="끌어서 이동"><Icon name="grip" size={14} /></span>
        <span className="mt-pill-icon"><Icon name="video" size={16} /></span>
        <span className="mt-pill-text">
          <b>회의가 끝났어요</b>
          <span>{session.ended.name ? `${session.ended.name}님이 회의를 끝냈어요` : session.title}</span>
        </span>
        <button type="button" className="btn btn-sm" onClick={endMeetingSession}>닫기</button>
      </div>
    )
  }

  const micLive = !!(session.micOn && session.canSpeak)
  const camOn = !!session.camOn
  const camLive = camOn && !!session.cameraStream?.getVideoTracks().some((t) => t.readyState === 'live')

  return (
    <div {...dragProps} className={`mt-pill ${dragging ? 'is-dragging' : ''} ${camLive ? 'has-cam' : ''}`} role="status" aria-label="회의 참여 중">
      <span className="mt-pill-grip" aria-hidden="true" title="끌어서 이동"><Icon name="grip" size={14} /></span>
      {camLive ? <SelfCam stream={session.cameraStream} /> : <span className="mt-pill-dot" aria-hidden="true" />}
      <span className="mt-pill-text">
        <b>회의 참여 중{session.recording && <span className="mt-pill-rec"> · 녹음 중</span>}{elapsed && <span className="mt-pill-time num"> · {elapsed}</span>}</b>
        {session.sharing && <span className="mt-pill-share"><Icon name="screen" size={12} /> 내 화면 공유 중</span>}
        {session.deviceError
          ? <span role="alert" title={session.deviceError}>{session.deviceError}</span>
          : <span title={session.title}>{session.title || '회의'}</span>}
      </span>
      <div className="mt-pill-ctrls">
        <button type="button" className={`icon-btn mt-pill-ctrl ${micLive ? '' : 'is-off'}`}
          onClick={toggleSessionMic} onContextMenu={(e) => openSessionDevices(e, 'mic')} aria-pressed={!micLive}
          aria-label={micLive ? '마이크 끄기' : '마이크 켜기'} title={`${micLive ? '마이크 끄기' : '마이크 켜기'} (우클릭: 마이크·헤드셋 선택)`}>
          <Icon name={micLive ? 'mic' : 'micOff'} size={16} />
        </button>
        <button type="button" className={`icon-btn mt-pill-ctrl ${camOn ? '' : 'is-off'}`}
          onClick={toggleSessionCam} onContextMenu={(e) => openSessionDevices(e, 'cam')} disabled={session.camBusy} aria-pressed={camOn}
          aria-label={camOn ? '카메라 끄기' : '카메라 켜기'} title={`${camOn ? '카메라 끄기' : '카메라 켜기'} (우클릭: 카메라 선택)`}>
          <Icon name={camOn ? 'video' : 'videoOff'} size={16} />
        </button>
      </div>
      <button type="button" className="btn btn-primary btn-sm" onClick={onReturn}>
        <Icon name="arrowLeft" size={14} /> 돌아가기
      </button>
      <button type="button" className="icon-btn mt-pill-leave" aria-label="회의 나가기" title="회의 나가기" onClick={onLeave}>
        <Icon name="leave" size={16} />
      </button>
    </div>
  )
}

/**
 * 참여 중인 회의를 앱 전체에서 붙잡고 있어요 (AppShell 에 한 번만 둬요).
 * - 회의실 화면에 있으면: 회의실이 내어 준 자리 위에 회의 화면을 그대로 보여 줘요
 * - 다른 메뉴에 있으면: 회의 화면은 숨긴 채 연결(소리·카메라·채팅)을 유지하고, 이동 가능한 "회의 참여 중" 팝업을 띄워요
 */
export default function MeetingHost() {
  const session = useMeetingSession()
  const slot = useMeetingSlot()
  const navigate = useNavigate()
  const dialog = useAsk()
  const [pillPos, setPillPos] = useState(null)
  const visible = !!(session && slot && slot.teamId === session.teamId)
  const rect = useSlotRect(visible ? slot.el : null)

  // 회의가 끝나면 다음 회의를 위해 팝업 위치를 기본값으로 돌려놔요
  useEffect(() => {
    if (!session) setPillPos(null)
  }, [session])

  // 로그아웃 등으로 화면 틀(AppShell)이 사라지면 회의에서도 나가요
  useEffect(() => () => endMeetingSession(), [])

  // 입장에 실패했는데 회의실 밖에 있으면 오류 화면을 볼 수 없어서 세션을 바로 닫아요 ("참여중" 팝업이 남지 않게)
  const failedOutside = !!session?.failed && !visible
  useEffect(() => {
    if (failedOutside) endMeetingSession()
  }, [failedOutside])

  if (!session) return <RecordingUploadNotice />

  const confirmLeave = async () => {
    const ok = await dialog.confirm({
      title: '회의에서 나갈까요?',
      confirmText: '나가기',
      danger: true,
    })
    if (ok) endMeetingSession()
  }

  const style = visible && rect
    ? { top: rect.top, left: rect.left, width: rect.width, height: rect.height }
    : undefined

  return (
    <>
      <div className={`mt-host ${visible && rect ? 'is-visible' : 'is-hidden'}`} style={style} aria-hidden={!visible} inert={!visible}>
        {/* 회의 중에 다른 화면을 봐도 회의실은 회의를 연 프로젝트의 프로필이에요 */}
        <TeamScope teamId={session.teamId}>
          <MeetingRoom
            key={session.meetingId}
            meetingId={session.meetingId}
            teamId={session.teamId}
            me={session.me}
            isLeader={session.isLeader}
            micOnStart={session.micOn}
            camOnStart={session.camOn}
            onClose={endMeetingSession}
            onMeta={updateMeetingSession}
          />
        </TeamScope>
      </div>
      {!visible && (
        <MeetingPill
          session={session}
          pos={pillPos}
          onPosChange={setPillPos}
          onReturn={() => navigate(`/teams/${session.teamId}/meeting`)}
          onLeave={confirmLeave}
        />
      )}
      <RecordingUploadNotice />
      {dialog.node}
    </>
  )
}

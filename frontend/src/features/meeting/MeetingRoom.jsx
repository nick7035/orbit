import { useEffect, useRef, useState } from 'react'
import { post } from '../../api.js'
import Avatar from '../../components/Avatar.jsx'
import Icon from '../../components/Icon.jsx'
import { useAsk } from '../../components/AskDialog.jsx'
import { boostAudio } from './audioBoost.js'
import MeetingChat from './MeetingChat.jsx'
import MeetingFilePane from './MeetingFilePane.jsx'
import { RecordingBar, RecordingConsent, RecordingStart } from './MeetingRecordingUi.jsx'
import { openDeviceMenu, useSpeakerId } from './meetingDevices.js'
import { setMeetingControls } from './meetingSession.js'
import MeetingToolbar from './MeetingToolbar.jsx'
import { ShareCoach, SharingBar, shouldShowShareCoach } from './MeetingShareUi.jsx'
import useMeetingRecording from './useMeetingRecording.js'
import useMeetingRtc from './useMeetingRtc.js'
import { menuScope } from '../../components/AppContextMenu.jsx'

// 브라우저는 동시에 만들 수 있는 AudioContext 수가 적어서, 타일들이 하나를 같이 쓰고 다 놓으면 닫아요
let audioCtx = null
let audioUsers = 0

function acquireAudio() {
  const Ctx = window.AudioContext || window.webkitAudioContext
  if (!Ctx) return null
  audioCtx ??= new Ctx()
  audioUsers += 1
  if (audioCtx.state === 'suspended') audioCtx.resume().catch(() => {})
  return audioCtx
}

function releaseAudio() {
  audioUsers -= 1
  if (audioUsers > 0) return
  audioCtx?.close().catch(() => {})
  audioCtx = null
}

/** 말하는 중인지(소리 크기) 알아내요. 타일 테두리가 켜져요 */
function useSpeaking(stream, active) {
  const [speaking, setSpeaking] = useState(false)
  useEffect(() => {
    if (!stream || !active || stream.getAudioTracks().length === 0) { setSpeaking(false); return undefined }
    const ctx = acquireAudio()
    if (!ctx) return undefined
    const src = ctx.createMediaStreamSource(stream)
    const analyser = ctx.createAnalyser()
    analyser.fftSize = 512
    src.connect(analyser)
    const data = new Uint8Array(analyser.frequencyBinCount)
    const timer = setInterval(() => {
      analyser.getByteFrequencyData(data)
      let sum = 0
      for (const v of data) sum += v
      setSpeaking(sum / data.length > 14)
    }, 180)
    return () => { clearInterval(timer); src.disconnect(); releaseAudio() }
  }, [stream, active, stream?.getAudioTracks().length])
  return speaking
}

// 사람마다 들리는 소리 크기 (0~200, 100 이 원래 크기). 내 화면에서만 바뀌고, 다음 회의에서도 그대로예요
const VOLUME_KEY = 'orbit.meeting.volumes'
const MAX_VOLUME = 200
function readVolumes() {
  try {
    const saved = JSON.parse(localStorage.getItem(VOLUME_KEY) || '{}')
    return saved && typeof saved === 'object' ? saved : {}
  } catch {
    return {}
  }
}
function useVolumes() {
  const [volumes, setVolumes] = useState(readVolumes)
  const setVolume = (userId, value) => {
    setVolumes((now) => {
      const next = { ...now }
      if (value === 100) delete next[userId] // 기본(100)은 적어 두지 않아요
      else next[userId] = value
      try {
        localStorage.setItem(VOLUME_KEY, JSON.stringify(next))
      } catch {
        // 저장이 막힌 브라우저에서는 이번 회의에서만 바뀌어요
      }
      return next
    })
  }
  const volumeOf = (userId) => {
    const v = Number(volumes[userId])
    return Number.isFinite(v) ? Math.min(MAX_VOLUME, Math.max(0, v)) : 100
  }
  return { volumeOf, setVolume }
}

function RemoteAudio({ stream, speakerId, volume = 100 }) {
  const ref = useRef(null)
  const loudRef = useRef(null) // 100% 보다 클 때 키운 소리를 내는 곳
  const boostRef = useRef(null)
  const loud = volume > 100
  const tracks = stream?.getAudioTracks().length ?? 0
  // 상대의 소리는 연결된 뒤에 붙어요. 빈 스트림으로 시작한 <audio> 는 저절로 재생되지 않아서, 소리가 붙으면 다시 연결해요
  useEffect(() => { if (ref.current) ref.current.srcObject = stream }, [stream, tracks])
  useEffect(() => {
    if (ref.current) ref.current.volume = Math.min(volume, 100) / 100
    boostRef.current?.setGain(volume / 100)
  }, [volume])
  // 100% 를 넘으면 원래 소리는 끄고 키운 소리만 들려줘요. 키우기가 아직 안 켜졌으면 원래 소리를 그대로 둬요
  useEffect(() => {
    if (!loud || !tracks) return undefined
    const ctx = acquireAudio()
    if (!ctx) return undefined
    const el = ref.current
    const loudEl = loudRef.current
    const boost = boostAudio(ctx, stream, volume / 100)
    boostRef.current = boost
    loudEl.srcObject = boost.stream
    const sync = () => {
      const on = ctx.state === 'running' && !loudEl.paused
      el.muted = on
      loudEl.muted = !on
    }
    sync()
    ctx.addEventListener('statechange', sync)
    loudEl.addEventListener('playing', sync)
    loudEl.addEventListener('pause', sync)
    return () => {
      ctx.removeEventListener('statechange', sync)
      loudEl.removeEventListener('playing', sync)
      loudEl.removeEventListener('pause', sync)
      el.muted = false
      loudEl.srcObject = null
      boostRef.current = null
      boost.stop()
      releaseAudio()
    }
    // 크기는 위 effect 가 맞춰요 (여기서 다시 만들면 막대를 끄는 동안 소리가 끊겨요)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [stream, tracks, loud])
  useEffect(() => {
    for (const el of [ref.current, loudRef.current]) {
      if (el?.setSinkId && el.sinkId !== speakerId) el.setSinkId(speakerId).catch((e) => console.warn('[meeting] 소리 장치 바꾸기 실패', e))
    }
  }, [speakerId])
  return (
    <>
      <audio ref={ref} autoPlay />
      <audio ref={loudRef} autoPlay />
    </>
  )
}

function Video({ stream, muted, label, className = 'mt-video', videoRef }) {
  const ref = useRef(null)
  useEffect(() => { if (ref.current) ref.current.srcObject = stream }, [stream])
  const setRef = (el) => {
    ref.current = el
    if (videoRef) videoRef.current = el
  }
  return <video ref={setRef} autoPlay playsInline muted={muted} aria-label={label} className={className} />
}

/** 공유 화면을 팝업(화면 속 화면, 다른 창 위에 뜨는 작은 창)으로 빼요 */
function usePopout(videoRef) {
  const [on, setOn] = useState(false)
  const supported = typeof document !== 'undefined' && !!document.pictureInPictureEnabled
  useEffect(() => {
    const sync = () => setOn(!!document.pictureInPictureElement && document.pictureInPictureElement === videoRef.current)
    document.addEventListener('enterpictureinpicture', sync, true)
    document.addEventListener('leavepictureinpicture', sync, true)
    return () => {
      document.removeEventListener('enterpictureinpicture', sync, true)
      document.removeEventListener('leavepictureinpicture', sync, true)
    }
  }, [videoRef])
  const toggle = () => {
    const v = videoRef.current
    if (!v) return
    if (document.pictureInPictureElement) document.exitPictureInPicture().catch(() => {})
    else v.requestPictureInPicture?.().catch(() => {})
  }
  return { on, toggle, supported }
}

/**
 * 참여자 칸. 화면을 공유 중인 사람 칸은 눌러서 그 화면을 크게 봐요 (디스코드처럼 아래 칸에서 고르기).
 * 지금 크게 보고 있는 화면의 주인 칸은 '보는 중' 으로 표시해요.
 */
function Tile({ user, stream, camStream, muted, camOn, isMe, sharing, recording, conn, small, onPickScreen, viewing, screenPreview, onUnwatch, onFocusCam, camOnStage }) {
  const speaking = useSpeaking(stream, !muted)
  const reconnecting = !isMe && (conn === 'disconnected' || conn === 'failed')
  const showCam = !!(camOn && camStream && camStream.getVideoTracks().some((t) => t.readyState === 'live'))
  const pickable = sharing && !!onPickScreen
  // 같이 보는 중인데 크게 보고 있지 않은 화면은 칸 안에 작게 실시간으로 보여 줘요 (디스코드처럼)
  const showScreen = !!screenPreview && !viewing
  // 카메라 칸 (디스코드처럼): 누르면 크게, 더블클릭은 전체 화면, 마우스를 올리면 팝업·전체 화면 버튼
  const boxRef = useRef(null)
  const videoRef = useRef(null)
  const fullscreen = useFullscreen(boxRef)
  const popout = usePopout(videoRef)
  const camTools = showCam && !showScreen && !camOnStage
  const clickTimer = useRef(null)
  useEffect(() => () => clearTimeout(clickTimer.current), [])
  const clickAction = fullscreen.on ? null : pickable && !viewing ? onPickScreen : camTools ? onFocusCam : null
  const onClick = clickAction ? () => {
    clearTimeout(clickTimer.current)
    clickTimer.current = setTimeout(clickAction, camTools && fullscreen.supported ? 220 : 0)
  } : undefined
  const onDoubleClick = camTools && fullscreen.supported ? () => {
    clearTimeout(clickTimer.current)
    fullscreen.toggle()
  } : undefined
  return (
    <div ref={boxRef} className={`mt-tile ${speaking ? 'speaking' : ''} ${small ? 'small' : ''} ${showCam || showScreen ? 'has-video' : ''} ${pickable ? 'is-pickable' : ''} ${viewing ? 'is-viewing' : ''} ${showScreen ? 'has-screen' : ''} ${camTools && onFocusCam ? 'is-cam-pickable' : ''} ${camOnStage ? 'is-viewing-cam' : ''} ${fullscreen.on ? 'is-full' : ''}`}
      onClick={onClick} onDoubleClick={onDoubleClick}
      title={camTools ? '눌러서 크게 보기 (더블클릭: 전체 화면)' : undefined}>
      {showScreen
        ? <Video stream={screenPreview} muted label={`${isMe ? '내' : `${user.name}님`} 공유 화면 (작게)`} className="mt-tile-video is-screen" />
        : showCam
          ? <Video stream={camStream} muted label={`${user.name}님 카메라`} className={`mt-tile-video ${isMe ? 'is-mirror' : ''}`} videoRef={videoRef} />
          : <Avatar user={user} />}
      {camTools && (
        <div className="mt-tile-tools" onClick={(e) => e.stopPropagation()} onDoubleClick={(e) => e.stopPropagation()}>
          {onFocusCam && !fullscreen.on && (
            <button type="button" className="mt-tile-tool" onClick={onFocusCam} aria-label={`${user.name}님 카메라 크게 보기`} title="크게 보기">
              <Icon name="eye" size={14} />
            </button>
          )}
          {popout.supported && (
            <button type="button" className="mt-tile-tool" onClick={popout.toggle}
              aria-label={popout.on ? '팝업 닫기' : `${user.name}님 카메라 팝업으로 보기`} title={popout.on ? '팝업 닫기' : '작은 창으로 빼서 다른 창 위에 띄워요'}>
              <Icon name="copy" size={14} />
            </button>
          )}
          {fullscreen.supported && (
            <button type="button" className="mt-tile-tool" onClick={fullscreen.toggle}
              aria-label={fullscreen.on ? '전체 화면 끝내기' : `${user.name}님 카메라 전체 화면`} title={fullscreen.on ? '전체 화면 끝내기 (Esc)' : '전체 화면 (더블클릭)'}>
              <Icon name={fullscreen.on ? 'minimize' : 'maximize'} size={14} />
            </button>
          )}
        </div>
      )}
      {camOnStage && <span className="mt-tile-tag"><Icon name="video" size={12} /> 크게 보는 중</span>}
      {showScreen && onUnwatch && (
        <button type="button" className="mt-tile-unwatch" aria-label={`${user.name}님 화면 그만 보기`} title="그만 보기"
          onClick={(e) => { e.stopPropagation(); onUnwatch() }}>
          <Icon name="close" size={13} />
        </button>
      )}
      <span className="mt-tile-name">
        {muted && <Icon name="micOff" size={13} />}
        {user.name}{isMe ? ' (나)' : ''}
      </span>
      {sharing && (pickable ? (
        <button type="button" className="mt-tile-tag" aria-pressed={!!viewing}
          onClick={(e) => { e.stopPropagation(); onPickScreen() }}
          aria-label={viewing ? `${isMe ? '내' : `${user.name}님`} 화면 보는 중` : `${isMe ? '내' : `${user.name}님`} 화면 크게 보기`}>
          <Icon name="screen" size={12} /> {viewing ? '보는 중' : showScreen ? '크게 보기' : isMe ? '내 화면 보기' : '화면 공유 보기'}
        </button>
      ) : <span className="mt-tile-tag"><Icon name="screen" size={12} /> 공유 중</span>)}
      {recording && <span className="mt-tile-rec"><span className="mt-live-dot" aria-hidden="true" />녹음</span>}
      {reconnecting && <span className="mt-tile-tag warn">연결 확인 중…</span>}
    </div>
  )
}

/**
 * 공유 화면 전체 화면 (디스코드처럼): 화면 위에 마우스를 올리면 오른쪽 아래 버튼, 더블클릭으로도 켜고 꺼요.
 * 공유 화면 칸(이름표·공유 중지 막대 포함)만 화면 가득 채우고, Esc 로 빠져나와요.
 */
function useFullscreen(ref) {
  const [on, setOn] = useState(false)
  useEffect(() => {
    const sync = () => setOn(!!ref.current && (document.fullscreenElement ?? document.webkitFullscreenElement) === ref.current)
    document.addEventListener('fullscreenchange', sync)
    document.addEventListener('webkitfullscreenchange', sync)
    return () => {
      document.removeEventListener('fullscreenchange', sync)
      document.removeEventListener('webkitfullscreenchange', sync)
    }
  }, [ref])
  const toggle = () => {
    const el = ref.current
    if (!el) return
    const current = document.fullscreenElement ?? document.webkitFullscreenElement
    if (current === el) {
      ;(document.exitFullscreen ?? document.webkitExitFullscreen)?.call(document)?.catch?.(() => {})
    } else {
      ;(el.requestFullscreen ?? el.webkitRequestFullscreen)?.call(el)?.catch?.(() => {})
    }
  }
  const supported = typeof document !== 'undefined' && !!(document.fullscreenEnabled ?? document.webkitFullscreenEnabled)
  return { on, toggle, supported }
}

/**
 * 공유 화면 한 칸. 전체 화면·팝업은 칸마다 따로예요.
 *   onFocus: 나란히 볼 때 눌러서 이것만 크게   onGrid: 하나만 크게 볼 때 '나란히 보기'로 돌아가기
 *   onUnwatch: 남의 화면 그만 보기   onStop: 내 화면 공유 중지
 */
function ScreenPane({ shot, onFocus, onGrid, onUnwatch, onStop }) {
  const boxRef = useRef(null)
  const videoRef = useRef(null)
  const fullscreen = useFullscreen(boxRef)
  const popout = usePopout(videoRef)
  const name = shot.isMe ? '내' : `${shot.user.name}님의`
  // 한 번 누르기: 나란히일 땐 이것만 크게, 크게 보는 중이면 다시 나란히 (디스코드처럼).
  // 더블클릭(전체 화면)과 안 섞이게 잠깐 기다렸다가 처리해요
  const clickAction = fullscreen.on ? null : (onFocus ?? onGrid)
  const clickTimer = useRef(null)
  useEffect(() => () => clearTimeout(clickTimer.current), [])
  const onClick = clickAction ? () => {
    clearTimeout(clickTimer.current)
    clickTimer.current = setTimeout(clickAction, 220)
  } : undefined
  const onDoubleClick = fullscreen.supported && shot.stream ? () => {
    clearTimeout(clickTimer.current)
    fullscreen.toggle()
  } : undefined
  return (
    <div ref={boxRef} className={`mt-screen ${fullscreen.on ? 'is-full' : ''} ${onFocus ? 'is-pickable' : ''} ${onGrid ? 'is-focused' : ''}`}
      onClick={onClick} onDoubleClick={onDoubleClick}
      title={onFocus ? '눌러서 이 화면만 크게 (더블클릭: 전체 화면)' : onGrid ? '눌러서 다시 나란히 (더블클릭: 전체 화면)' : undefined}>
      {shot.stream
        ? <Video stream={shot.stream} muted label={`${name} 공유 화면`} videoRef={videoRef} />
        : <p className="mt-screen-wait">{shot.user.name}님 화면을 불러오는 중…</p>}
      {shot.isMe && onStop
        ? <SharingBar onStop={onStop} />
        : <span className="mt-screen-tag"><Icon name="screen" size={13} /> {shot.isMe ? '내 화면' : `${shot.user.name}님이 화면을 공유 중`}</span>}
      {onUnwatch && (
        <button type="button" className="mt-screen-close" onClick={(e) => { e.stopPropagation(); onUnwatch() }} onDoubleClick={(e) => e.stopPropagation()}
          aria-label={`${shot.user.name}님 화면 그만 보기`} title="그만 보기 (받기도 멈춰요)">
          <Icon name="close" size={16} />
        </button>
      )}
      {shot.stream && (
        <div className="mt-screen-tools" onClick={(e) => e.stopPropagation()} onDoubleClick={(e) => e.stopPropagation()}>
          {onGrid && (
            <button type="button" className="mt-screen-fs" onClick={onGrid} aria-label="여러 화면 나란히 보기" title="같이 보는 화면을 나란히">
              <Icon name="grid" size={16} /><span>나란히 보기</span>
            </button>
          )}
          {popout.supported && (
            <button type="button" className="mt-screen-fs" onClick={popout.toggle}
              aria-label={popout.on ? '팝업 닫기' : '팝업으로 보기'} title={popout.on ? '팝업 닫기' : '작은 창으로 빼서 다른 창 위에 띄워요'}>
              <Icon name="copy" size={16} /><span>{popout.on ? '팝업 닫기' : '팝업'}</span>
            </button>
          )}
          {fullscreen.supported && (
            <button type="button" className="mt-screen-fs" onClick={fullscreen.toggle}
              aria-label={fullscreen.on ? '전체 화면 끝내기' : '전체 화면으로 보기'} title={fullscreen.on ? '전체 화면 끝내기 (Esc)' : '전체 화면 (더블클릭)'}>
              <Icon name={fullscreen.on ? 'minimize' : 'maximize'} size={16} />
              <span>{fullscreen.on ? '전체 화면 끝내기' : '전체 화면'}</span>
            </button>
          )}
        </div>
      )}
    </div>
  )
}

/**
 * 크게 보는 카메라 (디스코드처럼 누르면 크게): 한 번 누르면 다시 나란히, 더블클릭은 전체 화면, 팝업도 돼요.
 */
function CamPane({ cam, onGrid }) {
  const boxRef = useRef(null)
  const videoRef = useRef(null)
  const fullscreen = useFullscreen(boxRef)
  const popout = usePopout(videoRef)
  const clickTimer = useRef(null)
  useEffect(() => () => clearTimeout(clickTimer.current), [])
  const onClick = fullscreen.on ? undefined : () => {
    clearTimeout(clickTimer.current)
    clickTimer.current = setTimeout(onGrid, 220)
  }
  const onDoubleClick = fullscreen.supported ? () => {
    clearTimeout(clickTimer.current)
    fullscreen.toggle()
  } : undefined
  return (
    <div ref={boxRef} className={`mt-screen is-cam is-focused ${fullscreen.on ? 'is-full' : ''}`}
      onClick={onClick} onDoubleClick={onDoubleClick} title="눌러서 다시 나란히 (더블클릭: 전체 화면)">
      <Video stream={cam.camStream} muted label={`${cam.user.name}님 카메라 (크게)`} videoRef={videoRef}
        className={`mt-video ${cam.isMe ? 'is-mirror' : ''}`} />
      <span className="mt-screen-tag">
        {cam.muted && <Icon name="micOff" size={13} />}
        {cam.user.name}{cam.isMe ? ' (나)' : ''}
      </span>
      <button type="button" className="mt-screen-close" onClick={(e) => { e.stopPropagation(); onGrid() }} onDoubleClick={(e) => e.stopPropagation()}
        aria-label="크게 보기 끝내기" title="크게 보기 끝내기">
        <Icon name="close" size={16} />
      </button>
      <div className="mt-screen-tools" onClick={(e) => e.stopPropagation()} onDoubleClick={(e) => e.stopPropagation()}>
        <button type="button" className="mt-screen-fs" onClick={onGrid} aria-label="모두 나란히 보기" title="모두 나란히">
          <Icon name="grid" size={16} /><span>나란히 보기</span>
        </button>
        {popout.supported && (
          <button type="button" className="mt-screen-fs" onClick={popout.toggle}
            aria-label={popout.on ? '팝업 닫기' : '팝업으로 보기'} title={popout.on ? '팝업 닫기' : '작은 창으로 빼서 다른 창 위에 띄워요'}>
            <Icon name="copy" size={16} /><span>{popout.on ? '팝업 닫기' : '팝업'}</span>
          </button>
        )}
        {fullscreen.supported && (
          <button type="button" className="mt-screen-fs" onClick={fullscreen.toggle}
            aria-label={fullscreen.on ? '전체 화면 끝내기' : '전체 화면으로 보기'} title={fullscreen.on ? '전체 화면 끝내기 (Esc)' : '전체 화면 (더블클릭)'}>
            <Icon name={fullscreen.on ? 'minimize' : 'maximize'} size={16} />
            <span>{fullscreen.on ? '전체 화면 끝내기' : '전체 화면'}</span>
          </button>
        )}
      </div>
    </div>
  )
}

function useElapsed(startedAt) {
  const [now, setNow] = useState(Date.now())
  useEffect(() => { const t = setInterval(() => setNow(Date.now()), 1000); return () => clearInterval(t) }, [])
  if (!startedAt) return '00:00'
  const s = Math.max(0, Math.floor((now - new Date(startedAt).getTime()) / 1000))
  const h = Math.floor(s / 3600)
  const mm = String(Math.floor((s % 3600) / 60)).padStart(2, '0')
  const ss = String(s % 60).padStart(2, '0')
  return h > 0 ? `${h}:${mm}:${ss}` : `${mm}:${ss}`
}

/** 회의 화면: 참여자 타일·화면 공유 무대 + 화면 분할(파일 같이 보기) + 오른쪽 채팅/참여자 + 아래 조작 막대 */
export default function MeetingRoom({ meetingId, teamId, me, isLeader, micOnStart, camOnStart = false, onClose, onMeta }) {
  const [panel, setPanel] = useState('chat') // chat | people | null
  // 채팅 칸을 닫았다 열어도 쓰던 글과 올리는 중인 파일이 남게 여기에 둬요
  const [chatText, setChatText] = useState('')
  const [chatUploads, setChatUploads] = useState([])
  const [splitOpen, setSplitOpen] = useState(false)
  const [splitFile, setSplitFile] = useState(null)
  const [splitRatio, setSplitRatio] = useState(50)
  const [resizing, setResizing] = useState(false)
  const splitAreaRef = useRef(null)
  const [ending, setEnding] = useState(false)
  const [endError, setEndError] = useState('')
  const [endedBy, setEndedBy] = useState(null)
  const dialog = useAsk()
  const [focusId, setFocusId] = useState(null) // 하나만 크게 볼 공유 화면 주인. null 이면 여럿을 나란히
  const [camFocusId, setCamFocusId] = useState(null) // 크게 볼 카메라 주인 (있으면 무대에 그 카메라만)

  const rtc = useMeetingRtc({ meetingId, me, micOnStart, camOnStart, onEnded: (by) => setEndedBy(by ?? {}) })
  const { phase, meeting, peers, screenStream } = rtc
  const speakerId = useSpeakerId(rtc.localAudio)
  const { volumeOf, setVolume } = useVolumes() // 사람마다 소리 크기 (내 화면에서만)
  const openDevices = (e, button) => openDeviceMenu(e, button, { rtc, speakerId })
  const openDevicesRef = useRef(openDevices)
  openDevicesRef.current = openDevices
  const elapsed = useElapsed(meeting?.startedAt)
  const rec = useMeetingRecording({ meetingId, me, joined: phase === 'joined' && !endedBy, stream: rtc.localAudio, micOn: rtc.micOn })
  const [askRecord, setAskRecord] = useState(false)
  const [shareCoach, setShareCoach] = useState(false)
  const { setRecordingFlag } = rtc
  useEffect(() => setRecordingFlag(rec.recordingMine), [rec.recordingMine, setRecordingFlag])
  const canEnd = meeting && (String(meeting.creator?.id) === String(me.id) || isLeader)
  // 녹음은 회의를 주최한(만든) 사람만 켜고 끌 수 있어요 (서버도 똑같이 막아요)
  const isHost = !!meeting && String(meeting.creator?.id) === String(me.id)
  const canRecord = rec.available && isHost

  // 로컬 파일 미리보기용 Object URL 정리
  const splitFileRef = useRef(null)
  splitFileRef.current = splitFile
  const selectSplitFile = (next) => {
    setSplitFile((prev) => {
      if (prev?.source === 'local' && prev.url && prev.url !== next?.url) URL.revokeObjectURL(prev.url)
      return next
    })
  }
  useEffect(() => () => {
    if (splitFileRef.current?.source === 'local' && splitFileRef.current.url) {
      URL.revokeObjectURL(splitFileRef.current.url)
    }
  }, [])

  // 회의실 밖에서 보이는 "참여중" 팝업(MeetingHost)에 제목·시작 시각·마이크/카메라 상태·종료 여부를 알려 줘요
  useEffect(() => {
    if (meeting) onMeta?.({ title: meeting.title, startedAt: meeting.startedAt })
  }, [meeting?.title, meeting?.startedAt]) // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { onMeta?.({ recording: rec.active }) }, [rec.active]) // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => {
    onMeta?.({ micOn: rtc.micOn, canSpeak: rtc.canSpeak, camOn: rtc.camOn, camBusy: rtc.camBusy })
  }, [rtc.micOn, rtc.canSpeak, rtc.camOn, rtc.camBusy]) // eslint-disable-line react-hooks/exhaustive-deps
  // 팝업에 내 카메라 화면을 작게 보여 주고, 화면 공유 중인지도 알려요
  useEffect(() => {
    onMeta?.({ cameraStream: rtc.cameraStream, sharing: !!screenStream })
  }, [rtc.cameraStream, screenStream]) // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { onMeta?.({ deviceError: rtc.deviceError }) }, [rtc.deviceError]) // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => {
    if (endedBy) onMeta?.({ ended: endedBy })
  }, [endedBy]) // eslint-disable-line react-hooks/exhaustive-deps
  // 입장에 실패했어요: "참여중" 표시를 끄고, 회의실 밖이면 세션을 닫게 알려요
  useEffect(() => {
    if (phase === 'error') onMeta?.({ failed: true })
  }, [phase]) // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => {
    setMeetingControls({
      toggleMic: rtc.toggleMic, toggleCam: rtc.toggleCam, openDevices: (e, button) => openDevicesRef.current(e, button),
    })
    return () => setMeetingControls(null)
  }, [rtc.toggleMic, rtc.toggleCam])

  // 화면 공유는 디스코드처럼 '화면 공유 보기'를 눌러야 받아요 (사람이 많아도 안 보는 화면은 전송·디코딩하지 않아요).
  // 여러 명을 같이 볼 수 있고, 그중 하나(focus)를 크게, 나머지는 아래 칸 안에 작게 보여 줘요.
  // 내가 공유 중이면 내 화면(내 컴퓨터 안이라 부담 없음)도 같이 보는 것으로 쳐요.
  const remoteSharers = peers.filter((p) => p.sharing)
  const sharerIds = [...(screenStream ? [String(me.id)] : []), ...remoteSharers.map((p) => String(p.user.id))]
  const watchedIds = new Set(rtc.watchingIds.map(String))
  const live = (st) => (st?.getVideoTracks().length ? st : null)
  const watchedScreens = [
    ...(screenStream ? [{ id: String(me.id), user: me, stream: screenStream, isMe: true }] : []),
    ...remoteSharers.filter((p) => watchedIds.has(String(p.user.id)))
      .map((p) => ({ id: String(p.user.id), user: p.user, stream: live(p.screenStream), isMe: false })),
  ]
  // 무대: 하나만 크게(focus) 고른 게 있으면 그것, 아니면 같이 보는 화면을 전부 나란히 (디스코드처럼)
  const focused = watchedScreens.find((w) => w.id === String(focusId)) ?? null
  const onStage = focused ? [focused] : watchedScreens
  const presenter = onStage[0] ?? null // 무대에 화면이 있는지 (타일을 작게)
  const stageIds = new Set(onStage.map((w) => w.id))
  // 하나만 크게 볼 때, 같이 보는 나머지 화면은 아래 칸 안에 작게
  const previewOf = (userId) => watchedScreens.find((w) => w.id === String(userId) && !stageIds.has(w.id))?.stream ?? null
  // 아래 칸에서 누르기: 아직 안 보던 화면이면 보기 시작(나란히에 더해져요), 이미 보던 거면 그것만 크게
  const pickScreen = (userId) => {
    const id = String(userId)
    const already = watchedScreens.some((w) => w.id === id)
    if (id !== String(me.id)) rtc.watchScreen(userId, true)
    if (already || focused) setFocusId(id)
    setCamFocusId(null)
  }
  const unwatch = (userId) => {
    rtc.watchScreen(userId, false)
    if (String(focusId) === String(userId)) setFocusId(null)
  }

  // 화면 공유 버튼: 웹은 브라우저 선택 창 전에 안내를 한 번 보여 줘요 (데스크톱 앱은 자체 선택 창이 있어요)
  const toggleShare = () => {
    if (screenStream) rtc.stopScreen()
    else if (shouldShowShareCoach()) setShareCoach(true)
    else rtc.startScreen()
  }
  const startShareFromCoach = () => {
    setShareCoach(false)
    rtc.startScreen()
  }

  const toggleSplit = () => {
    setSplitOpen((open) => {
      const next = !open
      if (next && window.innerWidth < 1200) setPanel(null)
      return next
    })
  }

  const onResizeStart = (e) => {
    if (e.button !== 0 && e.pointerType === 'mouse') return
    e.preventDefault()
    e.currentTarget.setPointerCapture(e.pointerId)
    setResizing(true)
  }
  const onResizeMove = (e) => {
    if (!resizing || !splitAreaRef.current) return
    const rect = splitAreaRef.current.getBoundingClientRect()
    if (rect.width <= 0) return
    const pct = ((e.clientX - rect.left) / rect.width) * 100
    setSplitRatio(Math.min(72, Math.max(28, pct)))
  }
  const onResizeEnd = (e) => {
    if (!resizing) return
    try { e.currentTarget.releasePointerCapture(e.pointerId) } catch { /* ignore */ }
    setResizing(false)
  }

  const startRecording = async () => {
    await rec.start()
    setAskRecord(false)
  }
  const stopRecording = async () => {
    const ok = await dialog.confirm({
      title: '녹음을 멈출까요?',
      description: '모든 참여자의 녹음이 멈춰요. 지금까지 녹음한 것은 글로 바뀌어요.',
      confirmText: '녹음 중지',
      danger: true,
    })
    if (ok) rec.stop()
  }

  const endAll = async () => {
    const ok = await dialog.confirm({
      title: '회의를 끝낼까요?',
      description: '모든 참여자가 회의에서 나가게 돼요.',
      confirmText: '모두 끝내기',
      danger: true,
    })
    if (!ok) return
    setEnding(true)
    setEndError('')
    try {
      await post(`/api/meetings/${meetingId}/end`)
    } catch (e) {
      setEndError(e.message)
      setEnding(false)
    }
  }

  if (phase === 'joining') {
    return <div className="mt-room mt-center"><p className="mt-dim">회의에 들어가는 중…</p></div>
  }
  if (phase === 'error') {
    return (
      <div className="mt-room mt-center">
        <p role="alert">{rtc.error}</p>
        <button type="button" className="btn" onClick={onClose}>목록으로</button>
      </div>
    )
  }
  if (endedBy) {
    return (
      <div className="mt-room mt-center">
        <h2>회의가 끝났어요</h2>
        <p className="mt-dim">{endedBy.name ? `${endedBy.name}님이 회의를 끝냈어요.` : '수고하셨어요.'}</p>
        {rec.active && <p className="mt-dim">녹음은 '회의 내역'에서 글로 볼 수 있어요.</p>}
        <button type="button" className="btn btn-primary" onClick={onClose}>회의 목록으로</button>
      </div>
    )
  }

  const everyone = [
    {
      user: me, stream: rtc.localAudio, camStream: rtc.cameraStream,
      muted: !rtc.micOn || !rtc.canSpeak, camOn: rtc.camOn,
      isMe: true, sharing: !!screenStream, recording: rec.recordingMine,
    },
    ...peers.map((p) => ({
      user: p.user, stream: p.audio, camStream: p.camStream,
      muted: p.muted, camOn: p.camOn,
      isMe: false, sharing: p.sharing, recording: rec.active && p.recording, conn: p.conn,
    })),
  ]
  // 크게 보는 카메라: 그 사람이 카메라를 끄거나 나가면 저절로 나란히로 돌아가요
  const camFocused = everyone.find((p) => String(p.user.id) === String(camFocusId)
    && p.camOn && p.camStream?.getVideoTracks().some((t) => t.readyState === 'live')) ?? null

  const effectiveTeamId = meeting?.teamId ?? teamId

  const roomMenu = () => ({
    title: '회의',
    items: [
      { key: 'rm-mic', label: rtc.micOn && rtc.canSpeak ? '마이크 끄기' : '마이크 켜기', icon: rtc.micOn && rtc.canSpeak ? 'micOff' : 'mic', onSelect: rtc.toggleMic },
      { key: 'rm-cam', label: rtc.camOn ? '카메라 끄기' : '카메라 켜기', icon: rtc.camOn ? 'videoOff' : 'video', disabled: rtc.camBusy, onSelect: rtc.toggleCam },
      { key: 'rm-share', label: screenStream ? '화면 공유 중지' : '화면 공유', icon: 'screen', onSelect: toggleShare },
      canRecord && { key: 'rm-rec', label: rec.active ? '녹음 중지' : '녹음 시작', icon: 'record', disabled: rec.busy, onSelect: () => (rec.active ? stopRecording() : setAskRecord(true)) },
      { divider: true },
      { key: 'rm-chat', label: panel === 'chat' ? '회의 채팅 닫기' : '회의 채팅 열기', icon: 'chat', onSelect: () => setPanel(panel === 'chat' ? null : 'chat') },
      { key: 'rm-people', label: panel === 'people' ? '참여자 목록 닫기' : '참여자 목록 열기', icon: 'users', onSelect: () => setPanel(panel === 'people' ? null : 'people') },
      { key: 'rm-split', label: splitOpen ? '화면 분할 닫기' : '파일 같이 보기', icon: 'split', onSelect: toggleSplit },
      focused && watchedScreens.length > 1 && { key: 'rm-grid', label: '공유 화면 나란히 보기', icon: 'grid', onSelect: () => setFocusId(null) },
      { divider: true },
      { key: 'rm-leave', label: '회의에서 나가기', icon: 'leave', onSelect: onClose },
      canEnd && { key: 'rm-end', label: '모두 끝내기', icon: 'close', danger: true, disabled: ending, onSelect: endAll },
    ],
  })

  return (
    <div className="mt-room" ref={menuScope(roomMenu)}>
      <header className="mt-top">
        <div className="mt-top-title">
          <span className="mt-live"><span className="mt-live-dot" />LIVE</span>
          <h1>{meeting?.title}</h1>
        </div>
        <span className="mt-top-meta">{elapsed} · {everyone.length}명 참여 중</span>
      </header>

      <RecordingBar rec={rec} canSpeak={rtc.canSpeak} onStop={isHost ? stopRecording : undefined} />
      {rec.notice && <div className="mt-notice" role="status">{rec.notice}</div>}
      {rtc.micError && <div className="mt-notice" role="status">{rtc.micError}</div>}
      {rtc.camError && <div className="mt-notice" role="alert">{rtc.camError}</div>}
      {rtc.deviceError && <div className="mt-notice" role="alert">{rtc.deviceError}</div>}

      <div className="mt-body">
        <div ref={splitAreaRef} className={`mt-split-area ${splitOpen ? 'is-split' : ''} ${resizing ? 'is-resizing' : ''}`}
          style={splitOpen ? { '--mt-split': `${splitRatio}%` } : undefined}>
          <section className={`mt-stage ${presenter || camFocused ? 'presenting' : ''}`} aria-label="참여자">
            {camFocused && <CamPane cam={camFocused} onGrid={() => setCamFocusId(null)} />}
            {!camFocused && onStage.length > 0 && (
              <div className={`mt-screens n${Math.min(onStage.length, 4)}`}>
                {onStage.map((w) => (
                  <ScreenPane key={w.id} shot={w}
                    onFocus={!focused && onStage.length > 1 ? () => setFocusId(w.id) : undefined}
                    onGrid={focused && watchedScreens.length > 1 ? () => setFocusId(null) : undefined}
                    onUnwatch={w.isMe ? undefined : () => unwatch(w.id)}
                    onStop={w.isMe ? rtc.stopScreen : undefined} />
                ))}
              </div>
            )}
            <div className={`mt-grid n${Math.min(everyone.length, 6)}`}>
              {everyone.map((p) => (
                <Tile key={p.user.id} {...p} small={!!presenter || !!camFocused || splitOpen}
                  viewing={!camFocused && stageIds.has(String(p.user.id))}
                  screenPreview={camFocused ? watchedScreens.find((w) => w.id === String(p.user.id))?.stream ?? null : previewOf(p.user.id)}
                  camOnStage={camFocused?.user.id === p.user.id}
                  onFocusCam={() => setCamFocusId(String(p.user.id))}
                  onUnwatch={p.isMe ? undefined : () => unwatch(p.user.id)}
                  onPickScreen={sharerIds.includes(String(p.user.id)) ? () => pickScreen(p.user.id) : undefined} />
              ))}
            </div>
          </section>

          {splitOpen && (
            <>
              <div
                className="mt-resizer"
                role="separator"
                aria-orientation="vertical"
                aria-label="화면 분할 크기 조절"
                aria-valuemin={28}
                aria-valuemax={72}
                aria-valuenow={Math.round(splitRatio)}
                tabIndex={0}
                onPointerDown={onResizeStart}
                onPointerMove={onResizeMove}
                onPointerUp={onResizeEnd}
                onPointerCancel={onResizeEnd}
                onLostPointerCapture={() => setResizing(false)}
                onDoubleClick={() => setSplitRatio(50)}
                onKeyDown={(e) => {
                  if (e.key === 'ArrowLeft') setSplitRatio((r) => Math.max(28, r - 5))
                  else if (e.key === 'ArrowRight') setSplitRatio((r) => Math.min(72, r + 5))
                  else if (e.key === 'Home') setSplitRatio(50)
                }}
              />
              <MeetingFilePane
                teamId={effectiveTeamId}
                selected={splitFile}
                onSelect={selectSplitFile}
                onClose={() => setSplitOpen(false)}
              />
            </>
          )}
        </div>

        {panel && (
          <aside className="mt-side" aria-label={panel === 'chat' ? '회의 채팅' : '참여자'}>
            <div className="mt-side-head">
              <b>{panel === 'chat' ? '회의 채팅' : `참여자 ${everyone.length}`}</b>
              <button type="button" className="icon-btn mt-icon-dark" aria-label="패널 닫기" onClick={() => setPanel(null)}><Icon name="close" /></button>
            </div>
            {panel === 'chat' && <MeetingChat roomId={meeting?.roomId} meId={me.id} teamId={effectiveTeamId}
              text={chatText} setText={setChatText} uploads={chatUploads} setUploads={setChatUploads} />}
            {panel === 'people' && (
              <ul className="mt-people">
                {everyone.map((p) => (
                  <li key={p.user.id} data-user-name={p.isMe ? undefined : p.user.name} data-user-id={p.isMe ? undefined : p.user.id}>
                    <Avatar user={p.user} size="sm" />
                    <span className="mt-people-name">{p.user.name}{p.isMe ? ' (나)' : ''}</span>
                    {p.sharing && <Icon name="screen" size={15} />}
                    <Icon name={p.camOn ? 'video' : 'videoOff'} size={15} />
                    <Icon name={p.muted ? 'micOff' : 'mic'} size={15} />
                    {!p.isMe && (
                      <label className="mt-people-vol">
                        <span>소리</span>
                        <input type="range" min="0" max={MAX_VOLUME} step="5" value={volumeOf(p.user.id)}
                          style={{ '--fill': volumeOf(p.user.id) / MAX_VOLUME }}
                          title="가운데 눈금이 원래 크기(100%)예요. 200%까지 키울 수 있어요"
                          onChange={(e) => setVolume(p.user.id, Number(e.target.value))}
                          aria-label={`${p.user.name}님 소리 크기 (내 화면에서만)`} />
                        <span className="num">{volumeOf(p.user.id)}%</span>
                      </label>
                    )}
                  </li>
                ))}
              </ul>
            )}
          </aside>
        )}
      </div>

      {rtc.screenError && <div className="mt-notice" role="alert">{rtc.screenError}</div>}
      {endError && <div className="mt-notice" role="alert">{endError}</div>}

      <MeetingToolbar
        panel={panel} setPanel={setPanel} peopleCount={everyone.length}
        micOn={rtc.micOn} canSpeak={rtc.canSpeak} onToggleMic={rtc.toggleMic}
        camOn={rtc.camOn} camBusy={rtc.camBusy} onToggleCam={rtc.toggleCam}
        onPickDevice={openDevices}
        splitOpen={splitOpen} onToggleSplit={toggleSplit}
        sharing={!!screenStream} onToggleShare={toggleShare}
        recording={rec.active} recordBusy={rec.busy}
        onToggleRecord={canRecord ? (rec.active ? stopRecording : () => setAskRecord(true)) : undefined}
        canEnd={canEnd} ending={ending} onEndAll={endAll} onLeave={onClose}
        meetingLink={`${window.location.origin}/teams/${effectiveTeamId}/meeting?meeting=${meetingId}`}
      />

      {peers.map((p) => <RemoteAudio key={p.user.id} stream={p.audio} speakerId={speakerId} volume={volumeOf(p.user.id)} />)}
      <RecordingConsent rec={rec} canSpeak={rtc.canSpeak} />
      {shareCoach && !screenStream && <ShareCoach onClose={() => setShareCoach(false)} onStart={startShareFromCoach} />}
      {askRecord && canRecord && !rec.active && (
        <RecordingStart canSpeak={rtc.canSpeak} busy={rec.busy} onClose={() => setAskRecord(false)} onStart={startRecording} />
      )}
      {dialog.node}
    </div>
  )
}

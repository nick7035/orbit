import { useCallback, useEffect, useReducer, useRef, useState } from 'react'
import { authHeaders, get, post } from '../../api.js'
import { getLoginUser } from '../../auth.js'
import { onStatus, publish, subscribe } from '../../realtime.js'
import { deviceIdOf, openDevice, saveDevice, savedDevice } from './meetingDevices.js'

/**
 * 회의 연결 (WebRTC 메시 방식: 참여자끼리 1:1 로 직접 연결해요).
 * - 소리·화면은 서버를 거치지 않고, 서버는 연결 정보(offer/answer/candidate)만 전달해요 (POST /api/meetings/{id}/signal)
 * - 연결 정보는 웹소켓 /user/queue/meetings 로 와요
 * - "완벽한 협상(perfect negotiation)" 방식이라 화면 공유를 켜고 꺼도 연결이 꼬이지 않아요
 *
 * 사람이 많으면(대략 6명 이상) 각자 올리는 데이터가 늘어 느려져요. 팀플 규모에 맞춘 선택이에요.
 */
const ICE_SERVERS = [{ urls: 'stun:stun.l.google.com:19302' }]

// StrictMode 에서 효과가 두 번 실행돼도 "나가기 → 다시 들어가기" 순서가 지켜지게 해요
let lastLeave = Promise.resolve()

/**
 * 회의에서 나가요. seat: 입장할 때 적어 둔 { userId, auth, participationId }.
 * 참여 번호를 같이 보내서, 다른 탭으로 다시 들어간 참여는 닫지 않아요. 그사이 다른 계정으로 바뀌었으면 들어올 때의 출입증으로 나가요
 */
function leaveQuietly(meetingId, seat) {
  const auth = String(getLoginUser()?.id) === String(seat.userId) ? authHeaders() : seat.auth
  // 탭을 닫는 중에도 요청이 나가도록 keepalive
  return fetch(`/api/meetings/${meetingId}/leave${seat.participationId ? `?participationId=${seat.participationId}` : ''}`, {
    method: 'POST', keepalive: true, headers: { 'Content-Type': 'application/json', ...auth }, body: '{}',
  }).catch(() => {})
}

/** 들어온 원격 비디오 트랙을 카메라(camStream)와 화면 공유(screenStream)로 나눠요 */
function syncRemoteVideo(st) {
  for (const [track] of st.videoTracks) {
    if (track.readyState === 'ended') st.videoTracks.delete(track)
  }
  const entries = [...st.videoTracks.entries()]
  // 같은 stream 의 트랙이 여럿이면(화면 보기를 껐다 켜서 새로 붙은 경우) 지금 흐르는(muted 아닌) 것, 없으면 가장 최근 것
  const byStream = (sid) => {
    const list = entries.filter(([, s]) => s === sid)
    return (list.find(([t]) => !t.muted) ?? list[list.length - 1])?.[0] ?? null
  }
  let camTrack = st.camStreamId ? byStream(st.camStreamId) : null
  let screenTrack = st.screenStreamId ? byStream(st.screenStreamId) : null

  // 단일 비디오 트랙 폴백 (streamId 를 보내지 않는 구버전 클라이언트일 때만)
  if (!st.camStreamId && st.camOn && !st.sharing && entries.length === 1 && entries[0][0] !== screenTrack && !entries[0][0].muted) {
    camTrack = entries[0][0]
  }
  if (!st.screenStreamId && st.sharing && !st.camOn && entries.length === 1 && entries[0][0] !== camTrack && !entries[0][0].muted) {
    screenTrack = entries[0][0]
  }

  const curCam = st.camStream?.getVideoTracks()[0] ?? null
  if (st.camOn && camTrack) {
    if (curCam !== camTrack) st.camStream = new MediaStream([camTrack])
  } else {
    st.camStream = null
  }

  const curScreen = st.screenStream?.getVideoTracks()[0] ?? null
  if (st.sharing && screenTrack) {
    if (curScreen !== screenTrack) st.screenStream = new MediaStream([screenTrack])
  } else {
    st.screenStream = null
  }
}

export default function useMeetingRtc({ meetingId, me, micOnStart = true, camOnStart = false, onEnded }) {
  const [, bump] = useReducer((n) => n + 1, 0)
  const [phase, setPhase] = useState('joining') // joining | joined | error
  const [error, setError] = useState('')
  const [meeting, setMeeting] = useState(null)
  const [micError, setMicError] = useState('')
  const [micOn, setMicOn] = useState(micOnStart)
  const [cameraStream, setCameraStream] = useState(null)
  const [camBusy, setCamBusy] = useState(false)
  const [camError, setCamError] = useState('')
  const [screenStream, setScreenStream] = useState(null)
  const [screenError, setScreenError] = useState('')
  const [deviceError, setDeviceError] = useState('') // 장치를 바꾸다 생긴 문제

  const peers = useRef(new Map())        // userId → { user, pc, polite, audio, videoTracks, camStream, screenStream, ... }
  const localAudio = useRef(null)        // MediaStream (마이크)
  const cameraRef = useRef(null)         // MediaStream (내 카메라)
  const camSentRef = useRef(null)        // 상대에게 알린 카메라 스트림. 켠 채로 카메라를 바꿔도 이 id 는 그대로예요
  const screenRef = useRef(null)         // MediaStream (내 화면 공유)
  // 디스코드처럼 '화면 공유 보기'를 누른 사람에게만 내 화면을 보내요 (안 보는 사람 몫의 전송·디코딩을 아껴요)
  const watchRef = useRef(new Set())     // 내가 보고 있는 공유 화면 주인 id 들 (여러 명을 같이 볼 수 있어요)
  const micRef = useRef(micOnStart)
  const micBusyRef = useRef(false)
  const camBusyRef = useRef(false)
  const recordingRef = useRef(false)     // 내 목소리를 녹음 중인지 (다른 참여자에게 보여 줘요)
  const sessionRef = useRef(null)        // 지금 입장 한 번: { closed, off }
  const endedRef = useRef(onEnded)
  endedRef.current = onEnded

  const sendSignal = useCallback((st, kind, data) => {
    // 순서가 뒤바뀌면 연결이 꼬여서, 사람마다 한 줄로 보내요.
    // 잠깐 끊겨 못 보내면 두 번까지 다시 보내요 (Offer·Answer 하나를 잃으면 그 사람과 영영 안 이어져요)
    const send = async (left) => {
      try {
        await post(`/api/meetings/${meetingId}/signal`, { toUserId: st.user.id, kind, data })
      } catch (e) {
        const permanent = e?.status >= 400 && e.status < 500 && e.status !== 408 && e.status !== 429
        if (left > 0 && !permanent) {
          await new Promise((r) => setTimeout(r, 700))
          return send(left - 1)
        }
        console.warn('[meeting] 신호를 보내지 못했어요', kind, e?.message)
      }
    }
    st.sendChain = st.sendChain.then(() => send(2))
  }, [meetingId])

  const sendState = useCallback((st) => {
    sendSignal(st, 'state', {
      muted: !micRef.current,
      camOn: !!cameraRef.current,
      sharing: !!screenRef.current,
      recording: recordingRef.current,
      camStreamId: cameraRef.current ? camSentRef.current.id : null,
      screenStreamId: screenRef.current?.id ?? null,
      watching: [...watchRef.current], // 이 사람들 화면만 보내 달라는 뜻
    })
  }, [sendSignal])

  /** 이 사람에게 내 화면을 보낼지 맞춰요: 내가 공유 중이고 그 사람이 '보기'를 눌렀을 때만 */
  const syncScreenSender = useCallback((st) => {
    const want = !!screenRef.current && st.wantsScreen
    if (want && !st.screenSender) {
      screenRef.current.getVideoTracks().forEach((t) => { st.screenSender = st.pc.addTrack(t, screenRef.current) })
    } else if (!want && st.screenSender) {
      try { st.pc.removeTrack(st.screenSender) } catch { /* 이미 닫힘 */ }
      st.screenSender = null
    }
  }, [])

  const createPeer = useCallback((user) => {
    if (peers.current.has(user.id)) return peers.current.get(user.id)
    const pc = new RTCPeerConnection({ iceServers: ICE_SERVERS })
    const st = {
      user, pc, polite: Number(me.id) < Number(user.id), makingOffer: false, ignoreOffer: false,
      audio: new MediaStream(), videoTracks: new Map(), camStream: null, screenStream: null,
      muted: false, camOn: false, sharing: false, recording: false,
      camStreamId: null, screenStreamId: null, conn: 'connecting',
      pending: [], sendChain: Promise.resolve(), recvChain: Promise.resolve(),
      audioSender: null, camSender: null, screenSender: null,
      wantsScreen: false, // 이 사람이 내 화면 보기를 눌렀는지
    }
    peers.current.set(user.id, st)

    localAudio.current?.getTracks().forEach((t) => { st.audioSender = pc.addTrack(t, localAudio.current) })
    if (cameraRef.current) {
      cameraRef.current.getVideoTracks().forEach((t) => { st.camSender = pc.addTrack(t, camSentRef.current) })
    }
    // 화면 공유는 상대가 '보기'를 눌러야(state.watching) 붙여요 → syncScreenSender

    pc.onicecandidate = (e) => { if (e.candidate) sendSignal(st, 'candidate', e.candidate.toJSON()) }
    pc.ontrack = (e) => {
      const { track } = e
      if (track.kind === 'audio') {
        if (!st.audio.getTracks().includes(track)) st.audio.addTrack(track)
      } else {
        // 화면이 멈춰 있으면 브라우저가 잠깐 mute 를 보낼 수 있어서, 끝났을 때(ended)만 빼요.
        // unmute(다시 켬)에는 새 MediaStream 객체로 바꿔 <video> 가 즉시 다시 붙게 해요.
        const sid = e.streams?.[0]?.id ?? track.id
        st.videoTracks.set(track, sid)
        track.onended = () => {
          st.videoTracks.delete(track)
          syncRemoteVideo(st)
          bump()
        }
        track.onunmute = () => {
          if (st.camStream?.getVideoTracks()[0] === track) st.camStream = new MediaStream([track])
          if (st.screenStream?.getVideoTracks()[0] === track) st.screenStream = new MediaStream([track])
          syncRemoteVideo(st)
          bump()
        }
        syncRemoteVideo(st)
      }
      bump()
    }
    pc.onconnectionstatechange = () => {
      st.conn = pc.connectionState
      if (st.conn === 'connected') st.restarted = false
      else if (st.conn === 'failed' && !st.restarted) {
        st.restarted = true
        pc.restartIce() // onnegotiationneeded 로 이어져요
      }
      bump()
    }
    pc.onnegotiationneeded = async () => {
      try {
        st.makingOffer = true
        await pc.setLocalDescription()
        sendSignal(st, 'description', pc.localDescription.toJSON())
      } catch (e) {
        console.warn('[meeting] offer 실패', e)
      } finally {
        st.makingOffer = false
      }
    }
    sendState(st)
    bump()
    return st
  }, [me.id, sendSignal, sendState])

  const closePeer = useCallback((userId) => {
    const st = peers.current.get(userId)
    if (!st) return
    st.pc.onicecandidate = st.pc.ontrack = st.pc.onnegotiationneeded = st.pc.onconnectionstatechange = null
    st.videoTracks.forEach((_, t) => { t.onended = t.onmute = t.onunmute = null })
    st.videoTracks.clear()
    st.pc.close()
    peers.current.delete(userId)
    watchRef.current.delete(String(userId))
    bump()
  }, [])

  /**
   * 웹소켓이 끊긴 사이 사라졌을지 모르는 연결 정보를 다시 보내요.
   * - 상태(공유 중·카메라 켬 등): 놓치면 상대가 내 공유 화면을 숨겨요
   * - 답을 기다리던 offer: 그 안에 후보 주소도 들어 있어요. 안 보내면 양쪽이 영영 기다려요
   * - 협상은 끝났는데 아직 안 붙었으면 ICE 를 다시 시작해요
   */
  const refreshPeer = useCallback((st) => {
    sendState(st)
    const { pc } = st
    if (pc.signalingState === 'have-local-offer' && pc.localDescription) {
      sendSignal(st, 'description', pc.localDescription.toJSON())
    } else if (pc.signalingState === 'stable' && pc.connectionState !== 'connected' && pc.remoteDescription) {
      pc.restartIce()
    }
  }, [sendSignal, sendState])

  const handleSignal = useCallback((from, kind, data) => {
    const st = peers.current.get(from.id) ?? createPeer(from)
    // 받은 순서대로 하나씩 처리해요
    st.recvChain = st.recvChain.then(async () => {
      const { pc } = st
      try {
        if (kind === 'description') {
          const collision = data.type === 'offer' && (st.makingOffer || pc.signalingState !== 'stable')
          st.ignoreOffer = !st.polite && collision
          if (st.ignoreOffer) return
          await pc.setRemoteDescription(data)
          for (const c of st.pending.splice(0)) await pc.addIceCandidate(c).catch(() => {})
          if (data.type === 'offer') {
            await pc.setLocalDescription()
            sendSignal(st, 'description', pc.localDescription.toJSON())
          }
        } else if (kind === 'candidate') {
          if (!pc.remoteDescription) st.pending.push(data)
          else await pc.addIceCandidate(data).catch((e) => { if (!st.ignoreOffer) console.warn(e) })
        } else if (kind === 'state') {
          st.muted = !!data.muted
          st.camOn = !!data.camOn
          st.sharing = !!data.sharing
          st.recording = !!data.recording
          st.camStreamId = data.camStreamId ?? null
          st.screenStreamId = data.screenStreamId ?? null
          const w = data.watching
          st.wantsScreen = Array.isArray(w) ? w.map(String).includes(String(me.id)) : w != null && String(w) === String(me.id)
          syncScreenSender(st)
          // 보고 있던 사람이 공유를 끄면 '보기'도 풀어요
          if (!st.sharing && watchRef.current.delete(String(st.user.id))) {
            peers.current.forEach(sendState)
          }
          syncRemoteVideo(st)
          bump()
        } else if (kind === 'resync') {
          // 상대가 다시 연결됐어요. 그 사이 내가 보낸 것을 못 받았을 수 있어요
          refreshPeer(st)
        }
      } catch (e) {
        console.warn('[meeting] 연결 정보 처리 실패', kind, e)
      }
    })
  }, [createPeer, sendSignal, sendState, refreshPeer, syncScreenSender, me.id])

  // ---------------------------------------------------------- 마이크 넣기·바꾸기
  /** 이 마이크를 써요. 이미 쓰던 마이크가 있으면 연결은 그대로 두고 소리만 바꿔요 (꺼 둔 상태도 그대로) */
  const adoptMic = useCallback((stream) => {
    const old = localAudio.current
    const [track] = stream.getAudioTracks()
    track.enabled = micRef.current
    localAudio.current = stream // 새 객체라서 녹음도 새 마이크로 이어져요
    peers.current.forEach((st) => {
      if (st.audioSender) st.audioSender.replaceTrack(track).catch((e) => console.warn('[meeting] 마이크 바꾸기 실패', e))
      else st.audioSender = st.pc.addTrack(track, stream)
    })
    old?.getTracks().forEach((t) => t.stop())
    // 헤드셋을 뽑으면 기본 마이크로 이어 가요
    track.addEventListener('ended', async () => {
      const session = sessionRef.current
      const gone = () => localAudio.current !== stream || session !== sessionRef.current || session.closed
      if (gone()) return
      try {
        const next = await openDevice('mic', '')
        if (gone()) { next.getTracks().forEach((t) => t.stop()); return }
        adoptMic(next)
        setDeviceError('쓰던 마이크의 연결이 끊겨서 기본 마이크로 바꿨어요.')
      } catch {
        if (gone()) return
        // 쓸 마이크가 없어요: 말하고 있는 것처럼 보이지 않게 끄고, 마이크 버튼을 누르면 다시 찾게 해요
        localAudio.current = null
        micRef.current = false
        setMicOn(false)
        setDeviceError('마이크 연결이 끊겼어요. 마이크를 다시 연결하고 마이크 버튼을 눌러 주세요.')
        peers.current.forEach(sendState)
      }
    })
    bump()
  }, [sendState])

  // ---------------------------------------------------------- 입장·퇴장
  /** 구독·피어 연결·마이크·카메라·화면을 모두 정리해요. 회의가 끝났을 때와 화면을 떠날 때 써요 (두 번 불러도 괜찮아요) */
  const shutdown = useCallback(() => {
    const session = sessionRef.current
    if (!session || session.closed) return
    session.closed = true
    // 입장한 뒤라면 서버에 회의 화면을 닫았다고 알려요
    if (session.here) publish(session.here, { here: false })
    session.off()
    ;[...peers.current.keys()].forEach(closePeer)
    localAudio.current?.getTracks().forEach((t) => t.stop())
    cameraRef.current?.getTracks().forEach((t) => t.stop())
    screenRef.current?.getTracks().forEach((t) => t.stop())
    localAudio.current = null
    cameraRef.current = null
    screenRef.current = null
    setCameraStream(null)
    setScreenStream(null)
  }, [closePeer])

  useEffect(() => {
    const session = { closed: false, off: () => {} }
    sessionRef.current = session
    let cancelled = false
    let joining = null // 입장 요청 (보냈으면)
    let joined = false
    let left = false
    const seat = { userId: me.id, auth: authHeaders(), participationId: null }

    /** 나가기 요청은 한 번만 */
    const sendLeave = () => {
      if (!joined || left) return null
      left = true
      return leaveQuietly(meetingId, seat)
    }
    // 탭을 닫거나 새로고침하면 cleanup 이 안 돌아서 여기서 알려요
    const onPageHide = () => { sendLeave() }

    const ended = (by) => {
      shutdown()
      endedRef.current?.(by)
    }

    const others = (m) => m.participants.filter((u) => String(u.id) !== String(me.id))

    /** 웹소켓이 다시 붙었어요: 끊긴 사이에 바뀐 참여자를 맞춰요 */
    const resync = async () => {
      try {
        let m = await get(`/api/meetings/${meetingId}`)
        if (cancelled || session.closed) return
        if (m.endedAt) { ended(); return }
        if (!m.participants.some((u) => String(u.id) === String(me.id))) {
          // 끊긴 사이에 서버가 나를 내보냈어요: 연결을 모두 새로 맺고 다시 들어가요
          ;[...peers.current.keys()].forEach(closePeer)
          m = await post(`/api/meetings/${meetingId}/join`)
          seat.participationId = m.participationId
          if (cancelled || session.closed) return
        }
        setMeeting(m)
        const ids = new Set(others(m).map((u) => String(u.id)))
        ;[...peers.current.keys()].filter((id) => !ids.has(String(id))).forEach(closePeer)
        const existing = new Set(peers.current.keys())
        others(m).forEach(createPeer)
        // 끊긴 사이에 오간 연결 정보는 사라졌을 수 있어요. 이미 있던 연결은 양쪽 모두 다시 맞춰요
        existing.forEach((id) => {
          const st = peers.current.get(id)
          if (!st) return
          refreshPeer(st)
          sendSignal(st, 'resync', {}) // 상대가 보낸 것을 내가 놓쳤을 수도 있어요
        })
      } catch (e) {
        if (cancelled || session.closed) return
        // 403(이제 팀원이 아님)·404(회의 없음)·409(이미 끝남)는 다시 해도 안 돼요. 끝난 회의로 보고 정리해요
        if (e?.status === 403 || e?.status === 404 || e?.status === 409) {
          ended()
          return
        }
        console.warn('[meeting] 다시 맞추기 실패', e)
      }
    }

    const run = async () => {
      await lastLeave
      try {
        // 1) 마이크 (없거나 거절해도 듣기만 하며 참여할 수 있어요)
        try {
          const stream = await openDevice('mic', savedDevice('mic'))
          if (cancelled) { stream.getTracks().forEach((t) => t.stop()); return }
          adoptMic(stream)
        } catch (e) {
          setMicError(e?.name === 'NotAllowedError'
            ? '마이크 권한이 꺼져 있어요. 주소창의 마이크 설정을 허용하면 말할 수 있어요.'
            : '마이크를 찾지 못했어요. 듣기만 할 수 있어요.')
          micRef.current = false
          setMicOn(false)
        }
        if (cancelled) return

        // 1-2) 입장 전 카메라를 켜기로 고른 경우
        if (camOnStart) {
          try {
            const vStream = await openDevice('cam', savedDevice('cam'))
            if (cancelled) { vStream.getTracks().forEach((t) => t.stop()); return }
            cameraRef.current = vStream
            camSentRef.current = vStream
            setCameraStream(vStream)
          } catch (e) {
            setCamError(e?.name === 'NotAllowedError'
              ? '카메라 권한이 꺼져 있어요. 주소창의 카메라 설정을 허용해 주세요.'
              : '카메라를 찾지 못했어요. 연결 상태를 확인해 주세요.')
          }
        }
        if (cancelled) return

        // 2) 먼저 구독해 두고 입장 (들어오는 순간의 이벤트를 놓치지 않아요)
        const offQueue = subscribe('/user/queue/meetings', (e) => {
          if (String(e.meetingId) !== String(meetingId)) return
          if (e.event === 'PARTICIPANT_JOINED') createPeer(e.user)
          else if (e.event === 'PARTICIPANT_LEFT') closePeer(e.user.id)
          else if (e.event === 'SIGNAL') handleSignal(e.user, e.kind, e.data)
          else if (e.event === 'MEETING_ENDED') ended(e.user)
          else if (e.event === 'MEETING_CHANGED') {
            // 참여자 목록(이름 표시용)을 새로 받아요
            get(`/api/meetings/${meetingId}`).then((m) => !cancelled && setMeeting(m)).catch((e) => {
              // 팀에서 빠졌어요. 다른 참여자와는 이미 끊겼으니 마이크·카메라를 끄고 화면도 끝내요
              if (!cancelled && joined && !session.closed && (e?.status === 403 || e?.status === 404)) ended()
            })
          }
        })
        let offStatus = () => {}
        session.off = () => { offQueue(); offStatus() }
        joining = post(`/api/meetings/${meetingId}/join`)
        const m = await joining
        seat.participationId = m.participationId
        joined = true
        if (cancelled) return // 나가기는 cleanup 이 입장 요청 뒤에 이어서 보내요
        if (!session.closed) {
          setMeeting(m)
          others(m).forEach(createPeer)
          window.addEventListener('pagehide', onPageHide)
          session.here = `/app/meetings/${meetingId}/here`
          let dropped = false
          // 처음부터 연결 중(connecting)이었다가 붙어도 그사이 놓친 신호가 있을 수 있어 다시 맞춰요
          offStatus = onStatus((s) => {
            // 회의 화면이 열려 있다고 연결될 때마다 알려요 (걸자마자 지금 상태로도 불려요)
            if (s === 'connected') publish(session.here, { here: true })
            // 처음 'connecting' 이나 끊김을 거쳐 다시 붙으면 놓친 신호를 다시 맞춰요
            if (s !== 'connected') dropped = true
            else if (dropped) { dropped = false; resync() }
          })
        }
        setPhase('joined') // 들어오는 사이에 끝났어도 "끝났어요" 화면이 보이게
      } catch (e) {
        if (cancelled) return
        // 못 들어갔으면 켜 둔 마이크·카메라와 구독을 바로 정리해요 (오류 화면에 머무는 동안 장치가 켜져 있지 않게)
        shutdown()
        setError(e.message || '회의에 들어가지 못했어요.')
        setPhase('error')
      }
    }
    run()

    return () => {
      cancelled = true
      window.removeEventListener('pagehide', onPageHide)
      // 다음 입장은 이 나가기가 끝난 뒤에. 입장 요청이 아직 가는 중이면 그 뒤에 이어서 나가요
      if (joined) lastLeave = sendLeave() ?? lastLeave
      else if (joining) lastLeave = joining.then((m) => leaveQuietly(meetingId, { ...seat, participationId: m.participationId }), () => {})
      shutdown()
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [meetingId])

  // ---------------------------------------------------------- 조작
  const broadcastState = useCallback(() => peers.current.forEach(sendState), [sendState])

  /** 내 목소리를 녹음 중인지 다른 참여자에게 알려요 */
  const setRecordingFlag = useCallback((on) => {
    if (recordingRef.current === on) return
    recordingRef.current = on
    broadcastState()
  }, [broadcastState])

  const toggleMic = useCallback(async () => {
    if (localAudio.current) {
      const next = !micRef.current
      micRef.current = next
      localAudio.current.getAudioTracks().forEach((t) => { t.enabled = next })
      setMicOn(next)
      broadcastState()
      return
    }
    if (micBusyRef.current) return
    const session = sessionRef.current
    if (!session || session.closed) return
    micBusyRef.current = true
    try {
      const stream = await openDevice('mic', savedDevice('mic'))
      if (session !== sessionRef.current || session.closed) {
        stream.getTracks().forEach((t) => t.stop())
        return
      }
      micRef.current = true
      setMicOn(true)
      setMicError('')
      setDeviceError('')
      adoptMic(stream)
      broadcastState()
    } catch (e) {
      setMicError(e?.name === 'NotAllowedError'
        ? '마이크 권한이 꺼져 있어요. 주소창의 마이크 설정을 허용하면 말할 수 있어요.'
        : '마이크를 찾지 못했어요. 듣기만 할 수 있어요.')
    } finally {
      micBusyRef.current = false
    }
  }, [adoptMic, broadcastState])

  const stopCamera = useCallback(() => {
    const stream = cameraRef.current
    if (!stream) return
    peers.current.forEach((st) => {
      if (st.camSender) { try { st.pc.removeTrack(st.camSender) } catch { /* 이미 닫힘 */ } st.camSender = null }
    })
    stream.getTracks().forEach((t) => t.stop())
    cameraRef.current = null
    setCameraStream(null)
    broadcastState()
  }, [broadcastState])

  const toggleCam = useCallback(async () => {
    if (cameraRef.current) {
      stopCamera()
      return
    }
    if (camBusyRef.current) return
    const session = sessionRef.current
    if (!session || session.closed) return
    camBusyRef.current = true
    setCamBusy(true)
    setCamError('')
    try {
      const stream = await openDevice('cam', savedDevice('cam'))
      if (session !== sessionRef.current || session.closed || cameraRef.current) {
        stream.getTracks().forEach((t) => t.stop())
        return
      }
      cameraRef.current = stream
      camSentRef.current = stream
      setCameraStream(stream)
      peers.current.forEach((st) => {
        stream.getVideoTracks().forEach((t) => { st.camSender = st.pc.addTrack(t, stream) })
      })
      broadcastState()
    } catch (e) {
      setCamError(e?.name === 'NotAllowedError'
        ? '카메라 권한이 꺼져 있어요. 주소창의 카메라 설정을 허용해 주세요.'
        : '카메라를 찾지 못했어요. 연결 상태를 확인해 주세요.')
    } finally {
      camBusyRef.current = false
      setCamBusy(false)
    }
  }, [broadcastState, stopCamera])

  // ---------------------------------------------------------- 장치 고르기 (아이콘 우클릭)
  const deviceFailed = useCallback((kind, e) => {
    const name = kind === 'mic' ? '마이크' : '카메라'
    setDeviceError(e?.name === 'NotAllowedError'
      ? `${name} 권한이 꺼져 있어요. 주소창의 ${name} 설정을 허용해 주세요.`
      : `그 ${name}를 켜지 못했어요. 연결돼 있는지, 다른 프로그램이 쓰고 있지 않은지 확인해 주세요.`)
  }, [])

  const pickMic = useCallback(async (id) => {
    const session = sessionRef.current
    if (micBusyRef.current || !session || session.closed) return
    setDeviceError('')
    if (deviceIdOf(localAudio.current) === id) { saveDevice('mic', id); return }
    micBusyRef.current = true
    try {
      const stream = await openDevice('mic', id, { strict: true })
      if (session !== sessionRef.current || session.closed) {
        stream.getTracks().forEach((t) => t.stop())
        return
      }
      saveDevice('mic', id)
      setMicError('')
      adoptMic(stream)
    } catch (e) {
      deviceFailed('mic', e)
    } finally {
      micBusyRef.current = false
    }
  }, [adoptMic, deviceFailed])

  const pickCam = useCallback(async (id) => {
    const session = sessionRef.current
    if (camBusyRef.current || !session || session.closed) return
    setDeviceError('')
    // 꺼져 있으면 켜지 않고 골라만 둬요
    if (!cameraRef.current || deviceIdOf(cameraRef.current) === id) { saveDevice('cam', id); return }
    camBusyRef.current = true
    setCamBusy(true)
    try {
      const stream = await openDevice('cam', id, { strict: true })
      const old = cameraRef.current
      if (session !== sessionRef.current || session.closed || !old) {
        stream.getTracks().forEach((t) => t.stop())
        return
      }
      saveDevice('cam', id)
      cameraRef.current = stream
      setCameraStream(stream)
      const [track] = stream.getVideoTracks()
      peers.current.forEach((st) => {
        st.camSender?.replaceTrack(track).catch((e) => console.warn('[meeting] 카메라 바꾸기 실패', e))
      })
      old.getTracks().forEach((t) => t.stop())
    } catch (e) {
      deviceFailed('cam', e)
    } finally {
      camBusyRef.current = false
      setCamBusy(false)
    }
  }, [deviceFailed])

  const pickSpeaker = useCallback(async (id) => {
    setDeviceError('')
    try {
      await new Audio().setSinkId(id) // 쓸 수 있는 장치인지 먼저 봐요
      saveDevice('speaker', id)
    } catch {
      setDeviceError('그 장치로 소리를 내보내지 못했어요. 연결돼 있는지 확인해 주세요.')
    }
  }, [])

  // 입장 시 켜진 카메라가 장치 분리 등으로 꺼질 때도 정리해요
  useEffect(() => {
    const track = cameraStream?.getVideoTracks()[0]
    if (!track) return undefined
    track.addEventListener('ended', stopCamera)
    return () => track.removeEventListener('ended', stopCamera)
  }, [cameraStream, stopCamera])

  const stopScreen = useCallback(() => {
    const stream = screenRef.current
    if (!stream) return
    peers.current.forEach((st) => {
      if (st.screenSender) { try { st.pc.removeTrack(st.screenSender) } catch { /* 이미 닫힘 */ } st.screenSender = null }
    })
    stream.getTracks().forEach((t) => t.stop())
    screenRef.current = null
    setScreenStream(null)
    broadcastState()
  }, [broadcastState])

  const startScreen = useCallback(async () => {
    if (screenRef.current) return
    const session = sessionRef.current
    setScreenError('')
    try {
      const stream = await navigator.mediaDevices.getDisplayMedia({ video: { frameRate: 15 }, audio: false })
      // 선택 창이 떠 있는 동안 회의를 나갔거나 끝났으면 바로 놓아요
      if (session !== sessionRef.current || !session || session.closed || screenRef.current) {
        stream.getTracks().forEach((t) => t.stop())
        return
      }
      screenRef.current = stream
      setScreenStream(stream)
      stream.getVideoTracks()[0].addEventListener('ended', stopScreen) // 브라우저의 "공유 중지" 버튼
      // 이미 '보기'를 눌러 둔 사람에게만 보내요 (나머지는 누르면 그때)
      peers.current.forEach(syncScreenSender)
      broadcastState()
    } catch (e) {
      if (e?.name !== 'NotAllowedError') setScreenError('화면 공유를 시작하지 못했어요.')
    }
  }, [broadcastState, stopScreen, syncScreenSender])

  /** 공유 화면 보기(on) / 그만 보기(off): 그 사람에게 화면을 보내 달라고(그만 보내라고) 알려요 */
  const watchScreen = useCallback((userId, on = true) => {
    const id = String(userId)
    const set = watchRef.current
    if (on === set.has(id)) return
    if (on) set.add(id)
    else set.delete(id)
    broadcastState()
    bump()
  }, [broadcastState])

  useEffect(() => {
    if (!camError) return undefined
    const t = setTimeout(() => setCamError(''), 6000)
    return () => clearTimeout(t)
  }, [camError])

  useEffect(() => {
    if (!screenError) return undefined
    const t = setTimeout(() => setScreenError(''), 6000)
    return () => clearTimeout(t)
  }, [screenError])

  useEffect(() => {
    if (!deviceError) return undefined
    const t = setTimeout(() => setDeviceError(''), 6000)
    return () => clearTimeout(t)
  }, [deviceError])

  const peerList = [...peers.current.values()].map((st) => ({
    user: st.user, audio: st.audio, camStream: st.camStream, screenStream: st.screenStream,
    muted: st.muted, camOn: st.camOn, sharing: st.sharing, recording: st.recording, conn: st.conn,
  }))

  return {
    phase, error, meeting, setMeeting,
    micError, micOn, canSpeak: !!localAudio.current, localAudio: localAudio.current,
    camOn: !!cameraStream, camBusy, camError, cameraStream,
    screenStream, screenError, peers: peerList, watchingIds: [...watchRef.current],
    toggleMic, toggleCam, startScreen, stopScreen, setRecordingFlag, watchScreen,
    pickMic, pickCam, pickSpeaker, deviceError, deviceFailed,
  }
}

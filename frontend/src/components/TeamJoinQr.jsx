import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import qrcode from 'qrcode-generator'
import { del, get, post } from '../api.js'
import { getLoginUser, useLoginUser } from '../auth.js'
import { loadAvatars, loadTeamAvatars } from '../avatars.js'
import { subscribe } from '../realtime.js'
import Avatar from './Avatar.jsx'
import Modal from './Modal.jsx'
import { readTeamJoinQr, removeTeamJoinQr, saveTeamJoinQr, teamJoinQrEpoch } from './teamJoinQrStore.js'
import './team-join-qr.css'

const POLL_MS = 10000
const inflight = new Map() // 팀 → 만드는 중인 요청. 두 번 만들면 앞의 QR 이 꺼져요

/** 새 QR. 답이 오기 전에 로그아웃했거나 계정을 바꿨으면 저장하지 않고 null */
function createQr(userId, teamId) {
  const epoch = teamJoinQrEpoch()
  const key = `${epoch}:${userId}:${teamId}`
  if (!inflight.has(key)) {
    // 남은 시간은 요청을 보낸 때부터 세요 (답이 늦게 와도 실제보다 길게 보이지 않게).
    // 끝나는 시각은 이 기기의 시계로 정해서 서버와 시계가 달라도 맞아요
    const sentAt = Date.now()
    const promise = post(`/api/teams/${teamId}/join-qr`)
      .then((made) => {
        if (epoch !== teamJoinQrEpoch() || getLoginUser()?.id !== userId) return null
        const qr = { token: made.token, createdAt: made.createdAt, expiresAt: sentAt + made.expiresInSeconds * 1000 }
        saveTeamJoinQr(userId, teamId, qr)
        return qr
      })
      .finally(() => inflight.delete(key))
    inflight.set(key, promise)
  }
  return inflight.get(key)
}

/** 팀 가입 QR 창 (팀장 · 관리자). 여는 순간 QR 을 보여 주고, 그 뒤에 들어온 사람을 알려 줘요 */
export default function TeamJoinQr({ teamId, onClose }) {
  const userId = useLoginUser()?.id
  const [owner] = useState(userId)
  // 열어 둔 사이 계정이 바뀌면 옛 QR 을 보여 주지 않고 닫아요
  const changed = userId !== owner

  useEffect(() => {
    if (changed) onClose()
  }, [changed, onClose])

  return changed ? null : <QrWindow userId={owner} teamId={teamId} onClose={onClose} />
}

function QrWindow({ userId, teamId, onClose }) {
  const [qr, setQr] = useState(() => readTeamJoinQr(userId, teamId))
  const [now, setNow] = useState(Date.now)
  const [busy, setBusy] = useState(false)
  const [off, setOff] = useState(false)
  const [replaced, setReplaced] = useState(false) // 다른 기기나 창에서 끄거나 새로 만들었어요
  const [error, setError] = useState('')
  const [since, setSince] = useState(() => qr?.createdAt ?? null)
  const started = useRef(false)

  const make = useCallback(() => {
    setBusy(true)
    setError('')
    createQr(userId, teamId)
      .then((made) => {
        if (!made) return
        setQr(made)
        setOff(false)
        setReplaced(false)
        setNow(Date.now())
        setSince((first) => first ?? made.createdAt)
      })
      .catch((e) => setError(e.message))
      .finally(() => setBusy(false))
  }, [userId, teamId])

  useEffect(() => {
    if (started.current) return
    started.current = true
    if (!qr) make()
  }, [qr, make])

  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 1000)
    const onVisible = () => setNow(Date.now())
    document.addEventListener('visibilitychange', onVisible)
    return () => {
      clearInterval(timer)
      document.removeEventListener('visibilitychange', onVisible)
    }
  }, [])

  // 서버가 이 QR 은 꺼졌다고 하면 치워요. 그사이 새로 만들었으면 (다른 QR 이면) 그대로 둬요
  const onReplaced = useCallback((made) => {
    setQr((cur) => {
      if (cur?.createdAt !== made) return cur
      removeTeamJoinQr(userId, teamId)
      setReplaced(true)
      return null
    })
  }, [userId, teamId])

  const turnOff = async () => {
    setBusy(true)
    setError('')
    try {
      await del(`/api/teams/${teamId}/join-qr`)
      removeTeamJoinQr(userId, teamId)
      setQr(null)
      setOff(true)
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy(false)
    }
  }

  const left = qr ? Math.max(0, Math.ceil((qr.expiresAt - now) / 1000)) : 0

  return (
    <Modal title="팀 가입 QR" onClose={onClose} width={440}>
      {left > 0 ? (
        <>
          <QrImage text={`${window.location.origin}/join/qr#${qr.token}`} />
          <p className="tjq-time" role="timer">
            {Math.floor(left / 60)}:{String(left % 60).padStart(2, '0')}
          </p>
          <p className="muted small tjq-note">
            휴대폰 카메라로 찍으면 수락 없이 바로 팀원이 돼요. 이 QR 을 본 사람은 누구나 들어올 수 있어요.
          </p>
        </>
      ) : (
        <p className="muted tjq-empty">
          {busy && !qr ? 'QR 을 만드는 중…' : replaced ? '다른 기기나 창에서 끄거나 새로 만들어서 이 QR 은 꺼졌어요' : off ? 'QR 을 껐어요' : qr ? '시간이 끝났어요' : '보여 줄 QR 이 없어요'}
        </p>
      )}
      {error && <p className="error-banner" role="alert">{error}</p>}
      <div className="row center">
        <button type="button" className="btn btn-primary" onClick={make} disabled={busy}>새 QR 만들기</button>
        {left > 0 && (
          <button type="button" className="btn btn-secondary" onClick={turnOff} disabled={busy}>지금 끄기</button>
        )}
      </div>
      {since && <JoinedList teamId={teamId} since={since} made={left > 0 ? qr.createdAt : null} onReplaced={onReplaced} />}
    </Modal>
  )
}

/** 어두운 화면에서도 흰 바탕에 검은 칸이어야 잘 찍혀요. 토큰이 밖으로 나가지 않게 여기서 직접 그려요 */
function QrImage({ text }) {
  const { size, path } = useMemo(() => {
    const code = qrcode(0, 'M')
    code.addData(text)
    code.make()
    const count = code.getModuleCount()
    let d = ''
    for (let row = 0; row < count; row++) {
      for (let col = 0; col < count; col++) {
        if (code.isDark(row, col)) d += `M${col} ${row}h1v1h-1z`
      }
    }
    return { size: count, path: d }
  }, [text])

  return (
    <svg className="tjq-code" viewBox={`-4 -4 ${size + 8} ${size + 8}`} shapeRendering="crispEdges"
      role="img" aria-label="팀 가입 QR 코드">
      <rect x="-4" y="-4" width={size + 8} height={size + 8} fill="#fff" />
      <path d={path} fill="#000" />
    </svg>
  )
}

/** made: 지금 띄워 둔 QR 을 만든 때. 같이 보내면 서버가 그 QR 이 아직 켜져 있는지도 봐 줘요 */
function JoinedList({ teamId, since, made, onReplaced }) {
  const [people, setPeople] = useState([])
  const seen = useRef(new Set())

  useEffect(() => {
    let stopped = false
    let timer = null
    let off = null
    const stop = () => {
      stopped = true
      clearInterval(timer)
      off?.()
    }
    const load = () => {
      if (stopped) return
      get(`/api/teams/${teamId}/join-qr/joined?since=${encodeURIComponent(since)}${made ? `&made=${encodeURIComponent(made)}` : ''}`)
        .then((list) => {
          if (stopped) return
          // 처음 보이는 사람이 있으면 (수가 같아도) 사진을 다시 받아요
          if (list.some((p) => !seen.current.has(p.userId))) {
            // 새로 들어온 사람의 사진을 받아 와요
            loadAvatars({ force: true })
            loadTeamAvatars(teamId, { force: true })
          }
          list.forEach((p) => seen.current.add(p.userId))
          setPeople(list)
        })
        // 권한을 잃었거나 팀이 없어졌으면 그만 물어봐요
        .catch((e) => {
          if (stopped) return
          if (made && e.code === 'JOIN_QR_EXPIRED') onReplaced(made)
          if (e.status === 403 || e.status === 404) stop()
        })
    }
    load()
    // 방해 금지 시간에는 알림이 안 와서, 화면이 보이는 동안 10초마다도 확인해요
    timer = setInterval(() => {
      if (document.visibilityState === 'visible') load()
    }, POLL_MS)
    off = subscribe('/user/queue/notifications', (n) => {
      if (n.type === 'TEAM' && String(n.teamId) === String(teamId)) load()
    })
    return stop
  }, [teamId, since, made, onReplaced])

  return (
    <section aria-live="polite">
      <h3 className="tjq-title">들어온 사람 {people.length > 0 && people.length}</h3>
      {people.length === 0 ? (
        <p className="muted small">아직 없어요.</p>
      ) : (
        <ul className="list">
          {people.map((p) => (
            <li key={p.userId} className="list-row">
              <Avatar user={{ id: p.userId, name: p.name }} size="sm" />
              <span className="grow">{p.name}</span>
              <span className="muted small">
                {new Date(p.joinedAt).toLocaleTimeString('ko-KR', { hour: 'numeric', minute: '2-digit' })}
              </span>
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}

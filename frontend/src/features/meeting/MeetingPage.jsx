import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { del, get, post } from '../../api.js'
import { onStatus, subscribe } from '../../realtime.js'
import { afterReconnect } from '../../reconnect.js'
import { formatFull, formatTime, formatDay } from '../../format.js'
import Avatar from '../../components/Avatar.jsx'
import Icon from '../../components/Icon.jsx'
import { menuScope } from '../../components/AppContextMenu.jsx'
import Modal from '../../components/Modal.jsx'
import { useAsk } from '../../components/AskDialog.jsx'
import { setMeetingSlot, startMeetingSession, useMeetingSession } from './meetingSession.js'
import { canPickSpeaker, saveDevice, useDeviceChoices } from './meetingDevices.js'
import MeetingMinutes from './MeetingMinutes.jsx'
import './meeting.css'

/** 얼굴은 3개까지 (4개면 좁은 회의 내역 줄에서 왼쪽 제목·시간과 겹쳐요) */
const MAX_FACES = 3
/** 서버가 끝난 회의를 한 번에 보내는 개수 (MeetingService.ENDED_PAGE) */
const ENDED_PAGE = 50

function Faces({ people }) {
  if (!people.length) return null
  return (
    <span className="mt-faces" aria-label={`${people.length}명 참여 중`}>
      {people.slice(0, MAX_FACES).map((u) => <Avatar key={u.id} user={u} size="sm" />)}
      {people.length > MAX_FACES && <span className="mt-faces-more">+{people.length - MAX_FACES}</span>}
    </span>
  )
}

function whenText(m) {
  if (m.status === 'ENDED') return `${formatDay(m.startedAt ?? m.scheduledAt)} ${formatTime(m.startedAt ?? m.scheduledAt)} 진행`
  if (m.status === 'LIVE') return `${formatTime(m.startedAt)}부터 진행 중`
  return m.scheduledAt ? `${formatDay(m.scheduledAt)} ${formatTime(m.scheduledAt)} 예정` : '시간 미정'
}

/** 시간 없이 만들고 아무도 안 들어간 회의는 예약이 아니라서 "지우기" 예요 */
const cancelLabel = (m) => (m.scheduledAt ? '예약 취소' : '지우기')

function MeetingRow({ m, onJoin, joinedId, onCancel, cancellingId }) {
  const joined = joinedId === m.id
  const cancelling = cancellingId === m.id
  return (
    <li className={`mt-row ${m.status.toLowerCase()}`} ref={menuScope(() => ({
      title: m.title,
      items: [
        m.status === 'LIVE' && !joined && { key: 'join', label: '참여하기', icon: 'video', onSelect: () => onJoin(m) },
        m.status === 'SCHEDULED' && !joined && { key: 'enter', label: '입장', icon: 'video', onSelect: () => onJoin(m) },
        onCancel && !cancelling && { key: 'cancel', label: cancelLabel(m), icon: 'close', danger: true, onSelect: () => onCancel(m) },
      ],
    }))}>
      <span className="mt-row-icon"><Icon name="video" size={16} /></span>
      <span className="mt-row-main">
        <b className="mt-row-title">{m.title}</b>
        <span className="mt-row-sub">{whenText(m)}{m.creator ? ` · ${m.creator.name}` : ''}</span>
      </span>
      <Faces people={m.participants} />
      {joined && <span className="mt-joined-badge"><span className="mt-pill-dot" aria-hidden="true" />참여중</span>}
      {m.status === 'LIVE' && !joined && <button type="button" className="btn btn-primary" onClick={() => onJoin(m)}>참여하기</button>}
      {m.status === 'SCHEDULED' && !joined && <button type="button" className="btn" onClick={() => onJoin(m)}>입장</button>}
      {onCancel && <button type="button" className="btn btn-ghost mt-cancel-btn" disabled={cancelling} onClick={() => onCancel(m)}>{cancelling ? '지우는 중…' : cancelLabel(m)}</button>}
      {m.status === 'ENDED' && <span className="badge">종료</span>}
    </li>
  )
}

function CreateDialog({ onClose, onCreate }) {
  const [title, setTitle] = useState('')
  const [mode, setMode] = useState('now')
  const [when, setWhen] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const valid = title.trim() && (mode === 'now' || when)

  const lock = useRef(false) // Enter 를 빠르게 두 번 눌러도 회의는 하나만
  const submit = async (e) => {
    e.preventDefault()
    if (!valid || lock.current) return
    let scheduledAt = null
    if (mode === 'later') {
      const at = new Date(when)
      if (Number.isNaN(at.getTime())) {
        setError('예약 날짜와 시간을 다시 확인해 주세요')
        return
      }
      scheduledAt = at.toISOString()
    }
    lock.current = true
    setBusy(true)
    setError('')
    try {
      const made = await onCreate({ title: title.trim(), scheduledAt }, mode === 'now')
      if (made === false) {
        // 다른 회의에서 옮겨 가기를 취소했어요. 회의는 만들지 않았어요
        lock.current = false
        setBusy(false)
      }
    } catch (err) {
      lock.current = false
      setError(err.message)
      setBusy(false)
    }
  }

  return (
    <Modal title="새 회의" onClose={onClose}
      footer={<>
        <button type="button" className="btn" onClick={onClose}>취소</button>
        <button type="submit" form="mt-create" className="btn btn-primary" disabled={!valid || busy}>
          {mode === 'now' ? '지금 시작' : '예약하기'}
        </button>
      </>}>
      <form id="mt-create" onSubmit={submit}>
        <label className="field"><span>회의 제목</span>
          <input className="input" value={title} onChange={(e) => setTitle(e.target.value)} maxLength={100} placeholder="회의 제목" />
        </label>
        <fieldset className="mt-seg">
          <legend className="sr-only">시작 방식</legend>
          <label className={mode === 'now' ? 'on' : ''}><input type="radio" name="mode" checked={mode === 'now'} onChange={() => setMode('now')} />지금 시작</label>
          <label className={mode === 'later' ? 'on' : ''}><input type="radio" name="mode" checked={mode === 'later'} onChange={() => setMode('later')} />시간 예약</label>
        </fieldset>
        {mode === 'later' && (
          <label className="field"><span>시작 시간</span>
            <input className="input" type="datetime-local" value={when} onChange={(e) => setWhen(e.target.value)} />
          </label>
        )}
        {mode === 'later' && <p className="muted" style={{ fontSize: 13 }}>예약하면 팀원에게 알림이 가요.</p>}
        {error && <div className="error-banner" role="alert">{error}</div>}
      </form>
    </Modal>
  )
}

function PreJoin({ m, onClose, onEnter }) {
  const [micOn, setMicOn] = useState(true)
  const [camOn, setCamOn] = useState(false)
  return (
    <Modal title={m.title} onClose={onClose}
      footer={<>
        <button type="button" className="btn" onClick={onClose}>취소</button>
        <button type="button" className="btn btn-primary" onClick={() => onEnter(m, micOn, camOn)}>참여하기</button>
      </>}>
      <p className="muted">{m.participants.length > 0 ? `지금 ${m.participants.map((u) => u.name).join(', ')}님이 들어와 있어요.` : '아직 아무도 없어요. 먼저 들어가서 회의를 시작해 보세요.'}</p>
      <Faces people={m.participants} />
      <div className="mt-prejoin-toggles">
        <button type="button" className={`mt-prejoin-toggle ${micOn ? 'is-on' : ''}`} aria-pressed={micOn} onClick={() => setMicOn((v) => !v)}>
          <Icon name={micOn ? 'mic' : 'micOff'} size={16} />
          {micOn ? '마이크 켜고 들어가기' : '마이크 끄고 들어가기'}
        </button>
        <button type="button" className={`mt-prejoin-toggle ${camOn ? 'is-on' : ''}`} aria-pressed={camOn} onClick={() => setCamOn((v) => !v)}>
          <Icon name={camOn ? 'video' : 'videoOff'} size={16} />
          {camOn ? '카메라 켜고 들어가기' : '카메라 끄고 들어가기'}
        </button>
      </div>
      <DevicePicker />
      <p className="muted" style={{ fontSize: 13 }}>브라우저가 마이크·카메라 사용을 물으면 허용해 주세요. 허용하지 않아도 듣기만 할 수 있어요. 회의 중에는 마이크·카메라 아이콘을 우클릭해서 바꿀 수 있어요.</p>
    </Modal>
  )
}

/** 입장 전에 마이크·헤드셋·카메라 고르기. 고른 값은 저장돼서 회의에 들어가면 그 장치를 써요 */
function DevicePicker() {
  const d = useDeviceChoices()
  const row = (kind, label, list, withDefault) => (
    <label className="mt-device-row">
      <span>{label}</span>
      <select value={list.some((x) => x.id === d.saved[kind]) ? d.saved[kind] : ''} onChange={(e) => saveDevice(kind, e.target.value)}
        disabled={list.length === 0 && !withDefault}>
        {withDefault && <option value="">기본 장치</option>}
        {!withDefault && list.length === 0 && <option value="">연결된 카메라가 없어요</option>}
        {!withDefault && list.length > 0 && !list.some((x) => x.id === d.saved[kind]) && <option value="">자동으로 고르기</option>}
        {list.map((x) => <option key={x.id} value={x.id}>{x.label}</option>)}
      </select>
    </label>
  )
  return (
    <fieldset className="mt-devices">
      <legend>입출력 장치</legend>
      {d.locked && (
        <button type="button" className="btn btn-sm" onClick={d.unlock} disabled={d.busy}>
          {d.busy ? '권한을 묻는 중…' : '권한을 허용하고 장치 이름 보기'}
        </button>
      )}
      {d.error && <p className="small bad" role="alert" style={{ margin: 0 }}>{d.error}</p>}
      {row('mic', '마이크', d.mics, true)}
      {canPickSpeaker && row('speaker', '헤드셋 · 스피커', d.speakers, true)}
      {row('cam', '카메라', d.cams, false)}
    </fieldset>
  )
}

function minutesBetween(a, b) {
  if (!a || !b) return null
  return Math.max(1, Math.round((new Date(b).getTime() - new Date(a).getTime()) / 60000))
}

function formatMinutes(min) {
  const h = Math.floor(min / 60)
  return h > 0 ? `${h}시간 ${min % 60 ? `${min % 60}분` : ''}`.trim() : `${min}분`
}

function durationText(m, now) {
  if (m.status === 'LIVE') {
    if (!m.startedAt) return '진행 중'
    const min = Math.floor((now - new Date(m.startedAt).getTime()) / 60000)
    return min < 1 ? '1분 미만' : formatMinutes(min)
  }
  const min = minutesBetween(m.startedAt, m.endedAt)
  if (min == null) return '진행 기록 없음'
  return formatMinutes(min)
}

/** 회의 화면이 그려질 자리. MeetingHost 가 이 자리 위에 회의 화면을 띄워요 */
function RoomSlot({ teamId }) {
  const ref = useRef(null)
  useEffect(() => {
    setMeetingSlot(ref.current, teamId)
    return () => setMeetingSlot(null)
  }, [teamId])
  return <div ref={ref} className="mt-slot" />
}

/** 왼쪽 동그란 선택 막대: 회의중 · 회의 내역 */
function Rail({ view, setView, liveCount, historyCount, joined }) {
  return (
    <nav className="mt-rail" aria-label="회의 보기">
      <button type="button" className={`mt-rail-btn ${view === 'live' ? 'on' : ''}`} aria-pressed={view === 'live'} onClick={() => setView('live')}>
        <span className="mt-rail-circle">
          <Icon name="video" size={19} />
          {joined ? <span className="mt-rail-live" aria-label="참여중" /> : liveCount > 0 && <span className="mt-rail-count num">{liveCount}</span>}
        </span>
        <span className="mt-rail-label">회의중</span>
      </button>
      <button type="button" className={`mt-rail-btn ${view === 'history' ? 'on' : ''}`} aria-pressed={view === 'history'} onClick={() => setView('history')}>
        <span className="mt-rail-circle">
          <Icon name="history" size={19} />
          {historyCount > 0 && <span className="mt-rail-count muted-count num">{historyCount > 99 ? '99+' : historyCount}</span>}
        </span>
        <span className="mt-rail-label">회의 내역</span>
      </button>
    </nav>
  )
}

function LiveView({ meetings, error, onCreate, onJoin, joinedId, cancelFor, cancellingId }) {
  const live = (meetings ?? []).filter((m) => m.status === 'LIVE')
  const upcoming = (meetings ?? []).filter((m) => m.status === 'SCHEDULED')
  const empty = meetings !== null && live.length === 0 && upcoming.length === 0

  return (
    <div className="mt-lobby">
      <div className="panel-head">
        <h1>회의중</h1>
        <span className="muted mt-lobby-sub">음성으로 이야기하고 화면을 공유해요. 다른 메뉴로 가도 회의는 계속돼요.</span>
        <button type="button" className="btn btn-primary" onClick={onCreate}><Icon name="plus" /> 새 회의</button>
      </div>
      <div className="mt-lobby-body">
        {error && <div className="error-banner" role="alert">{error}</div>}
        {meetings === null && !error && <p className="muted">불러오는 중…</p>}
        {empty && (
          <div className="mt-hero">
            <span className="mt-hero-icon"><Icon name="video" size={28} /></span>
            <h2>진행 중인 회의가 없어요</h2>
            <p className="muted">새 회의를 만들면 팀원은 알림을 눌러 바로 들어와요. 시작한 회의는 '회의 내역'에 정리돼요.</p>
            <button type="button" className="btn btn-primary" onClick={onCreate}>새 회의 만들기</button>
          </div>
        )}
        {live.length > 0 && <section><h2 className="mt-sec">진행 중</h2><ul className="mt-list">{live.map((m) => <MeetingRow key={m.id} m={m} onJoin={onJoin} joinedId={joinedId} />)}</ul></section>}
        {upcoming.length > 0 && <section><h2 className="mt-sec">예정된 회의</h2><ul className="mt-list">{upcoming.map((m) => <MeetingRow key={m.id} m={m} onJoin={onJoin} joinedId={joinedId} onCancel={cancelFor(m)} cancellingId={cancellingId} />)}</ul></section>}
      </div>
    </div>
  )
}

/** 회의 내역의 회의 채팅 (읽기 전용, 진행 중이면 실시간으로 이어져요) */
function Transcript({ roomId, live }) {
  const [messages, setMessages] = useState(null)
  const [error, setError] = useState('')
  useEffect(() => {
    if (!roomId) { setMessages([]); return undefined }
    let alive = true
    setMessages(null)
    setError('')
    get(`/api/rooms/${roomId}/messages?size=100`)
      .then((list) => alive && setMessages(list))
      .catch((e) => alive && setError(e.message))
    return () => { alive = false }
  }, [roomId])

  useEffect(() => {
    if (!roomId || !live) return undefined
    return subscribe(`/topic/rooms/${roomId}`, (e) => {
      if (e.event === 'MESSAGE_CREATED') {
        setMessages((l) => (l && !l.some((m) => m.id === e.message.id) ? [...l, e.message] : l))
      } else if (e.event === 'MESSAGE_UPDATED' || e.event === 'MESSAGE_DELETED') {
        setMessages((l) => (l ? l.map((m) => (m.id === e.message.id ? e.message : m)) : l))
      }
    })
  }, [roomId, live])

  if (error) return <p className="muted">{error}</p>
  if (messages === null) return <p className="muted">채팅 기록을 불러오는 중…</p>
  if (messages.length === 0) return <p className="muted">회의 중에 남긴 채팅이 없어요.</p>
  return (
    <ol className="mt-transcript">
      {messages.map((m) => (
        <li key={m.id}>
          <Avatar user={m.sender ?? { id: 0, name: '알림' }} size="sm" />
          <div>
            <span className="mt-transcript-head"><b>{m.sender?.name ?? '알림'}</b><time>{formatTime(m.createdAt)}</time></span>
            <p>{m.deleted ? '삭제된 메시지예요' : m.content}</p>
          </div>
        </li>
      ))}
    </ol>
  )
}

function matchesQuery(m, q) {
  if (!q) return true
  if (m.title.toLowerCase().includes(q)) return true
  if ((m.attendees ?? []).some((u) => u.name?.toLowerCase().includes(q))) return true
  return (m.participants ?? []).some((u) => u.name?.toLowerCase().includes(q))
}

function HistoryView({ meetings, error, onJoin, onReturnLive, joinedId, deleteFor, deletingId, hasMore, loadingMore, onLoadMore }) {
  const [query, setQuery] = useState('')
  const [selectedId, setSelectedId] = useState(null)
  const [now, setNow] = useState(() => Date.now())

  const hasLive = (meetings ?? []).some((m) => m.status === 'LIVE')
  useEffect(() => {
    if (!hasLive) return undefined
    setNow(Date.now())
    const t = setInterval(() => setNow(Date.now()), 15000)
    return () => clearInterval(t)
  }, [hasLive])

  const live = useMemo(() => {
    const q = query.trim().toLowerCase()
    return (meetings ?? [])
      .filter((m) => m.status === 'LIVE')
      .filter((m) => matchesQuery(m, q))
      .sort((a, b) => new Date(b.startedAt ?? 0) - new Date(a.startedAt ?? 0))
  }, [meetings, query])

  const ended = useMemo(() => {
    const q = query.trim().toLowerCase()
    return (meetings ?? [])
      .filter((m) => m.status === 'ENDED')
      .filter((m) => matchesQuery(m, q))
      .sort((a, b) => new Date(b.endedAt ?? b.startedAt ?? 0) - new Date(a.endedAt ?? a.startedAt ?? 0))
  }, [meetings, query])

  const groups = useMemo(() => {
    const out = []
    for (const m of ended) {
      const day = formatDay(m.startedAt ?? m.endedAt ?? m.scheduledAt)
      if (!out.length || out[out.length - 1].day !== day) out.push({ day, items: [] })
      out[out.length - 1].items.push(m)
    }
    return out
  }, [ended])

  const all = useMemo(() => [...live, ...ended], [live, ended])

  // 회의 내역 우클릭 메뉴
  const historyMenu = (m, isLive) => {
    return {
      title: m.title,
      items: [
        { key: 'see', label: '내역 보기', icon: 'eye', onSelect: () => setSelectedId(m.id) },
        isLive && m.id !== joinedId && { key: 'join', label: '참여하기', icon: 'video', onSelect: () => onJoin(m) },
        deleteFor(m) && deletingId !== m.id && { key: 'delete', label: '회의 내역 삭제', icon: 'trash', danger: true, onSelect: () => deleteFor(m)(m) },
      ],
    }
  }
  const selected = all.find((m) => m.id === selectedId) ?? all[0] ?? null
  const selectedLive = selected?.status === 'LIVE'
  const selectedAttendees = selected?.attendees ?? []
  const selectedParticipants = selected?.participants ?? []
  const selectedDelete = selected ? deleteFor(selected) : null

  return (
    <div className="mt-lobby">
      <div className="panel-head">
        <h1>회의 내역</h1>
        <span className="muted mt-lobby-sub">진행 중이거나 끝난 회의의 참여자와 회의록, 회의 채팅이 남아요.</span>
        <label className="mt-search">
          <Icon name="search" size={15} />
          <input className="input" value={query} onChange={(e) => setQuery(e.target.value)} placeholder="제목·참여자 검색" aria-label="회의 내역 검색" />
        </label>
      </div>
      {(error || all.length === 0) && (
        <div className={`mt-lobby-body${all.length > 0 ? ' is-notice' : ''}`}>
          {error && <div className="error-banner" role="alert">{error}</div>}
          {meetings === null && !error && <p className="muted">불러오는 중…</p>}
          {meetings !== null && all.length === 0 && (
            <div className="mt-hero">
              <span className="mt-hero-icon"><Icon name="history" size={28} /></span>
              <h2>{query ? '검색 결과가 없어요' : '아직 회의 내역이 없어요'}</h2>
              <p className="muted">{query ? '다른 검색어로 찾아보세요.' : '회의를 시작하면 이곳에 정리돼요.'}</p>
            </div>
          )}
        </div>
      )}
      {all.length > 0 && (
        <div className="mt-history">
          <div className="mt-history-list">
            {live.length > 0 && (
              <section>
                <h2 className="mt-sec">회의 중</h2>
                <ul className="mt-list">
                  {live.map((m) => (
                    <li key={m.id}>
                      <button type="button" className={`mt-hrow ${selected?.id === m.id ? 'on' : ''}`} onClick={() => setSelectedId(m.id)} aria-pressed={selected?.id === m.id} ref={menuScope(() => historyMenu(m, true))}>
                        <span className="mt-hrow-main">
                          <span className="mt-hrow-title">
                            <span className="mt-pill-dot" aria-hidden="true" />
                            <b>{m.title}</b>
                          </span>
                          <span className="mt-row-sub">
                            {m.startedAt ? `${formatTime(m.startedAt)}부터 진행 중` : '진행 중'}
                          </span>
                        </span>
                        <Faces people={m.participants?.length ? m.participants : (m.attendees ?? [])} />
                      </button>
                    </li>
                  ))}
                </ul>
              </section>
            )}
            {groups.map((g) => (
              <section key={g.day}>
                <h2 className="mt-sec">{g.day}</h2>
                <ul className="mt-list">
                  {g.items.map((m) => (
                    <li key={m.id}>
                      <button type="button" className={`mt-hrow ${selected?.id === m.id ? 'on' : ''}`} onClick={() => setSelectedId(m.id)} aria-pressed={selected?.id === m.id} ref={menuScope(() => historyMenu(m, false))}>
                        <span className="mt-hrow-main">
                          <b>{m.title}</b>
                          <span className="mt-row-sub">
                            {m.startedAt ? `${formatTime(m.startedAt)} – ${formatTime(m.endedAt)}` : '시작하지 않음'} · {durationText(m)}
                          </span>
                        </span>
                        <Faces people={m.attendees ?? []} />
                      </button>
                    </li>
                  ))}
                </ul>
              </section>
            ))}
            {hasMore && !query && (
              <button type="button" className="btn btn-ghost btn-sm mt-more-btn" onClick={onLoadMore} disabled={loadingMore}>
                {loadingMore ? '불러오는 중…' : '이전 회의 더 보기'}
              </button>
            )}
          </div>
          {selected && (
            <article className="mt-history-detail" aria-label={`${selected.title} 회의 기록`}>
              <header>
                {selectedLive
                  ? <span className="mt-live-badge"><span className="mt-pill-dot" aria-hidden="true" />회의 중</span>
                  : <span className="badge">종료</span>}
                <h2>{selected.title}</h2>
                {selectedLive && (joinedId === selected.id
                  ? <button type="button" className="btn btn-sm mt-detail-action" onClick={onReturnLive}>회의로 돌아가기</button>
                  : <button type="button" className="btn btn-primary btn-sm mt-detail-action" onClick={() => onJoin(selected)}>참여하기</button>)}
                {selectedDelete && (
                  <button type="button" className="btn btn-ghost btn-sm mt-detail-action mt-delete-btn" disabled={deletingId === selected.id}
                    onClick={() => selectedDelete(selected)}>
                    <Icon name="trash" size={14} /> {deletingId === selected.id ? '삭제하는 중…' : '삭제'}
                  </button>
                )}
              </header>
              <dl className="mt-meta">
                <div><dt>날짜</dt><dd>{formatDay(selected.startedAt ?? selected.endedAt)}</dd></div>
                <div>
                  <dt>시간</dt>
                  <dd>
                    {selected.startedAt
                      ? (selectedLive ? `${formatTime(selected.startedAt)} – 진행 중` : `${formatTime(selected.startedAt)} – ${formatTime(selected.endedAt)}`)
                      : '—'}
                  </dd>
                </div>
                <div><dt>진행 시간</dt><dd>{durationText(selected, now)}</dd></div>
                <div><dt>만든 사람</dt><dd>{selected.creator?.name ?? '—'}</dd></div>
              </dl>
              <h3 className="mt-sec">
                참여자 {selectedAttendees.length}명
                {selectedLive && selectedParticipants.length > 0 && selectedParticipants.length !== selectedAttendees.length && ` · 현재 ${selectedParticipants.length}명`}
              </h3>
              <ul className="mt-attendees">
                {selectedAttendees.map((u) => <li key={u.id}><Avatar user={u} size="sm" />{u.name}</li>)}
                {selectedAttendees.length === 0 && <li className="muted">참여 기록이 없어요</li>}
              </ul>
              <MeetingMinutes key={`min-${selected.id}`} meetingId={selected.id} title={selected.title} live={selectedLive} />
              <h3 className="mt-sec">회의 채팅 기록</h3>
              <Transcript roomId={selected.roomId} live={selectedLive} />
            </article>
          )}
        </div>
      )}
    </div>
  )
}

/**
 * 회의실: 왼쪽 동그란 막대로 "회의중 / 회의 내역"을 골라요 (기본은 회의중, 주소 ?view=history 로 회의 내역).
 * - 회의중: 참여 중인 회의가 있으면 그 회의 화면, 없으면 진행 중·예정 회의 목록
 * - 회의 내역: 진행 중인 회의(회의 중)와 끝난 회의(종료)를 정리한 기록 (참여자·회의록·회의 채팅). 끝난 회의는 만든 사람·팀장이 지울 수 있어요
 * 회의 연결은 MeetingHost(AppShell)가 붙잡고 있어서 다른 메뉴로 가도 끊기지 않아요.
 * @param initialMeetingId 알림 주소(?meeting=)로 들어오면 그 회의 입장 창을 바로 열어요
 */
export default function MeetingPage({ teamId, me, isLeader, initialMeetingId, onOpenedInitial }) {
  const [params, setParams] = useSearchParams()
  const rawView = params.get('view')
  const view = rawView === 'history' || rawView === 'past' ? 'history' : 'live'
  const session = useMeetingSession()
  const joinedHere = !!session && session.teamId === Number(teamId)
  const [meetings, setMeetings] = useState(null)
  // 회의 내역 "더 보기"로 받은 오래된 끝난 회의 (서버는 끝난 회의를 50개씩 보내요)
  const [older, setOlder] = useState([])
  const [hasMore, setHasMore] = useState(false)
  const [loadingMore, setLoadingMore] = useState(false)
  const olderRef = useRef(older)
  useEffect(() => { olderRef.current = older }, [older])
  const [error, setError] = useState('')
  const [creating, setCreating] = useState(false)
  const [pre, setPre] = useState(null)
  const dialog = useAsk()
  const [cancellingId, setCancellingId] = useState(null)
  const cancelLock = useRef(false)
  const [deletingId, setDeletingId] = useState(null)
  const deleteLock = useRef(false)

  const setView = (v) => setParams(v === 'history' ? { view: 'history' } : {}, { replace: true })

  const load = useCallback(
    () => get(`/api/teams/${teamId}/meetings`).then((list) => {
      setMeetings(list)
      setError('')
      // 첫 쪽의 끝난 회의가 꽉 찼으면 더 있을 수 있어요 (이미 더 받아 둔 게 있으면 그 상태를 그대로 둬요)
      if (olderRef.current.length === 0) setHasMore(list.filter((m) => m.status === 'ENDED').length >= ENDED_PAGE)
    }).catch((e) => setError(e.message)),
    [teamId],
  )

  // 팀이 바뀌면 더 받아 둔 내역을 비워요
  useEffect(() => { setOlder([]); setHasMore(false) }, [teamId])

  // 첫 쪽(진행 중·예정 + 최근 끝난 회의)과 더 받은 쪽을 합쳐요. 겹치면 첫 쪽 값을 써요
  const allMeetings = useMemo(() => {
    if (meetings === null) return null
    if (older.length === 0) return meetings
    const ids = new Set(meetings.map((m) => m.id))
    return [...meetings, ...older.filter((m) => !ids.has(m.id))]
  }, [meetings, older])

  const loadMore = async () => {
    const ended = (allMeetings ?? []).filter((m) => m.status === 'ENDED')
    if (!ended.length || loadingMore) return
    const before = Math.min(...ended.map((m) => m.id))
    setLoadingMore(true)
    try {
      const page = await get(`/api/teams/${teamId}/meetings?before=${before}`)
      setOlder((prev) => [...prev, ...page.filter((m) => !prev.some((x) => x.id === m.id))])
      setHasMore(page.length >= ENDED_PAGE)
    } catch (e) {
      setError(e.message)
    } finally {
      setLoadingMore(false)
    }
  }

  // 목록만 조용히 새로 받아요 (화면에 떠 있는 에러 문구는 지우지 않아요)
  const refreshQuietly = useCallback(() => get(`/api/teams/${teamId}/meetings`).then(setMeetings).catch(() => {}), [teamId])

  // 화면 전환·회의 시작·퇴장 시 목록을 새로 받아요
  useEffect(() => { load() }, [load, view, joinedHere, session?.startedAt])
  useEffect(() => subscribe('/user/queue/meetings', (e) => { if (e.event === 'MEETING_CHANGED' && String(e.teamId) === String(teamId)) load() }), [teamId, load])
  // 연결이 끊겼다 돌아오면 놓친 변경을 다시 불러와요
  useEffect(() => onStatus(afterReconnect(load)), [load])

  useEffect(() => {
    if (!initialMeetingId || !meetings) return
    const m = meetings.find((x) => x.id === initialMeetingId)
    if (m && m.status !== 'ENDED' && session?.meetingId !== m.id) setPre(m)
    onOpenedInitial?.()
  }, [initialMeetingId, meetings, onOpenedInitial]) // eslint-disable-line react-hooks/exhaustive-deps

  const confirmMove = () => dialog.confirm({
    title: '다른 회의로 옮겨 갈까요?',
    description: `지금 "${session.title || '다른 회의'}"에 참여 중이에요. 그 회의에서 나가고 이 회의에 들어가요.`,
    confirmText: '옮겨 가기',
  })

  const enter = async (m, micOn, camOn = false, confirmed = false) => {
    if (!confirmed && session && session.meetingId !== m.id && !(await confirmMove())) return
    startMeetingSession({ teamId: Number(teamId), meetingId: m.id, micOn, camOn, me, isLeader, title: m.title })
    setView('live')
  }

  /** 새 회의. "지금 시작" 인데 다른 회의에 있으면 옮겨 갈지 먼저 물어요 (만든 뒤에 취소하면 아무도 없는 회의가 남아요) */
  const create = async (req, startNow) => {
    if (startNow && session && !(await confirmMove())) return false
    const m = await post(`/api/teams/${teamId}/meetings`, req)
    setCreating(false)
    // 바로 시작해도 마이크·카메라·장치를 고르고 들어가요
    if (startNow) setPre({ ...m, participants: m.participants ?? [], moveConfirmed: true, justMade: true })
    else load()
    return true
  }

  /** 입장 창을 그냥 닫았어요. 방금 만든 회의면 아무도 없는 회의가 목록에 남지 않게 지워요 */
  const closePre = () => {
    const made = pre?.justMade ? pre.id : null
    setPre(null)
    // 그사이 다른 팀원이 들어왔으면 서버가 지우지 않아요 (409)
    if (made) del(`/api/meetings/${made}`).catch(() => {}).then(load)
  }

  // 시작 전 회의 취소: 만든 사람·팀장에게만 (서버가 다시 확인해요)
  const cancelFor = (m) => (
    m.status === 'SCHEDULED' && (isLeader || (m.creator && me && m.creator.id === me.id))
      ? async (target) => {
        const ok = await dialog.confirm(!target.scheduledAt ? {
          title: '회의를 지울까요?',
          description: `아직 아무도 들어가지 않은 "${target.title}" 회의를 지워요.`,
          confirmText: '지우기',
          danger: true,
        } : {
          title: '예약을 취소할까요?',
          description: `"${target.title}" 예약 회의를 삭제해요. 팀원에게 취소 알림이 가요.`,
          confirmText: '예약 취소',
          danger: true,
        })
        if (!ok || cancelLock.current) return
        cancelLock.current = true
        setCancellingId(target.id)
        setError('')
        try {
          await del(`/api/meetings/${target.id}`)
          window.dispatchEvent(new CustomEvent('orbit:calendar-changed', { detail: { teamId: Number(teamId) } }))
          await load()
        } catch (e) {
          setError(e.message) // 실패 문구는 목록을 새로 받아도 남겨요
          await refreshQuietly()
        } finally {
          cancelLock.current = false
          setCancellingId(null)
        }
      }
      : null
  )

  // 끝난 회의 내역 삭제: 만든 사람·팀장에게만 (서버가 다시 확인해요)
  const deleteFor = (m) => (
    m.status === 'ENDED' && (isLeader || (m.creator && me && m.creator.id === me.id))
      ? async (target) => {
        const ok = await dialog.confirm({
          title: '회의 내역을 지울까요?',
          description: `"${target.title}" 회의의 참여 기록, 회의록, 녹음, 회의 채팅이 모두 지워져요. 삭제하면 되돌릴 수 없어요.`,
          confirmText: '삭제',
          danger: true,
        })
        if (!ok || deleteLock.current) return
        deleteLock.current = true
        setDeletingId(target.id)
        setError('')
        try {
          await del(`/api/meetings/${target.id}/history`)
          setOlder((prev) => prev.filter((x) => x.id !== target.id)) // "더 보기"로 받은 옛 회의였어도 빼요
          await load()
        } catch (e) {
          setError(e.message)
          await refreshQuietly()
        } finally {
          deleteLock.current = false
          setDeletingId(null)
        }
      }
      : null
  )

  const liveCount = (meetings ?? []).filter((m) => m.status === 'LIVE').length
  const historyCount = (allMeetings ?? []).filter((m) => m.status === 'LIVE' || m.status === 'ENDED').length

  return (
    <div className="mt-page">
      <Rail view={view} setView={setView} liveCount={liveCount} historyCount={historyCount} joined={joinedHere && !session.ended && !session.failed} />
      <div className="mt-main">
        {view === 'history' && (
          <HistoryView meetings={allMeetings} error={error} onJoin={setPre} onReturnLive={() => setView('live')}
            hasMore={hasMore} loadingMore={loadingMore} onLoadMore={loadMore}
            joinedId={session?.meetingId ?? null} deleteFor={deleteFor} deletingId={deletingId} />
        )}
        {view === 'live' && joinedHere && <RoomSlot teamId={Number(teamId)} />}
        {view === 'live' && !joinedHere && (
          <LiveView meetings={meetings} error={error} onCreate={() => setCreating(true)} onJoin={setPre}
            joinedId={session?.meetingId ?? null} cancelFor={cancelFor} cancellingId={cancellingId} />
        )}
      </div>
      {creating && <CreateDialog onClose={() => setCreating(false)} onCreate={create} />}
      {pre && <PreJoin m={pre} onClose={closePre} onEnter={(m, micOn, camOn) => { setPre(null); enter(m, micOn, camOn, !!pre.moveConfirmed) }} />}
      {dialog.node}
    </div>
  )
}

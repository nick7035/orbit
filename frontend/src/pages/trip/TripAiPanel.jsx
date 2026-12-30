import { useCallback, useEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { api } from '../../api.js'
import Icon from '../../components/Icon.jsx'
import { AddScheduleDialog, lastCategory, savePlace } from './placeShared.jsx'
import { SCHEDULE_CHANGED, formatDateLabel } from './tripCodes.js'
import './trip.css'

const DAY_RE = /^\d{4}-\d{2}-\d{2}$/
const TIME_RE = /^([01]\d|2[0-3]):[0-5]\d$/
const okMinutes = (m) => Number.isInteger(m) && m > 0 && m <= 1440

const EXAMPLES = ['1일차 점심 먹을 곳 추천해줘', '일정 사이 빈 시간에 갈 만한 곳', '비 오는 날 갈 만한 실내 장소', '남은 예산으로 할 만한 것']

/**
 * active: 지금 보이는지. 안 보일 때도 떠 있어서 기다리던 답을 잃지 않아요. 다시 보이면 대화를 새로 받아요
 * AI 추천 여행 도우미: 여행 팀의 AI 비서(오른쪽 아래 챗봇) 창에서 [AI 추천] 으로 바꾸면 나와요.
 * 여행 정보·일정을 보고 추천하고, 추천 장소는 카카오맵에서 찾은 곳만 "일정에 추가"·"지도에 저장" 할 수 있어요.
 * 대화는 사람마다 따로 저장돼요.
 */
export default function TripAiChat({ teamId, active }) {
  // null 이면 아직 받는 중, 못 받으면 {} (일차 대신 날짜를 직접 골라요)
  const [info, setInfo] = useState(null)
  useEffect(() => {
    if (!active) return undefined
    // "일정에 추가" 창에서 여행 일차를 고를 때 써요
    let alive = true
    api(`/api/teams/${teamId}/trip/dashboard`).then((d) => { if (alive) setInfo(d.info) })
      .catch(() => { if (alive) setInfo((i) => i ?? {}) })
    return () => { alive = false }
  }, [teamId, active])
  return <TripAiPanel teamId={teamId} info={info} active={active} />
}

function TripAiPanel({ teamId, info, active }) {
  const [chat, setChat] = useState(null)
  const [loadError, setLoadError] = useState('')
  const [pending, setPending] = useState(null) // { text, error }
  const [busy, setBusy] = useState(false)
  const [text, setText] = useState('')
  const [adding, setAdding] = useState(null)
  const [toast, setToastState] = useState(null) // { text, bad }
  const setToast = (text, bad = false) => setToastState(text ? { text, bad } : null)
  const [savedIds, setSavedIds] = useState(() => new Set()) // 지도(즐겨찾기)에 이미 저장한 카카오 장소 id
  const [savingId, setSavingId] = useState(null)
  const logRef = useRef(null)
  const inputRef = useRef(null)
  const composing = useRef(false)
  const sending = useRef(false) // 상태(busy)가 반영되기 전의 연타도 막아요
  const savingRef = useRef(false)

  useEffect(() => {
    if (!toast) return undefined
    const t = window.setTimeout(() => setToastState(null), toast.bad ? 7000 : 3500)
    return () => window.clearTimeout(t)
  }, [toast])

  // 대화를 받는 사이 질문하거나 비우면 늦게 온 옛 대화는 버려요
  const chatSeq = useRef(0)
  const load = useCallback(() => {
    if (sending.current) return // 답을 기다리는 중이면 그 답이 붙어요
    const seq = ++chatSeq.current
    setLoadError('')
    api(`/api/teams/${teamId}/trip/chat`)
      .then((c) => { if (seq === chatSeq.current) setChat(c) })
      .catch((e) => { if (seq === chatSeq.current) setLoadError(e.message) })
  }, [teamId])
  useEffect(() => {
    if (active) load()
  }, [active, load])

  // 이미 저장한 곳인지. 못 받아도 저장 버튼은 그대로 써요 (이미 있는 곳을 또 저장해도 하나만 남아요)
  useEffect(() => {
    let alive = true
    const loadSaved = () => api(`/api/teams/${teamId}/trip/places`)
      .then((list) => { if (alive) setSavedIds(new Set(list.map((p) => p.externalId))) })
      .catch(() => {})
    loadSaved()
    window.addEventListener(SCHEDULE_CHANGED, loadSaved)
    return () => {
      alive = false
      window.removeEventListener(SCHEDULE_CHANGED, loadSaved)
    }
  }, [teamId])

  useEffect(() => {
    if (active) inputRef.current?.focus()
  }, [active])

  useEffect(() => {
    const el = logRef.current
    if (el) el.scrollTop = el.scrollHeight
  }, [chat, pending, busy, active])

  const send = async (value) => {
    const q = value.trim()
    if (!q || busy || sending.current || !chat?.ready) return
    sending.current = true
    chatSeq.current++
    setBusy(true)
    setPending({ text: q, error: '' })
    setText('')
    try {
      const added = await api(`/api/teams/${teamId}/trip/chat`, { method: 'POST', body: JSON.stringify({ message: q }) })
      setChat((c) => ({ ...c, messages: [...c.messages, ...added] }))
      setPending(null)
    } catch (e) {
      setPending({ text: q, error: e.message })
    } finally {
      sending.current = false
      setBusy(false)
    }
  }

  const reset = async () => {
    if (sending.current) return
    sending.current = true
    chatSeq.current++
    try {
      await api(`/api/teams/${teamId}/trip/chat`, { method: 'DELETE' })
      setChat((c) => ({ ...c, messages: [] }))
      setPending(null)
    } catch (e) {
      setToast(e.message, true)
    } finally {
      sending.current = false
    }
  }

  /** 일정에는 넣지 않고 장소만 저장해요 (지도·즐겨찾기에 나와요) */
  const saveToMap = async (place) => {
    if (savingRef.current) return
    savingRef.current = true
    setSavingId(place.externalId)
    try {
      await savePlace(teamId, place)
      setSavedIds((ids) => new Set(ids).add(place.externalId))
      setToast('저장했어요. 지도에서 날짜를 고르면 보여요')
      window.dispatchEvent(new CustomEvent(SCHEDULE_CHANGED)) // 열려 있는 지도에 바로 나오게
    } catch (e) {
      setToast(`저장하지 못했어요. ${e.message}`, true)
    } finally {
      savingRef.current = false
      setSavingId(null)
    }
  }

  const onKeyDown = (e) => {
    if (e.key !== 'Enter' || e.shiftKey) return
    if (e.nativeEvent.isComposing || composing.current || e.keyCode === 229) return
    e.preventDefault()
    send(text)
  }

  const messages = chat?.messages ?? []
  const fake = messages.some((m) => m.fake)

  return (
    <div className="trip-ai">
      <div className="trip-ai-bar">
        <span>여행 정보·일정을 보고 장소를 추천해요</span>
        <button type="button" className="as-icon-btn" onClick={reset} disabled={busy || !messages.length} title="새 대화" aria-label="AI 추천 새 대화">
          <Icon name="refresh" size={15} />
        </button>
      </div>

      {fake && (
        <p className="trip-ai-warn" role="note">
          <Icon name="alert" size={14} /> 설정이 필요해요: AI 서버에 Anthropic 키가 없어서 연습용(가짜) 답이 나와요.
        </p>
      )}

      <div className="trip-ai-log" ref={logRef} role="log" aria-live="polite" aria-busy={busy}>
        {loadError && (
          <div className="trip-ai-fail" role="alert">
            <strong>불러오지 못했어요</strong>
            <span>{loadError}</span>
            <button type="button" className="btn btn-secondary btn-sm" onClick={load}>다시 시도</button>
          </div>
        )}
        {!chat && !loadError && <p className="muted small">불러오는 중…</p>}
        {chat && !chat.ready && (
          <div className="trip-ai-fail" role="status">
            <strong>설정이 필요해요</strong>
            <span>DB 업데이트(V60 마이그레이션) 뒤에 쓸 수 있어요. 리더에게 알려 주세요.</span>
          </div>
        )}
        {chat?.ready && messages.length === 0 && !pending && (
          <div className="trip-ai-empty">
            <p className="muted small">여행 정보와 일정을 보고 추천해요. 질문과 일정은 AI 서비스(Claude)로 보내져요. 내 대화는 나만 볼 수 있어요.</p>
            {EXAMPLES.map((ex) => (
              <button key={ex} type="button" className="trip-ai-chip" disabled={busy} onClick={() => send(ex)}>{ex}</button>
            ))}
          </div>
        )}
        {messages.map((m) => (
          <div key={m.id} className={`trip-ai-msg is-${m.role}`}>
            {m.role === 'assistant' && <span className="trip-ai-label"><Icon name="sparkles" size={11} /> AI 추천</span>}
            <div className="trip-ai-bubble">{m.text}</div>
            {m.places?.length > 0 && (
              <ul className="trip-ai-places">
                {m.places.filter(Boolean).map((p, i) => (
                  <PlaceCard key={`${m.id}-${i}`} p={p} onAdd={() => setAdding(p)}
                    saved={hasPlace(p) && savedIds.has(p.place.externalId)} saving={hasPlace(p) && savingId === p.place.externalId}
                    onSave={() => saveToMap(p.place)} />
                ))}
              </ul>
            )}
          </div>
        ))}
        {pending && (
          <div className="trip-ai-msg is-user">
            <div className="trip-ai-bubble">{pending.text}</div>
            {pending.error && (
              <div className="trip-ai-fail is-inline" role="alert">
                <span>불러오지 못했어요. {pending.error}</span>
                <button type="button" className="btn btn-secondary btn-sm" disabled={busy} onClick={() => send(pending.text)}>다시 시도</button>
              </div>
            )}
          </div>
        )}
        {busy && <div className="trip-ai-msg is-assistant"><div className="trip-ai-bubble trip-ai-typing">추천을 만드는 중…</div></div>}
      </div>

      {toast && <p className={`trip-ai-toast small${toast.bad ? ' is-bad' : ''}`} role={toast.bad ? 'alert' : 'status'}>{toast.text}</p>}

      <form className="trip-ai-input" onSubmit={(e) => { e.preventDefault(); send(text) }}>
        <textarea
          ref={inputRef}
          value={text}
          rows={2}
          maxLength={chat?.maxInput ?? 1000}
          disabled={!chat?.ready}
          placeholder="AI에게 물어보기"
          aria-label="여행 도우미에게 물어볼 말"
          onChange={(e) => setText(e.target.value)}
          onKeyDown={onKeyDown}
          onCompositionStart={() => { composing.current = true }}
          onCompositionEnd={() => { composing.current = false }}
        />
        <button type="submit" className="btn btn-primary btn-sm" disabled={busy || !text.trim() || !chat?.ready} aria-label="보내기" title="보내기">
          <Icon name="send" size={15} />
        </button>
      </form>

      {/* 대화 창은 화면 구석에 떠 있는 칸이라, 창은 body 로 빼야 화면 전체에 떠요. 여행 날짜를 받은 뒤에 열어요 */}
      {adding && !info && <p className="trip-ai-toast small" role="status">여행 날짜를 불러오는 중…</p>}
      {adding && info && createPortal(
        <AddScheduleDialog
          teamId={teamId}
          place={adding.place}
          info={info}
          initial={{
            day: DAY_RE.test(adding.day ?? '') ? adding.day : null,
            startTime: TIME_RE.test(adding.time ?? '') ? adding.time : '',
            durationMinutes: okMinutes(adding.minutes) ? adding.minutes : null,
            kindLabel: adding.kindLabel,
          }}
          onClose={() => setAdding(null)}
          onDone={(day) => {
            setAdding(null)
            setToast(`${formatDateLabel(day)} 일정에 넣었어요`)
            window.dispatchEvent(new CustomEvent(SCHEDULE_CHANGED))
          }}
        />,
        document.body,
      )}
    </div>
  )
}

/** 카카오맵에서 찾은 장소가 실제로 들어 있는지 (예전 기록은 찾았다고만 적혀 있고 장소가 없을 수 있어요) */
const hasPlace = (p) => !!(p.found && p.place)

function PlaceCard({ p, onAdd, onSave, saved, saving }) {
  const found = hasPlace(p)
  // AI 가 준 값이라 모양이 맞을 때만 보여요
  const when = [DAY_RE.test(p.day ?? '') && formatDateLabel(p.day), TIME_RE.test(p.time ?? '') && p.time, okMinutes(p.minutes) && `${p.minutes}분`]
    .filter(Boolean).join(' · ')
  return (
    <li className={`trip-ai-place${found ? '' : ' is-missing'}`}>
      <div className="trip-ai-place-top">
        <strong>{found ? p.place.name : p.name}</strong>
        {found && p.place.category && <span className="muted small">{lastCategory(p.place.category)}</span>}
      </div>
      {p.reason && <p className="small">{p.reason}</p>}
      {found ? (
        <>
          {(p.place.roadAddress || p.place.address) && <p className="muted small">{p.place.roadAddress || p.place.address}</p>}
          {when && <p className="muted small">추천 시간: {when}</p>}
          <div className="trip-ai-place-actions">
            <button type="button" className="btn btn-secondary btn-sm" onClick={onAdd}>
              <Icon name="plus" size={13} /> 일정에 추가
            </button>
            <button type="button" className="btn btn-secondary btn-sm" onClick={onSave} disabled={saved || saving}>
              <Icon name={saved ? 'check' : 'pin'} size={13} /> {saved ? '지도에 저장됨' : saving ? '저장 중…' : '지도에 저장'}
            </button>
            {p.place.placeUrl && (
              <a className="link-button small" href={p.place.placeUrl} target="_blank" rel="noopener noreferrer">
                카카오맵 <Icon name="arrowRight" size={12} />
              </a>
            )}
          </div>
        </>
      ) : (
        <p className="muted small"><Icon name="alert" size={12} /> {p.note || '카카오맵에서 찾지 못했어요'}</p>
      )}
    </li>
  )
}

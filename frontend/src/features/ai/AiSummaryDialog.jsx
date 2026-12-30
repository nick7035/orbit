import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../../api.js'
import { formatDay, formatTime } from '../../format.js'
import Modal from '../../components/Modal.jsx'
import Icon from '../../components/Icon.jsx'
import './ai.css'

function formatDue(date) {
  const [, m, d] = date.split('-').map(Number)
  return `${m}월 ${d}일`
}

/**
 * 채팅 AI 요약 창.
 * 팀 대화 채팅방과 같은 모양이에요: "AI" 프로필 옆에 말풍선이 차례로 (결정된 것 → 논의 중인 일 → 부탁한 일 → 할 일 제안).
 * 글씨·말풍선 색·모서리는 chat.css 의 .msg-bubble 과 같은 값을 써요.
 */
export default function AiSummaryDialog({ teamId, roomId, roomName, meName, onClose }) {
  const [summary, setSummary] = useState(undefined)
  const [loadFailed, setLoadFailed] = useState(false) // 지난 요약을 못 불러왔어요 ("요약한 적 없음" 과 구분)
  const [busy, setBusy] = useState(false)
  const [notice, setNotice] = useState(null)
  const roomRef = useRef(roomId) // 방을 바꾼 뒤 늦게 온 앞 방 응답은 버려요
  roomRef.current = roomId

  useEffect(() => {
    let alive = true
    setSummary(undefined)
    setLoadFailed(false)
    setNotice(null)
    api(`/api/chat/rooms/${roomId}/ai-summary/latest`)
      .then((s) => alive && setSummary(s))
      .catch((e) => {
        if (!alive) return
        setSummary(null)
        setLoadFailed(true)
        setNotice({ ok: false, text: e.message })
      })
    return () => { alive = false }
  }, [roomId])

  const summarize = async () => {
    const forRoom = roomId
    setBusy(true)
    setNotice(null)
    try {
      const s = await api(`/api/chat/rooms/${forRoom}/ai-summary`, { method: 'POST' })
      if (roomRef.current !== forRoom) return
      setSummary(s)
      setLoadFailed(false)
    } catch (e) {
      if (roomRef.current === forRoom) setNotice({ ok: e.code === 'AI_NO_NEW_MESSAGES', text: e.message })
    } finally {
      setBusy(false)
    }
  }

  const empty = !!summary && !summary.decided.length && !summary.discussing.length
    && !summary.requests.length && !summary.suggestions.length

  const replaceSuggestion = (updated) =>
    setSummary((s) => (s?.suggestions ? { ...s, suggestions: s.suggestions.map((x) => (x.id === updated.id ? updated : x)) } : s))

  const footer = (
    <>
      {notice && <span className={`ai-notice ${notice.ok ? '' : 'bad'}`} role="status">{notice.text}</span>}
      {busy && <span className="ai-notice" role="status">대화를 읽는 중이에요 · 5~10초</span>}
      <button type="button" className={summary ? 'btn' : 'btn btn-primary'} onClick={summarize}
        disabled={busy || summary === undefined}>
        {summary ? <><Icon name="restore" size={14} /> 새 메시지까지 다시 요약</> : '요약하기'}
      </button>
    </>
  )

  return (
    <Modal title="AI 요약" onClose={onClose} footer={footer} width={680}>
      {summary === undefined && <p className="muted">불러오는 중…</p>}
      {summary === null && loadFailed && (
        <div className="ai-empty">
          <strong>지난 요약을 불러오지 못했어요</strong>
          <p className="muted small">잠시 뒤 다시 열거나, 아래에서 새로 요약해 보세요.</p>
        </div>
      )}
      {summary === null && !loadFailed && (
        <div className="ai-empty">
          <strong># {roomName} 방은 아직 요약한 적이 없어요</strong>
          <p className="muted small">최근 메시지 100개를 읽고 결정된 것, 논의 중인 일, 부탁받은 일, 보드에 올릴 할 일을 나눠 드려요.</p>
        </div>
      )}
      {summary && (
        <div className="ai-summary">
          <p className="ai-day num">{formatDay(summary.createdAt)} · # {roomName} 메시지 {summary.messageCount}개 요약</p>

          <article className="ai-msg">
            <div className="ai-msg-gutter"><span className="ai-avatar" aria-hidden="true">AI</span></div>
            <div className="ai-msg-body">
              <div className="ai-msg-meta">
                <b>AI 요약</b>
                <time className="num">{formatTime(summary.createdAt)}</time>
              </div>

              {empty && <p className="ai-bubble ai-bubble-text">이번 대화에서는 따로 정리할 내용을 찾지 못했어요.</p>}

              <Bubble icon="checkCircle" tone="good" title="결정된 것" items={summary.decided} />
              <Bubble icon="chat" tone="warn" title="논의 중인 일" items={summary.discussing} />

              {summary.requests.length > 0 && (
                <div className="ai-bubble">
                  <p className="ai-bubble-title"><Icon name="at" size={14} /> 부탁한 일 <span className="num">{summary.requests.length}</span></p>
                  <ul className="ai-lines">
                    {summary.requests.map((r, i) => {
                      const toMe = r.to === meName
                      return (
                        <li key={i}>
                          <span className="ai-who">{r.by}<Icon name="arrowRight" size={11} />{toMe ? <span className="mention">@{r.to}</span> : r.to}</span>
                          {r.content}
                        </li>
                      )
                    })}
                  </ul>
                </div>
              )}

              {summary.suggestions.length > 0 && (
                <div className="ai-bubble is-card">
                  <p className="ai-bubble-title"><Icon name="sparkles" size={14} /> 할 일 제안 <span className="num">{summary.suggestions.length}</span></p>
                  <p className="ai-bubble-hint">보드에 추가하면 백로그에 카드가 생겨요</p>
                  <ul className="ai-suggestions">
                    {summary.suggestions.map((x) => (
                      <Suggestion key={x.id} teamId={teamId} suggestion={x} onChange={replaceSuggestion} />
                    ))}
                  </ul>
                </div>
              )}
            </div>
          </article>
        </div>
      )}
    </Modal>
  )
}

/** 말풍선 하나: 제목 줄 + 한 줄씩. 비어 있으면 그리지 않아요 */
function Bubble({ icon, tone, title, items }) {
  if (!items.length) return null
  return (
    <div className="ai-bubble">
      <p className={`ai-bubble-title is-${tone}`}><Icon name={icon} size={14} /> {title} <span className="num">{items.length}</span></p>
      <ul className="ai-lines">
        {items.map((t, i) => <li key={i}>{t}</li>)}
      </ul>
    </div>
  )
}

function Suggestion({ teamId, suggestion: s, onChange }) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  const decide = async (action) => {
    setBusy(true)
    setError('')
    try {
      onChange(await api(`/api/teams/${teamId}/ai-suggestions/${s.id}/${action}`, { method: 'POST' }))
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <li className={`ai-suggestion ${s.status.toLowerCase()}`}>
      <div className="ai-suggestion-main">
        <strong>{s.title}</strong>
        <span className="ai-suggestion-meta">
          <span><Icon name="user" size={12} /> {s.assigneeName ?? '담당자 없음'}</span>
          <span className="num"><Icon name="calendar" size={12} /> {s.dueDate ? formatDue(s.dueDate) : '마감 없음'}</span>
        </span>
        {s.reason && <span className="ai-reason">{s.reason}</span>}
        {error && <span className="ai-reason bad" role="alert">{error}</span>}
      </div>
      <div className="ai-suggestion-actions">
        {s.status === 'PENDING' && (
          <>
            <button type="button" className="btn btn-ghost btn-sm" disabled={busy} onClick={() => decide('reject')}>
              넘기기
            </button>
            <button type="button" className="btn btn-sm ai-add" disabled={busy} onClick={() => decide('accept')}>
              <Icon name="plus" size={13} /> 보드에 추가
            </button>
          </>
        )}
        {s.status === 'ACCEPTED' && (
          <>
            <span className="ai-badge good"><Icon name="check" size={12} /> 추가됨</span>
            <Link className="ai-link" to={`/teams/${teamId}/board`}>보드 보기</Link>
          </>
        )}
        {s.status === 'REJECTED' && <span className="ai-badge">안 넣음</span>}
      </div>
    </li>
  )
}

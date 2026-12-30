import { Suspense, lazy, useEffect, useLayoutEffect, useRef, useState } from 'react'
import { isMenuOff } from '../../teamMenus.js'
import Icon from '../../components/Icon.jsx'
import AssistantCard from './AssistantCard.jsx'
import useAssistant, { MAX_INPUT } from './useAssistant.js'
import { OPEN_TRIP_AI } from '../../pages/trip/planner/plannerLib.js'
import './assistant.css'

const EXAMPLES = ['내일 9시에 회의 예약', '이번 주 일정 알려줘', '다음 주 월요일까지 자료조사 넣어줘']
const TRAVEL_EXAMPLES = ['이번 주 일정 알려줘', '다음 주 금요일 종일 일정 넣어줘']

/** 팀에 맞는 예시 문장: 여행 팀이나 회의 메뉴를 끈 팀에는 회의 예시를 빼요 */
function examplesFor(team) {
  if (team.template === 'TRAVEL') return TRAVEL_EXAMPLES
  if (isMenuOff(team, 'meeting')) return EXAMPLES.filter((e) => !e.includes('회의'))
  return EXAMPLES
}
// 여행 팀만: 같은 창에서 [AI 추천] (여행 장소 추천) 으로 바꿀 수 있어요. 여행 화면 코드는 바꿀 때만 받아요
const TripAiChat = lazy(() => import('../../pages/trip/TripAiPanel.jsx'))
const MODE_KEY = 'orbit.assistant.mode'

function readMode() {
  try {
    return localStorage.getItem(MODE_KEY) === 'trip' ? 'trip' : 'assistant'
  } catch {
    return 'assistant'
  }
}

/**
 * 대화 창(features/dm/ChatDock) 안의 AI 비서. 버튼과 바깥 창은 ChatDock 이 그려요.
 * 팀이 있으면 늘 마운트돼 있고(대화 유지), active 일 때만 보여요.
 * AI 는 만들기·지우기·취소를 제안만 하고, 확인 카드에서 버튼을 눌러야 실제로 실행돼요.
 */
export default function AssistantHost({ team, userId, active, onBack, onClose, onTripChange }) {
  const teamId = team.id
  const [mode, setMode] = useState(readMode)
  const tripMode = team.template === 'TRAVEL' && mode === 'trip'
  // [AI 추천] 은 처음 볼 때 띄우고, 그 뒤로는 창을 닫거나 [AI 비서] 로 바꿔도 그대로 둬요 (기다리던 답과 쓰던 글이 남게)
  const [tripOpened, setTripOpened] = useState(null) // 띄운 팀 번호
  useEffect(() => {
    if (tripMode && active) setTripOpened(teamId)
  }, [tripMode, active, teamId])
  const changeMode = (next) => {
    setMode(next)
    try {
      localStorage.setItem(MODE_KEY, next)
    } catch {
      // 저장이 막혀 있어도 이번에는 그대로 써요
    }
  }
  const { messages, busy, send, retry, reset, settleAction } = useAssistant(teamId, userId)
  const [text, setText] = useState('')
  const inputRef = useRef(null)
  const logRef = useRef(null)
  const composing = useRef(false)

  // 팀이 바뀌면 입력창도 비워요 (대화는 훅이 비워요)
  useEffect(() => setText(''), [teamId, userId])

  // 여행 계획의 "AI 추천" 버튼으로 열면 [AI 추천] 으로
  useEffect(() => {
    const onTripAi = () => changeMode('trip')
    window.addEventListener(OPEN_TRIP_AI, onTripAi)
    return () => window.removeEventListener(OPEN_TRIP_AI, onTripAi)
  }, [])

  // [AI 추천] 은 바깥 창이 조금 커져요
  useLayoutEffect(() => onTripChange(tripMode), [tripMode, onTripChange])

  useEffect(() => {
    if (active) inputRef.current?.focus()
  }, [active, tripMode])

  useEffect(() => {
    const el = logRef.current
    if (el) el.scrollTop = el.scrollHeight
  }, [messages, busy, active])

  const submit = (value = text) => {
    if (send(value)) setText('')
  }

  const onKeyDown = (e) => {
    if (e.key !== 'Enter' || e.shiftKey) return
    if (e.nativeEvent.isComposing || composing.current || e.keyCode === 229) return
    e.preventDefault()
    submit()
  }

  return (
    <>
      <header className="as-head">
        {onBack && (
          <button type="button" className="as-icon-btn" onClick={onBack} title="대화 목록" aria-label="대화 목록">
            <Icon name="arrowLeft" size={17} />
          </button>
        )}
        <div className="as-head-text">
          <strong>{tripMode ? 'AI 추천' : 'AI 비서'}</strong>
          <span><Icon name="sparkles" size={12} /> {tripMode ? '여행 일정 짜기·장소 추천을 도와요' : '일정 질문과 일정·회의 관리를 도와요'}</span>
        </div>
        {!tripMode && (
          <button type="button" className="as-icon-btn" onClick={reset} disabled={!messages.length} title="새 대화" aria-label="새 대화">
            <Icon name="refresh" size={16} />
          </button>
        )}
        <button type="button" className="as-icon-btn" onClick={onClose} title="닫기" aria-label="닫기">
          <Icon name="close" size={17} />
        </button>
      </header>

      {team.template === 'TRAVEL' && (
        <div className="as-mode" role="group" aria-label="도우미 바꾸기">
          <button type="button" aria-pressed={!tripMode} className={tripMode ? '' : 'is-on'} onClick={() => changeMode('assistant')}>
            <Icon name="chat" size={14} /> AI 비서
          </button>
          <button type="button" aria-pressed={tripMode} className={tripMode ? 'is-on' : ''} onClick={() => changeMode('trip')}>
            <Icon name="map-pin" size={14} /> AI 추천
          </button>
        </div>
      )}

      {team.template === 'TRAVEL' && tripOpened === teamId && (
        // 한 번도 안 봤으면 띄우지 않아요 (창을 열지 않아도 여행 API 를 부르지 않게)
        <div className="as-trip" hidden={!tripMode}>
          <Suspense fallback={<p className="as-loading">불러오는 중…</p>}>
            <TripAiChat key={teamId} teamId={teamId} active={active && tripMode} />{/* 팀이 바뀌면 대화·진행 중 질문을 새로 시작해요 */}
          </Suspense>
        </div>
      )}
      {!tripMode && (
      <>
      <div className="as-log" ref={logRef} role="log" aria-live="polite" aria-busy={busy}>
        {messages.length === 0 && (
          <div className="as-empty">
            <p className="as-notice">질문과 일정 정보는 AI 서비스(Claude)로 보내져 답을 만들어요. 비밀번호 같은 민감한 내용은 적지 마세요.</p>
            <p>이렇게 물어보세요</p>
            {examplesFor(team).map((ex) => (
              <button key={ex} type="button" className="as-chip" disabled={busy} onClick={() => submit(ex)}>{ex}</button>
            ))}
          </div>
        )}
        {messages.map((m) => (
          <div key={m.id} className={`as-msg is-${m.role}`}>
            <div className="as-bubble">{m.text}</div>
            {m.failed && (
              <div className="as-fail" role="alert">
                <span>{m.error}</span>
                <button type="button" className="as-link" onClick={() => retry(m.id)} disabled={busy}>다시 보내기</button>
              </div>
            )}
            {m.actions?.map((a) => (
              <AssistantCard key={a.id} action={a} teamId={m.teamId} currentTeamId={teamId} onSettle={(r) => settleAction(m.id, a.id, r)} />
            ))}
          </div>
        ))}
        {busy && <div className="as-msg is-assistant"><div className="as-bubble as-typing" aria-label="답하는 중">답하는 중…</div></div>}
      </div>

      <form className="as-input" onSubmit={(e) => { e.preventDefault(); submit() }}>
        <textarea
          ref={inputRef}
          value={text}
          rows={1}
          maxLength={MAX_INPUT}
          placeholder="AI 비서에게 물어보기"
          aria-label="AI 비서에게 보낼 말"
          onChange={(e) => setText(e.target.value)}
          onKeyDown={onKeyDown}
          onCompositionStart={() => { composing.current = true }}
          onCompositionEnd={() => { composing.current = false }}
        />
        <button type="submit" className="as-send" disabled={busy || !text.trim()} aria-label="보내기" title="보내기">
          <Icon name="send" size={16} />
        </button>
      </form>
      </>
      )}
    </>
  )
}

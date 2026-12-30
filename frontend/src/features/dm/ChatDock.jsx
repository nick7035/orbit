import { useCallback, useEffect, useRef, useState } from 'react'
import Icon from '../../components/Icon.jsx'
import AssistantHost from '../assistant/AssistantHost.jsx'
import { useScreenShared } from '../meeting/meetingSession.js'
import { useWorkspace } from '../../components/AppShell.jsx'
import DmConversation from './DmConversation.jsx'
import DmList from './DmList.jsx'
import {
  clearRequest, dismissPreview, getLastView, onDm, openDm, setDmTeam, setLastView, startDm, useDm,
} from './dmStore.js'
import { OPEN_TRIP_AI } from '../../pages/trip/planner/plannerLib.js'
import './dm.css'

const PANEL_ID = 'chat-panel'
const LIST = { kind: 'list' }
const AI = { kind: 'ai' }
// 이것들이 열려 있으면 Esc 는 그쪽이 먼저예요
const ESC_FIRST = '.modal-backdrop, .ws-switch-pop, .ws-nav-pop, .ctx-menu, .notif-panel, .pres-panel, .mt-bar-menu, .img-viewer'

/**
 * 오른쪽 아래 대화 버튼과 창. 창 안에서 목록 / AI 비서 / 한 사람과의 대화를 바꿔 봐요.
 * 1:1 대화는 지금 고른 프로젝트(team)의 사람·기록만 보여요. 프로젝트를 바꾸면 목록으로 돌아가요.
 * 1:1 이 꺼져 있거나 아직 모르면(ready 가 아님) 팀 화면에서 AI 비서만 열어요.
 */
export default function ChatDock({ team, teamsLoading, userId, showAssistant, foreignRoute }) {
  const dm = useDm()
  const sharing = useScreenShared()
  const { teams, selectTeam } = useWorkspace() ?? {}
  const ready = dm.ready === true
  const [open, setOpen] = useState(false)
  const [view, setView] = useState(() => getLastView() ?? LIST)
  const [trip, setTrip] = useState(false)
  const [focusKey, setFocusKey] = useState(0)
  const buttonRef = useRef(null)
  const moving = useRef(0) // 프로젝트를 옮기는 중인 요청

  const aiUsable = !!team && !foreignRoute
  const canShow = ready || showAssistant
  const isOpen = open && canShow
  const shown = !ready ? AI : view.kind === 'ai' && !aiUsable ? LIST : view
  const aiActive = isOpen && shown.kind === 'ai'

  useEffect(() => startDm(userId), [userId])

  // 지금 프로젝트를 알려 주고, 바뀌면 보던 대화를 닫고 목록으로 (다른 프로젝트 대화가 보이지 않게)
  const teamId = team?.id ?? null
  const firstTeam = useRef(true)
  useEffect(() => {
    setDmTeam(teamId)
    if (firstTeam.current) {
      firstTeam.current = false
      return
    }
    setView((v) => (v.kind === 'person' ? LIST : v))
  }, [teamId])

  useEffect(() => {
    if (!canShow) setOpen(false)
  }, [canShow])

  useEffect(() => {
    if (ready) setLastView(view)
  }, [view, ready])

  // 다른 곳(접속 목록·우클릭 메뉴·미리보기)에서 연 대화
  useEffect(() => {
    if (!dm.request) return
    const { id, name, seq, team: from } = dm.request
    if (from !== dm.team) {
      // 다른 프로젝트에서 온 알림: 그 프로젝트로 옮기면 dm.team 이 바뀌어 여기로 다시 와요
      if (moving.current === seq) return
      moving.current = seq
      if (teams?.some((t) => t.id === from)) {
        selectTeam(from)
        return
      }
      setView(LIST) // 그사이 나간 프로젝트예요. 지금 프로젝트의 다른 대화를 열지 않아요
    } else {
      setView({ kind: 'person', peer: { id, name } })
      setFocusKey(seq)
    }
    setOpen(true)
    clearRequest()
  }, [dm.request, dm.team, teams, selectTeam])

  // 여행 계획의 "AI 추천" 버튼: 이 창을 AI 추천으로 열어요 (AssistantHost 도 같은 신호로 [AI 추천] 으로 바꿔요)
  useEffect(() => {
    const onTripAi = () => {
      setView(AI)
      setOpen(true)
    }
    window.addEventListener(OPEN_TRIP_AI, onTripAi)
    return () => window.removeEventListener(OPEN_TRIP_AI, onTripAi)
  }, [])

  // 보던 대화를 숨기면 (다른 탭에서도) 목록으로
  useEffect(() => onDm((event) => {
    if (event.type !== 'HIDDEN') return
    setView((v) => (v.kind === 'person' && v.peer.id === event.peerId ? LIST : v))
  }), [])

  // 닫히면(열려 있다가 false) 버튼으로 포커스를 돌려요
  const wasOpen = useRef(false)
  useEffect(() => {
    if (wasOpen.current && !isOpen) buttonRef.current?.focus()
    wasOpen.current = isOpen
  }, [isOpen])

  // Esc: 캡처 단계에서 받아요
  useEffect(() => {
    if (!isOpen) return undefined
    const onKey = (e) => {
      if (e.key !== 'Escape' || e.defaultPrevented) return
      if (document.querySelector(ESC_FIRST)) return
      e.preventDefault()
      e.stopPropagation()
      setOpen(false)
    }
    window.addEventListener('keydown', onKey, true)
    return () => window.removeEventListener('keydown', onKey, true)
  }, [isOpen])

  const close = useCallback(() => setOpen(false), [])
  // 1:1 대화는 계정 이름이에요. 프로젝트 화면에서 열면 프로젝트 이름이 넘어와서, 서버가 알려 준 이름으로 바꿔요
  const renamePeer = useCallback((id, name) => {
    setView((v) => (v.kind === 'person' && v.peer.id === id && v.peer.name !== name ? { ...v, peer: { id, name } } : v))
  }, [])
  const back = () => setView(LIST)

  // 안 읽은 것이 있으면 목록, 없으면 마지막에 보던 것
  const openPanel = () => {
    if (!ready) setView(AI)
    else if (dm.unread > 0 || elsewhere) setView(LIST) // 다른 프로젝트 것은 목록 아래에 있어요
    setOpen(true)
  }

  const elsewhere = ready && !!dm.others?.some((u) => u.count > 0)
  const preview = ready && dm.preview
  const label = shown.kind === 'ai' ? (trip ? 'AI 추천' : 'AI 비서')
    : shown.kind === 'person' ? `1:1 대화 · ${shown.peer.name}` : team ? `대화 · ${team.name}` : '대화'
  const panelClass = `as-panel dm-panel${shown.kind === 'ai' ? ' is-ai' : ''}${shown.kind === 'ai' && trip ? ' is-trip' : ''}`

  return (
    <>
      <div className="dm-live" role="status" aria-live="polite">
        {preview && (
          <button type="button" key={preview.id} className="dm-preview"
            onClick={() => { dismissPreview(); openDm(preview.peer) }}>
            {/* 화면 공유 중에는 이름과 내용을 그리지 않아요 */}
            {sharing ? <b>새 메시지</b> : <><b>{preview.peer.name}</b><span>{preview.text}</span></>}
          </button>
        )}
      </div>

      {!isOpen && canShow && (
        <button ref={buttonRef} type="button" className="as-fab" aria-label="대화" title="대화" aria-expanded={false}
          aria-controls={PANEL_ID} aria-describedby={ready && (dm.unread > 0 || elsewhere) ? 'dm-unread' : undefined} onClick={openPanel}>
          <Icon name="chat" size={26} />
          {ready && dm.unread > 0 && (
            <>
              <span className="dm-badge num" aria-hidden="true">{dm.unread > 99 ? '99+' : dm.unread}</span>
              <span id="dm-unread" className="sr-only">안 읽은 메시지 {dm.unread}개</span>
            </>
          )}
          {elsewhere && !dm.unread && (
            <>
              <span className="dm-badge is-dot" aria-hidden="true" />
              <span id="dm-unread" className="sr-only">다른 프로젝트에 안 읽은 메시지가 있어요</span>
            </>
          )}
        </button>
      )}

      {/* 닫혀 있을 때도 남겨 둬요: AI 비서의 대화와 확인 카드가 유지돼요. 겹침 규칙이 보는 as-panel 은 열렸을 때만 */}
      <section id={PANEL_ID} className={isOpen ? panelClass : 'dm-closed'} hidden={!isOpen}
        role={isOpen ? 'dialog' : undefined} aria-label={isOpen ? label : undefined}>
        {team && (
          <div className="dm-ai" hidden={!aiActive}>
            <AssistantHost team={team} userId={userId} active={aiActive} onBack={ready ? back : undefined}
              onClose={close} onTripChange={setTrip} />
          </div>
        )}
        {isOpen && shown.kind === 'list' && (
          <DmList team={team} teamsLoading={teamsLoading} aiUsable={aiUsable} onClose={close}
            onOpenAi={() => setView(AI)} onOpenPerson={(p) => setView({ kind: 'person', peer: { id: p.id, name: p.name } })} />
        )}
        {isOpen && shown.kind === 'person' && (
          <DmConversation key={`${teamId}:${shown.peer.id}`} peer={shown.peer} userId={userId} focusKey={focusKey}
            onBack={back} onClose={close} onPeerName={renamePeer} />
        )}
      </section>
    </>
  )
}

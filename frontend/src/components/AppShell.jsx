import { createContext, Fragment, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react'
import { Link, useLocation, useNavigate } from 'react-router-dom'
import { api } from '../api.js'
import { logout, useLoginUser } from '../auth.js'
import { ensureConnectedAs } from '../realtime.js'
import { loadAvatars } from '../avatars.js'
import NotificationBell from '../features/notification/NotificationBell.jsx'
import OnlinePanel from '../features/presence/OnlinePanel.jsx'
import { startAwayReporter } from '../features/presence/presence.js'
import MeetingHost from '../features/meeting/MeetingHost.jsx'
import ChatDock from '../features/dm/ChatDock.jsx'
import { useMeetingSession } from '../features/meeting/meetingSession.js'
import { hasUnsentRecording } from '../features/meeting/recordingUploads.js'
import useMarketUnread from '../features/market/common/useMarketUnread.js'
import { useTeamChatUnread } from '../features/chat/chatUnread.js'
import { setChatNotifyOpener } from '../features/chat/chatDesktopNotify.js'
import { useTeamLiveMeetings } from '../features/meeting/liveMeetings.js'
import AppContextMenu, { menuScope } from './AppContextMenu.jsx'
import { DesktopMenuButton } from './DesktopChrome.jsx'
import DesktopDownloads from './DesktopDownloads.jsx'
import OrbitLogo from './OrbitLogo.jsx'
import Avatar from './Avatar.jsx'
import TeamScope from './TeamScope.jsx'
import TeamAvatar from './TeamAvatar.jsx'
import Icon from './Icon.jsx'
import { leaderText, roleLabel } from '../pages/team/roles.js'
import { rememberTravelTeams } from '../teamWording.js'
import { findMenu, isFixedMenu, isMenuOff, isPersonalOut, sidebarKey, sidebarMenus, spaceText, usesTripPlan, visibleMenus } from '../teamMenus.js'
import { guardLeave } from '../navGuard.js'
import './app-shell.css'
import ThemeToggle from './ThemeToggle.jsx'
import { confirmLogout } from './askLogout.js'
import useMedia from '../useMedia.js'
import { APP_HOME, openCommunity, openMarket } from '../paths.js'
import PersonalSpaceButton from '../pages/team/PersonalSpaceButton.jsx'
import ArchivedBar from './ArchivedBar.jsx'

const ACTIVE_TEAM_KEY = 'orbit.homeDashboardTeam'
const TEAMS_CHANGED_EVENT = 'orbit:teams-changed'

const ShellContext = createContext({
  teams: null,
  activeTeam: null,
  activeTeamId: null,
  selectTeam: () => {},
  reloadTeams: () => {},
  planSlot: null, // 여행 계획 목차가 붙는 사이드바 자리
  closeMenu: () => {},
})

export function useWorkspace() {
  return useContext(ShellContext)
}

export function notifyTeamsChanged() {
  window.dispatchEvent(new CustomEvent(TEAMS_CHANGED_EVENT))
}

function readSavedTeamId() {
  try {
    return localStorage.getItem(ACTIVE_TEAM_KEY)
  } catch {
    return null
  }
}

function saveTeamId(id) {
  try {
    if (id != null) localStorage.setItem(ACTIVE_TEAM_KEY, String(id))
    else localStorage.removeItem(ACTIVE_TEAM_KEY)
  } catch {
    // 저장이 막힌 환경에서도 현재 세션에서는 동작해요
  }
}

// 사이드바 묶음(팀 공간·Orbit 서비스) 접힘 상태. 새로 고쳐도 그대로예요
const FOLD_KEY = 'orbit.nav.folded'

function readFolded() {
  try {
    return JSON.parse(localStorage.getItem(FOLD_KEY)) ?? {}
  } catch {
    return {}
  }
}

function saveFolded(folded) {
  try {
    localStorage.setItem(FOLD_KEY, JSON.stringify(folded))
  } catch {
    // 저장이 막혀도 지금 화면에서는 접혀요
  }
}

// 사이드바를 아이콘만 남기고 접었는지. 새로 고쳐도 그대로예요
const RAIL_KEY = 'orbit.nav.rail'

function readRail() {
  try {
    return localStorage.getItem(RAIL_KEY) === '1'
  } catch {
    return false
  }
}

function saveRail(on) {
  try {
    localStorage.setItem(RAIL_KEY, on ? '1' : '0')
  } catch {
    // 저장이 막혀도 지금 화면에서는 접혀요
  }
}

/** 묶음 제목 줄: 누르면 아래 메뉴를 접고 펴요 (팀 전환 버튼과 같은 화살표) */
function NavGroup({ label, open, onToggle, gap }) {
  return (
    <button
      type="button"
      className={`ws-nav-group ws-nav-fold${gap ? ' ws-nav-group-gap' : ''}`}
      aria-expanded={open}
      onClick={onToggle}
      title={open ? `${label} 접기` : `${label} 펼치기`}
    >
      <span>{label}</span>
      <Icon name="chevronDown" size={14} className="ws-nav-fold-caret" />
    </button>
  )
}

function parseTeamRoute(pathname) {
  const m = pathname.match(/^\/teams\/(\d+)\/(board|docs|chat|cloud|calendar|code|meeting|reports|contribution|settings|dashboard|itinerary|places|map|expenses|packing|favorites|photos)/)
  if (!m) return { routeTeamId: null, section: null }
  return { routeTeamId: Number(m[1]), section: m[2] }
}

export default function AppShell({ children }) {
  const user = useLoginUser()
  const location = useLocation()
  const marketUnread = useMarketUnread()
  const onTeamScreen = location.pathname === APP_HOME || /^\/teams\/\d+(\/|$)/.test(location.pathname)
  const navigate = useNavigate()

  const [teams, setTeams] = useState(null) // null: 아직 못 받았어요 (빈 목록과 달라요)
  const [teamsError, setTeamsError] = useState('')
  const [selectedId, setSelectedId] = useState(() => {
    const saved = Number(readSavedTeamId())
    return Number.isFinite(saved) && saved > 0 ? saved : null
  })
  const [switcherOpen, setSwitcherOpen] = useState(false)
  const [mobileOpen, setMobileOpen] = useState(false)
  const [planSlot, setPlanSlot] = useState(null)
  const closeMenu = useCallback(() => setMobileOpen(false), [])
  const switcherRef = useRef(null)
  const [menuKey, setMenuKey] = useState(null) // "…" 팝오버가 열린 메뉴
  const [menuError, setMenuError] = useState('')
  const menuRef = useRef(null)
  const [folded, setFolded] = useState(readFolded)
  const toggleFold = (key) => setFolded((f) => {
    const next = { ...f, [key]: !f[key] }
    saveFolded(next)
    return next
  })

  // 좁은 화면(960px 이하)의 사이드바는 옆에서 나오는 서랍이라 접지 않아요
  const wide = useMedia('(min-width: 961px)')
  const [railOn, setRailOn] = useState(readRail)
  const rail = railOn && wide
  const toggleRail = () => {
    saveRail(!railOn)
    setRailOn(!railOn)
    setSwitcherOpen(false)
    setMenuKey(null)
  }
  // 접으면 글자가 안 보여서, 마우스를 올리면 이름이 나와요
  const tip = (label) => (rail ? label : undefined)

  const meetingSession = useMeetingSession()
  // 회의에서 나가지거나 녹음이 사라지면 그것도 알려요
  const signOut = async () => {
    if (await confirmLogout([
      meetingSession && '참여 중인 회의에서도 나가요.',
      hasUnsentRecording() && '아직 다 올리지 못한 녹음은 사라져요.',
    ])) logout()
  }
  const { routeTeamId, section } = parseTeamRoute(location.pathname)
  const isFullHeight = section === 'chat' || section === 'docs' || section === 'cloud' || section === 'meeting' || section === 'code' || section === 'calendar'

  // 늦게 온 응답(앞 요청·다른 계정)이 새 목록을 덮지 않게 마지막 요청만 받아요
  const teamsSeq = useRef(0)
  const teamsOwner = useRef(user?.id) // 지금 목록이 누구 것인지
  const reloadTeams = useCallback(() => {
    const seq = ++teamsSeq.current
    setTeamsError('')
    if (teamsOwner.current !== user?.id) {
      // 계정이 바뀌었으면 앞 사람의 팀이 잠깐이라도 보이지 않게 비워요
      teamsOwner.current = user?.id
      setTeams(null)
      setSelectedId(null)
    }
    if (!user) return
    api('/api/teams')
      .then((list) => {
        if (seq !== teamsSeq.current) return
        rememberTravelTeams(list)
        setTeams(list)
        setSelectedId((prev) => {
          if (routeTeamId && list.some((t) => t.id === routeTeamId)) return routeTeamId
          if (prev && list.some((t) => t.id === prev)) return prev
          const saved = Number(readSavedTeamId())
          // 보관한 팀(끝난 외주 등)은 기본으로 고르지 않아요
          const found = list.find((t) => t.id === saved) ?? list.find((t) => !t.archivedAt) ?? list[0]
          return found ? found.id : null
        })
      })
      // 못 받았다고 "팀이 없어요"로 보이면 안 돼요. 받아 둔 목록이 있으면 그대로 두고, 없으면 다시 시도하게 해요
      .catch((e) => seq === teamsSeq.current && setTeamsError(e.message))
    // 비밀번호를 바꿔 출입증만 새로 받은 때는 다시 불러오지 않게 id 만 봐요
  }, [user?.id, routeTeamId])

  useEffect(() => {
    reloadTeams()
  }, [reloadTeams])

  useEffect(() => {
    if (user) ensureConnectedAs(user.id)
  }, [user?.id])

  // 10분 동안 움직임이 없으면 팀원들에게 "자리 비움"으로 보여요
  useEffect(() => (user ? startAwayReporter() : undefined), [user?.id])

  useEffect(() => {
    loadAvatars({ force: true })
  }, [user?.id])

  useEffect(() => {
    const onChanged = () => {
      reloadTeams()
      loadAvatars({ force: true }) // 팀이 바뀌면 같은 팀 사람도 바뀌어요
    }
    window.addEventListener(TEAMS_CHANGED_EVENT, onChanged)
    return () => window.removeEventListener(TEAMS_CHANGED_EVENT, onChanged)
  }, [reloadTeams])

  // 주소의 팀이 내 팀 목록에 없어요 (남의 팀·없는 팀 주소)
  const foreignRoute = !!routeTeamId && !!teams && !teams.some((t) => t.id === routeTeamId)

  // 주소에 팀 번호가 있으면 현재 활성 팀으로 동기화해요. 팀 목록을 받아 내 팀인 걸 확인한 뒤에요
  const myRoute = !!teams?.some((t) => t.id === routeTeamId)
  useEffect(() => {
    if (myRoute) {
      setSelectedId(routeTeamId)
      saveTeamId(routeTeamId)
    }
  }, [routeTeamId, myRoute])

  // 라우트가 바뀌면 모바일 드로어와 팀 전환기 닫기
  useEffect(() => {
    setMobileOpen(false)
    setSwitcherOpen(false)
    setMenuKey(null)
    setMenuError('')
  }, [location.pathname])

  // 메뉴 옵션 팝오버 외부 클릭 / Esc 닫기
  useEffect(() => {
    if (!menuKey) return
    const onDown = (e) => {
      if (menuRef.current && !menuRef.current.contains(e.target)) setMenuKey(null)
    }
    const onKey = (e) => {
      if (e.key === 'Escape') setMenuKey(null)
    }
    document.addEventListener('mousedown', onDown)
    document.addEventListener('keydown', onKey)
    return () => {
      document.removeEventListener('mousedown', onDown)
      document.removeEventListener('keydown', onKey)
    }
  }, [menuKey])

  // 팀 전환기 외부 클릭 / Esc 닫기
  useEffect(() => {
    if (!switcherOpen) return
    const onDown = (e) => {
      if (switcherRef.current && !switcherRef.current.contains(e.target)) setSwitcherOpen(false)
    }
    const onKey = (e) => {
      if (e.key === 'Escape') setSwitcherOpen(false)
    }
    document.addEventListener('mousedown', onDown)
    document.addEventListener('keydown', onKey)
    return () => {
      document.removeEventListener('mousedown', onDown)
      document.removeEventListener('keydown', onKey)
    }
  }, [switcherOpen])

  // 남의 팀 주소면 사이드바는 내 팀(고르던 팀, 없으면 첫 팀)을 가리켜요
  const activeTeamId = foreignRoute
    ? (teams.find((t) => t.id === selectedId) ?? teams[0])?.id ?? null
    : routeTeamId ?? selectedId ?? teams?.[0]?.id ?? null
  const activeTeam = useMemo(
    () => teams?.find((t) => t.id === activeTeamId) ?? null,
    [teams, activeTeamId],
  )

  // 활성 팀 채팅의 안 읽은 메시지 수 (실시간, 새로고침 없이)
  const chatUnread = useTeamChatUnread(activeTeamId, user?.id, activeTeam?.name)
  // 팀 대화 브라우저 알림을 누르면 그 팀의 그 대화방으로 가요
  useEffect(() => {
    setChatNotifyOpener((teamId, roomId) => navigate(`/teams/${teamId}/chat?room=${roomId}`))
    return () => setChatNotifyOpener(null)
  }, [navigate])
  const liveMeetings = useTeamLiveMeetings(activeTeamId, user?.id)

  // 고른 팀만 바꿔요 (화면 이동 없이)
  const pickTeam = useCallback((teamId) => {
    setSelectedId(teamId)
    saveTeamId(teamId)
    setSwitcherOpen(false)
  }, [])
  const selectTeam = useCallback(
    (teamId) => guardLeave(() => {
      pickTeam(teamId)
      // 팀 메뉴가 아닌 화면(내 팀 관리·내 정보 등)에서 고르면 그 팀의 대시보드로
      if (!section && location.pathname !== APP_HOME) navigate(APP_HOME)
      else if (section && section !== 'dashboard') {
        // 여행 팀 ↔ 일반 팀은 메뉴가 달라요. 새 팀에 없는 메뉴면 그 팀의 첫 메뉴로 가요
        const target = teams?.find((t) => t.id === teamId)
        const menus = target ? visibleMenus(target) : []
        const next = !target || menus.some((m) => m.key === section) ? section : menus[0]?.key ?? 'board'
        navigate(`/teams/${teamId}/${next}`)
      }
    }),
    [navigate, section, teams, pickTeam, location.pathname],
  )

  // 나에게만 숨기기 (다시 보이기는 팀 설정 → 메뉴에서)
  const hideMenu = (key) => {
    const hidden = [...new Set([...(activeTeam?.hiddenMenus ?? []), key])]
    setMenuKey(null)
    setMenuError('')
    api(`/api/teams/${activeTeamId}/menus/hidden`, { method: 'PUT', body: JSON.stringify({ hidden }) })
      .then(reloadTeams)
      .catch((e) => setMenuError(e.message))
  }

  const offMenu = !foreignRoute && isMenuOff(activeTeam, section) ? findMenu(section) : null

  const ctx = useMemo(
    () => ({ teams, teamsError, activeTeam, activeTeamId, selectTeam, reloadTeams, planSlot, closeMenu }),
    [teams, teamsError, activeTeam, activeTeamId, selectTeam, reloadTeams, planSlot, closeMenu],
  )

  const isPath = (target) => location.pathname === target
  // 보관한 팀은 세지 않아요 (내 팀 관리 화면의 숫자와 같게)
  const activeTeamCount = (teams ?? []).filter((t) => !t.archivedAt).length
  // 전환 목록: 보관한 팀은 숨겨요 (지금 보고 있는 것은 남겨요)
  const listed = (teams ?? []).filter((t) => !t.archivedAt || t.id === activeTeamId)

  // 팀 우클릭 메뉴 (팀 전환기·팀 목록)
  const teamMenuItems = (t) => {
    // 팀을 고르고 그 화면으로 한 번만 옮겨요 (selectTeam 의 이동과 겹쳐 기록이 두 번 쌓이지 않게)
    const go = (path) => guardLeave(() => {
      setSwitcherOpen(false)
      if (t.id !== activeTeamId) pickTeam(t.id)
      navigate(path)
    })
    return [
      { key: 'board', label: '할 일 보드 열기', icon: 'board', onSelect: () => go(`/teams/${t.id}/board`) },
      // 개인 공간에는 팀 대화가 없어요
      !t.personal && { key: 'chat', label: '팀 대화 열기', icon: 'chat', onSelect: () => go(`/teams/${t.id}/chat`) },
      { key: 'settings', label: spaceText(t, '팀 설정', '개인 공간 설정'), icon: 'settings', onSelect: () => go(`/teams/${t.id}/settings`) },
    ].filter(Boolean)
  }
  // 1:1 대화가 꺼져 있을 때의 대화(AI 비서) 버튼: 대시보드(/)와 팀 화면(/teams/:id/...)에서만, 이 팀의 회의실을 보는 중에는 숨겨요.
  // 1:1 이 켜져 있으면 버튼은 모든 화면에 보여요 (ChatDock)
  const inMeetingRoom = section === 'meeting' && !!meetingSession && String(meetingSession.teamId) === String(activeTeam?.id)
  const showAssistant = !!activeTeam && !foreignRoute && !inMeetingRoom && !!user && onTeamScreen
  // 팀원 접속 상태 버튼: 팀 화면에서만 (팀 밖에서는 누구를 셀지 정할 수 없어서 숨겨요)
  // 개인 공간은 나 혼자라 보여 줄 팀원이 없어요
  const showPresence = !!activeTeam && !activeTeam.personal && !foreignRoute && !!user && onTeamScreen
  // 팀 화면의 범위 (사진 저장소 등). 마켓·내 정보 같은 팀 밖 화면에서도 activeTeam 은 남아 있어서 따로 정해요
  const scopedTeamId = onTeamScreen && !foreignRoute ? activeTeam?.id ?? null : null
  // 팀마다 다른 프로필은 없앴어요: 어디서나 계정 이름
  const myName = user?.name

  return (
    <ShellContext.Provider value={ctx}>
      <div className={`ws-shell${rail ? ' is-rail' : ''}`}>
        {mobileOpen && (
          <div
            className="ws-backdrop"
            aria-hidden="true"
            onClick={() => setMobileOpen(false)}
          />
        )}

        <aside className={`ws-side${mobileOpen ? ' is-open' : ''}`} aria-label="워크스페이스 메뉴">
          <div className="ws-brand-row">
            <Link to={APP_HOME} className="ws-brand-link" aria-label="Orbit 홈">
              <OrbitLogo variant={rail ? 'mark' : 'lockup'} height={rail ? 25 : 23} />
            </Link>
            {!rail && <ThemeToggle />}
            {wide && (
              <button type="button" className="icon-btn ws-rail-btn" onClick={toggleRail}
                aria-expanded={!rail} aria-label={rail ? '사이드바 펼치기' : '사이드바 접기'} title={rail ? '사이드바 펼치기' : '사이드바 접기'}>
                <Icon name="chevronLeft" size={16} />
              </button>
            )}
          </div>

          {/* 팀 전환기 */}
          <div className="ws-switcher" ref={switcherRef}>
            {activeTeam ? (
              <button
                type="button"
                className="ws-team-btn"
                title={tip(activeTeam.name)}
                aria-expanded={switcherOpen}
                aria-haspopup="listbox"
                onClick={() => setSwitcherOpen((v) => !v)}
                ref={menuScope(() => ({
                  title: activeTeam.name,
                  items: [{ key: 'switch', label: '다른 팀으로 바꾸기', icon: 'users', onSelect: () => setSwitcherOpen(true) }, ...teamMenuItems(activeTeam)],
                }))}
              >
                <TeamAvatar name={activeTeam.name} size={34} />
                <span className="ws-team-text">
                  <strong>{activeTeam.name}</strong>
                  <span>
                    {activeTeam.personal ? '나만 쓰는 공간' : `${activeTeam.templateName ?? '팀'} · ${activeTeam.memberCount ?? 1}명`}
                  </span>
                </span>
                <Icon name="chevronDown" size={15} className="ws-team-caret" />
              </button>
            ) : teamsError ? (
              // 못 불러온 것뿐이라 '첫 팀 만들기' 를 보여 주면 팀이 없어진 줄 알아요
              <button type="button" className="ws-team-empty" title={tip('팀 목록 다시 불러오기')} onClick={() => reloadTeams()}>
                <Icon name="refresh" size={15} />
                <span>팀 목록 다시 불러오기</span>
              </button>
            ) : (
              <>
                <Link to="/teams/new" className="ws-team-empty" title={tip('첫 팀 만들기')}>
                  <Icon name="plus" size={15} />
                  <span>첫 팀 만들기</span>
                </Link>
                {!rail && <PersonalSpaceButton className="ws-team-empty" />}
              </>
            )}

            {switcherOpen && teams && (
              <div className="ws-switch-pop" role="listbox" aria-label="내 팀 선택">
                <div className="ws-switch-head">내 팀 전환 ({activeTeamCount})</div>
                <div className="ws-switch-list">
                  {/* 보관한 팀은 숨겨요 (지금 보고 있는 팀이면 남겨요). 내 팀 관리의 '지난 외주·보관한 팀' 에서 열어요 */}
                  {/* 보통 팀 먼저, 그다음 맡은 외주의 [외주] 팀. 맡긴 외주는 마켓에서 봐요 */}
                  {[...listed.filter((t) => !t.contractId), ...listed.filter((t) => t.contractId)].map((t, i, all) => (
                    <Fragment key={t.id}>
                    {t.contractId && !all[i - 1]?.contractId && <div className="ws-switch-head">외주 프로젝트</div>}
                    <button
                      type="button"
                      role="option"
                      aria-selected={t.id === activeTeamId}
                      className={`ws-switch-item${t.id === activeTeamId ? ' is-on' : ''}`}
                      onClick={() => selectTeam(t.id)}
                      ref={menuScope(() => ({
                        title: t.name,
                        items: [
                          t.id !== activeTeamId && { key: 'pick', label: '이 팀으로 바꾸기', icon: 'check', onSelect: () => selectTeam(t.id) },
                          ...teamMenuItems(t),
                        ],
                      }))}
                    >
                      <TeamAvatar name={t.name} size={26} />
                      <span className="ws-switch-name">
                        <b>{t.name}</b>
                        <small>{t.personal ? '나만 쓰는 공간' : `${roleLabel(t.myRole, t.template === 'TRAVEL')} · ${t.memberCount}명`}</small>
                      </span>
                      {t.id === activeTeamId && <Icon name="check" size={15} />}
                    </button>
                    </Fragment>
                  ))}
                </div>
                <div className="ws-switch-foot">
                  <Link to="/teams/new" className="ws-switch-action">
                    <Icon name="plus" size={14} /> 새 팀 만들기
                  </Link>
                  {/* 개인 공간(나만 쓰는 팀)이 아직 없을 때만 */}
                  {!teams.some((t) => t.personal) && <PersonalSpaceButton className="ws-switch-action" />}
                  <Link to="/teams" className="ws-switch-action">
                    <Icon name="users" size={14} /> 내 팀 관리
                  </Link>
                </div>
              </div>
            )}
          </div>

          {/* 1~3단계 팀 메뉴 */}
          <nav className="ws-nav" aria-label="팀 공간">
            <NavGroup label={spaceText(activeTeam, '팀 공간', '내 공간')} open={!folded.team} onToggle={() => toggleFold('team')} />
            {(rail || !folded.team) && (<>
            {/* 여행 팀은 여행 계획이 첫 화면이에요 (로그인 직후·로고도 여행 계획으로 가요, HomePage) */}
            {!usesTripPlan(activeTeam) && (
              <Link className="ws-nav-item" to={APP_HOME} title={tip('대시보드')} aria-current={isPath(APP_HOME) ? 'page' : undefined}>
                <Icon name="home" size={16} />
                <span>대시보드</span>
              </Link>
            )}

            {activeTeamId && (
              <>
                {sidebarMenus(activeTeam).map((m) => (
                  <div
                    key={m.key}
                    className={`ws-nav-row${menuKey === m.key ? ' is-open' : ''}`}
                    ref={menuKey === m.key ? menuRef : undefined}
                  >
                    <Link
                      className="ws-nav-item"
                      to={`/teams/${activeTeamId}/${m.key}`}
                      title={tip(m.label)}
                      aria-current={!foreignRoute && sidebarKey(activeTeam, section) === m.key ? 'page' : undefined}
                    >
                      <Icon name={m.icon} size={16} />
                      <span>{m.label}</span>
                      {m.key === 'meeting' && (meetingSession && !meetingSession.ended && !meetingSession.failed && String(meetingSession.teamId) === String(activeTeamId) ? (
                        <span className="ws-nav-live" title="회의 참여 중">
                          <span className="ws-nav-live-dot" aria-hidden="true" />참여중
                        </span>
                      ) : liveMeetings.length > 0 && (
                        // 내가 들어가 있지 않은 진행 중 회의가 있으면 (팀 대화의 안 읽은 수처럼) 눈에 띄게
                        <span
                          className="ws-nav-live is-ongoing"
                          title={liveMeetings.map((x) => `${x.title} · ${x.participants?.length ?? 0}명 참여 중`).join('\n')}
                          aria-label={`진행 중인 회의 ${liveMeetings.length}개`}
                        >
                          <span className="ws-nav-live-dot" aria-hidden="true" />진행 중{liveMeetings.length > 1 && <span className="num"> {liveMeetings.length}</span>}
                        </span>
                      ))}
                      {m.key === 'chat' && chatUnread > 0 && section !== 'chat' && (
                        <span className="ws-nav-count is-unread num" aria-label={`안 읽은 메시지 ${chatUnread}개`}>{chatUnread > 99 ? '99+' : chatUnread}</span>
                      )}
                    </Link>
                    {activeTeam && (
                      <button
                        type="button"
                        className="icon-btn ws-nav-more"
                        aria-label="메뉴 옵션"
                        aria-expanded={menuKey === m.key}
                        onClick={() => setMenuKey((v) => (v === m.key ? null : m.key))}
                      >
                        <Icon name="more" size={15} filled />
                      </button>
                    )}
                    {menuKey === m.key && (
                      <div className="ws-nav-pop">
                        {!isFixedMenu(m.key) && (
                          <button type="button" className="ws-nav-pop-item" onClick={() => hideMenu(m.key)}>
                            나에게만 숨기기
                          </button>
                        )}
                        <Link
                          className="ws-nav-pop-item"
                          to={`/teams/${activeTeamId}/settings?tab=menus`}
                          onClick={() => {
                            // 이미 팀 설정이면 주소 경로가 그대로라 직접 닫아요
                            setMenuKey(null)
                            setMobileOpen(false)
                          }}
                        >
                          메뉴 설정
                        </Link>
                      </div>
                    )}
                    {m.key === 'itinerary' && <div ref={setPlanSlot} />}
                  </div>
                ))}

                {menuError && <p className="bad small ws-menu-error" role="alert">{menuError}</p>}

                <Link
                  className="ws-nav-item"
                  to={`/teams/${activeTeamId}/settings`}
                  title={tip(spaceText(activeTeam, '팀 설정', '개인 공간 설정'))}
                  aria-current={!foreignRoute && section === 'settings' ? 'page' : undefined}
                >
                  <Icon name="settings" size={16} />
                  <span>{spaceText(activeTeam, '팀 설정', '개인 공간 설정')}</span>
                </Link>
              </>
            )}

            </>)}
            {(rail || !folded.team) && (
            <Link
              className="ws-nav-item"
              to="/teams"
              title={tip('내 팀 관리')}
              aria-current={isPath('/teams') || isPath('/teams/new') ? 'page' : undefined}
            >
              <Icon name="users" size={16} />
              <span>내 팀 관리</span>
              {activeTeamCount > 0 && <span className="ws-nav-count num">{activeTeamCount}</span>}
            </Link>
            )}

            {/* Orbit 서비스: 마켓·나의 스튜디오와 커뮤니티는 따로 떨어진 웹 페이지라 새 창으로 열어요 (Orbit 화면은 그대로) */}
            <NavGroup label="Orbit 서비스" gap open={!folded.market} onToggle={() => toggleFold('market')} />
            {(rail || !folded.market) && (
            <a
              className="ws-nav-item"
              href="/market"
              onClick={(e) => {
                e.preventDefault()
                openMarket()
              }}
              title={rail ? '마켓으로 가기 (새 창)' : '외주 마켓을 새 창으로 열어요'}
            >
              <Icon name="tag" size={16} />
              <span>마켓으로 가기</span>
              {marketUnread > 0 && (
                <span className="ws-nav-count is-alert num" aria-label={`안 읽은 마켓 메시지 ${marketUnread}개`}>
                  {marketUnread > 99 ? '99+' : marketUnread}
                </span>
              )}
              <Icon name="arrowUpRight" size={14} className="ws-nav-ext" />
            </a>
            )}
            {/* 커뮤니티도 Orbit 과 따로 떨어진 웹 페이지라 마켓처럼 새 창으로 열어요 */}
            {(rail || !folded.market) && (
            <a
              className="ws-nav-item"
              href="/community"
              onClick={(e) => {
                e.preventDefault()
                if (!openCommunity()) window.location.assign('/community')
              }}
              title={rail ? '커뮤니티 가기 (새 창)' : '커뮤니티를 새 창으로 열어요'}
            >
              <Icon name="grid" size={16} />
              <span>커뮤니티 가기</span>
              <Icon name="arrowUpRight" size={14} className="ws-nav-ext" />
            </a>
            )}
          </nav>

          {/* 사용자 푸터 */}
          {user && (
            <div className="ws-user-foot">
              <Link to="/me" className="ws-user-link" title={tip(myName)} aria-current={isPath('/me') ? 'page' : undefined}>
                <TeamScope teamId={scopedTeamId}>
                  <Avatar user={{ ...user, name: myName }} size="sm" />
                </TeamScope>
                <span className="ws-user-meta">
                  <b>{myName}</b>
                  <small>{user.email}</small>
                </span>
              </Link>
              <button
                type="button"
                className="icon-btn"
                onClick={signOut}
                aria-label="로그아웃"
                title="로그아웃"
              >
                <Icon name="logout" size={16} />
              </button>
            </div>
          )}
        </aside>

        <div className="ws-body">
          <header className="ws-topbar">
            <div className="ws-topbar-left">
              <button
                type="button"
                className="icon-btn ws-menu-btn"
                aria-label="메뉴 열기"
                onClick={() => setMobileOpen(true)}
              >
                <Icon name="menu" size={18} />
              </button>
            </div>

            {/* 화면이 위 막대에 도구를 끼워 넣는 자리 (예: 마켓 메시지의 대화방 색 고르기) */}
            <div className="ws-topbar-slot" id="ws-topbar-slot" />

            <div className="ws-topbar-right">
              {showPresence && (
                <TeamScope teamId={scopedTeamId}>
                  <OnlinePanel key={activeTeam.id} team={activeTeam} userId={user.id} />
                </TeamScope>
              )}
              {user && <NotificationBell key={user.id} userId={user.id} />}
              {!isPath('/teams/new') && (
                <Link className="btn btn-surface btn-sm ws-new-team-btn" to="/teams/new">
                  <Icon name="plus" size={14} /> 새 팀
                </Link>
              )}
              <DesktopMenuButton />
            </div>
          </header>

          {activeTeam?.archivedAt && !foreignRoute && (section || isPath(APP_HOME)) && <ArchivedBar key={activeTeam.id} team={activeTeam} onRestored={reloadTeams} />}
          <div className={`ws-content${isFullHeight && !offMenu ? ' is-full' : ''}`}>
            <TeamScope teamId={scopedTeamId}>
              {offMenu ? <MenuOffNotice team={activeTeam} menu={offMenu} /> : children}
            </TeamScope>
          </div>
          <MeetingHost />
          {user && (
            <ChatDock key={user.id} userId={user.id} team={activeTeam} teamsLoading={teams === null}
              showAssistant={showAssistant} foreignRoute={foreignRoute} />
          )}
        </div>
      </div>
      <AppContextMenu />
      <DesktopDownloads />
    </ShellContext.Provider>
  )
}

/** 팀에서 꺼 둔 메뉴의 주소로 들어왔을 때 */
function MenuOffNotice({ team, menu }) {
  // 개인 공간에 없는 메뉴(팀 대화 · 회의실 · 주간 리포트 · 기여도)를 주소로 바로 열었을 때
  if (isPersonalOut(team, menu.key)) {
    return (
      <main className="page">
        <section className="sheet empty-state">
          <h2>개인 공간에는 없는 기능이에요</h2>
          <p className="muted">‘{menu.label}’ 기능은 여럿이 함께 쓰는 팀에서 쓸 수 있어요</p>
          <Link className="btn btn-primary" to={`/teams/${team.id}/board`}>할 일 보드로 가기</Link>
        </section>
      </main>
    )
  }
  return (
    <main className="page">
      <section className="sheet empty-state">
        <h2>{spaceText(team, '이 기능은 팀에서 꺼져 있어요', '이 메뉴는 꺼져 있어요')}</h2>
        <p className="muted">{menu.label}</p>
        {team.myRole === 'LEADER' ? (
          <Link className="btn btn-primary" to={`/teams/${team.id}/settings?tab=menus`}>{spaceText(team, '팀 설정에서 켜기', '개인 공간 설정에서 켜기')}</Link>
        ) : (
          <p className="muted">{leaderText('팀장에게 켜 달라고 요청해 주세요', team.template === 'TRAVEL')}</p>
        )}
      </section>
    </main>
  )
}

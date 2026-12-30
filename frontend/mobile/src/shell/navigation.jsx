import { createContext, useCallback, useContext, useEffect, useRef, useState } from 'react'
import { Link, useBlocker, useLocation, useNavigate } from 'react-router-dom'
import { getLoginUser } from '../../../src/auth.js'
import Icon from '../../../src/components/Icon.jsx'
import Modal from '../../../src/components/Modal.jsx'
import TeamAvatar from '../../../src/components/TeamAvatar.jsx'

const Context = createContext(null)
export const useMobile = () => useContext(Context)
const hasPrevious = () => window.history.state?.idx > 0

export function Frame({ value, children, tabs }) {
  const { team, teams, select, unread, elsewhere, leavingUpload, user } = value
  // 올리기 시트의 기록을 그대로 두고, 막아 둔 이동만 이어 가거나 취소해요.
  const blocker = useBlocker(useCallback(() =>
    !!leavingUpload.current && getLoginUser()?.id === user.id, [leavingUpload, user.id]))
  const prompt = useRef(null)
  useEffect(() => {
    if (blocker.state !== 'blocked') {
      prompt.current = null
      return
    }
    // 확인창에서 한 번 더 뒤로 가면 올리기 화면에 남아요.
    if (prompt.current && prompt.current !== blocker) blocker.reset()
    prompt.current = blocker
  }, [blocker])
  function finishUpload() {
    leavingUpload.current = null
    prompt.current?.reset()
    prompt.current = null
  }
  const navigate = useNavigate()
  const { pathname, search, hash, state } = useLocation()
  const [entry, setEntry] = useState(null)
  const sheet = entry && state?.sheet === entry.id ? entry : null
  const pendingTeam = useRef(null)
  const current = useRef(state?.sheet)
  const exiting = useRef(null)
  const exitConversation = useCallback(to => {
    if (exiting.current) return
    leavingUpload.current?.()
    const { idx = 0, usr } = window.history.state ?? {}
    const steps = usr?.sheet ? 2 : 1
    // 바로 들어온 방에서 시트를 열었다면 먼저 시트를 빼고, 남은 방 기록을 목록으로 바꿔요.
    exiting.current = { from: window.location.pathname + window.location.search, to, replace: idx === 1 && steps === 2 }
    current.current = null
    if (idx > 0) navigate(-Math.min(idx, steps))
    else navigate(to, { replace: true })
  }, [navigate, leavingUpload])
  useEffect(() => {
    const exit = exiting.current
    if (!exit) return
    if (exit.from !== pathname + search) exiting.current = null
    else if (exit.replace && !state?.sheet) navigate(exit.to, { replace: true })
  }, [pathname, search, state, navigate])
  const here = pathname + search + hash
  function open(name, data) {
    if (current.current !== state?.sheet) return false
    const id = String(Date.now()) + name
    current.current = id
    setEntry({ id, name, data })
    navigate(here, { replace: !!state?.sheet, state: { ...state, sheet: id } })
    return true
  }
  function close() {
    // 요청을 기다리는 사이 뒤로 갔거나 다른 시트를 열었으면 그 화면을 닫지 않아요.
    if (!current.current || current.current !== state?.sheet) return
    if (!leavingUpload.current) current.current = null
    if (hasPrevious()) navigate(-1)
    else navigate(here, { replace: true, state: { ...state, sheet: null } })
  }
  useEffect(() => {
    current.current = state?.sheet
    if (state?.sheet && !sheet) close()
    if (!state?.sheet) {
      // 시트 기록을 먼저 빼야 팀이 바뀌어 새로 그린 화면에서 뒤로 한 번 더 가지 않아요.
      if (pendingTeam.current) select(pendingTeam.current)
      pendingTeam.current = null
      setEntry(null)
    }
    return () => { current.current = null }
  }, [state?.sheet])
  useEffect(() => {
    if (pathname !== '/m' || !team || value.created.current !== team.id) return
    value.created.current = null
    if (team.template !== 'SOLO' && canShowQr(team)) open('qr')
  }, [pathname, team])
  useEffect(() => () => entry?.resolve?.(false), [entry])
  function confirm(options) {
    return new Promise(resolve => {
      if (!open('confirm', options)) return resolve(false)
      setEntry(prev => ({ ...prev, resolve }))
    })
  }
  function tab(to) {
    if (pathname === to) return
    if (to === '/m') {
      if (state?.overHome && hasPrevious()) navigate(-1)
      else navigate(to, { replace: true })
    } else {
      const home = pathname === '/m'
      navigate(to, { replace: !home, state: { overHome: home || state?.overHome } })
    }
  }
  const items = [
    ['/m', 'home', '홈'],
    team && !team.personal && [`/m/t/${team.id}/chat`, 'chat', '대화', unread, elsewhere],
    team && [`/m/t/${team.id}/files`, 'folder', '파일'],
    ['/m/me', 'user', '내 정보'],
  ].filter(Boolean)
  return <Context.Provider value={{ ...value, sheet, open, close, confirm, exitConversation, finishUpload }}>
    {children}
    {tabs && <nav className="m-tabs" aria-label="아래 탭">
      {items.map(([to, icon, label, count, dot]) => <button key={to} className="m-plain"
        aria-current={pathname === to ? 'page' : undefined} onClick={() => tab(to)}>
        <Icon name={icon} size={22} /><span>{label}</span><Badge count={count} />
        {dot && !count && <span className="m-badge is-dot" role="img" aria-label="다른 팀에 안 읽은 1:1 대화가 있어요" />}
      </button>)}
    </nav>}
    {sheet?.name === 'teams' && <Modal title="팀 고르기" onClose={close}>
      <TeamList teams={teams} choose={t => { pendingTeam.current = t; close() }} />
      <TeamActions />
    </Modal>}
    {sheet?.name === 'confirm' && <Modal title={sheet.data.title} onClose={close}>
      {sheet.data.description}
      <button onClick={() => { sheet.resolve(true); close() }}>{sheet.data.confirmText}</button>
    </Modal>}
    {blocker.state === 'blocked' && <Modal title="올리기를 취소하고 나갈까요?" onClose={blocker.reset}>
      <button className="secondary" onClick={blocker.reset}>계속 올리기</button>
      <button onClick={() => {
        if (prompt.current !== blocker) return
        prompt.current = null
        leavingUpload.current?.()
        blocker.proceed()
      }}>나가기</button>
    </Modal>}
  </Context.Provider>
}

export function Badge({ count }) {
  return count > 0 ? <span className="m-badge">{count > 99 ? '99+' : count}</span> : null
}

export function TeamList({ teams, choose }) {
  const row = t => <button className="m-plain m-row" key={t.id} onClick={() => choose(t)}>
    <TeamAvatar name={t.name} imageUrl={t.imageUrl} size={32} />{t.name}
  </button>
  const archived = teams.filter(t => t.archivedAt)
  return <>
    {teams.filter(t => !t.archivedAt).map(row)}
    {!!archived.length && <details><summary>보관한 팀</summary>{archived.map(row)}</details>}
  </>
}

export function canShowQr(team) {
  return !team.personal && !team.archivedAt && team.contractId == null && ['LEADER', 'MANAGER'].includes(team.myRole)
}

export function TeamActions() {
  const { sheet } = useMobile()
  return <>
    <Link className="m-row" replace={!!sheet} to="/m/scan">QR 찍고 가입하기</Link>
    <Link className="m-row" replace={!!sheet} to="/m/new-team">새 팀 만들기</Link>
  </>
}

// over 는 제목 위(팀 이름), sub 는 제목 아래(사람 수 · 파일 크기)에 작게 적어요.
export function Header({ title, over, sub, back, refresh, children }) {
  const navigate = useNavigate()
  const { team, open } = useMobile()
  return <header className={back ? 'm-head is-inner' : 'm-head'}>
    {back && <button className="m-plain" aria-label="뒤로" onClick={() => hasPrevious() ? navigate(-1) : navigate(back, { replace: true })}>
      <Icon name="arrowLeft" />
    </button>}
    {title ? <div className="m-grow">
      {over && <small className="m-cut">{over}</small>}
      <h1 className="m-cut">{title}</h1>
      {sub && <small className="m-cut">{sub}</small>}
    </div> :
      <button className="m-plain m-team" onClick={() => open('teams')}>
        <TeamAvatar name={team.name} imageUrl={team.imageUrl} size={32} /><span className="m-cut">{team.name}</span><Icon name="chevronDown" />
      </button>}
    {children}
    {refresh && <button className="m-plain" aria-label="새로 고침" onClick={refresh}><Icon name="refresh" /></button>}
  </header>
}

// 보던 것이 지워졌으면 이유를 알리고 앞 화면으로 가요.
export function useGone(gone, message) {
  const { setNotice, exitConversation } = useMobile()
  useEffect(() => {
    if (!gone) return
    setNotice(message)
    exitConversation('/m')
  }, [gone])
}

export function Loading({ label }) {
  return <div className="m-loading" role="status" aria-label={label}><span /><span /><span /></div>
}

export function Failure({ error, retry }) {
  return error ? <div role="alert" className="m-error">{error} <button className="secondary" onClick={retry}>다시 시도</button></div> : null
}

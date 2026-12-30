import { useCallback, useEffect, useRef, useState } from 'react'
import { useLocation, useNavigate } from 'react-router-dom'
import { get } from '../../../src/api.js'
import { loadAvatars } from '../../../src/avatars.js'
import TeamScope from '../../../src/components/TeamScope.jsx'
import { startAwayReporter } from '../../../src/features/presence/presence.js'
import { setDmTeam, startDm, useDm } from '../../../src/features/dm/dmStore.js'
import { disconnect, ensureConnectedAs } from '../../../src/realtime.js'
import { rememberTravelTeams } from '../../../src/teamWording.js'
import { chooseTeam } from '../lib/rules.js'
import { Frame, TeamList, TeamActions, Failure } from './navigation.jsx'
import useMobileRooms from '../chat/useMobileRooms.js'

const savedKey = 'orbit.homeDashboardTeam'
function savedTeam() {
  try { return localStorage.getItem(savedKey) } catch { return null }
}

export default function MobileProvider({ user, routeTeam, kind, roomId, tabs, valid, profile, children }) {
  const navigate = useNavigate()
  const location = useLocation()
  const [returning, setReturning] = useState(false)
  const leaving = useRef(false)
  const [teams, setTeams] = useState(null)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState(location.state?.pushMessage || '')
  const [selected, setSelected] = useState(null)
  const seq = useRef(0)
  const previous = useRef(null)
  const reloadTeams = useCallback(() => {
    const n = ++seq.current
    setError('')
    get('/api/teams').then(list => {
      if (n !== seq.current) return
      rememberTravelTeams(list)
      setTeams(list)
    }).catch(e => { if (n === seq.current) setError(e.message) })
  }, [])
  useEffect(() => {
    setDmTeam(null)
    ensureConnectedAs(user.id)
    const away = startAwayReporter()
    const stop = startDm(user.id)
    const refresh = () => {
      loadAvatars({ force: true })
      reloadTeams()
    }
    refresh()
    window.addEventListener('orbit:teams-changed', refresh)
    return () => {
      seq.current++
      window.removeEventListener('orbit:teams-changed', refresh)
      away()
      stop()
      disconnect()
    }
  }, [user.id, reloadTeams])

  const team = routeTeam ? teams?.find(t => t.id === Number(routeTeam))
    : teams?.find(t => t.id === selected) ?? chooseTeam(teams ?? [], savedTeam())
  const select = useCallback(t => {
    setSelected(t.id)
    try { localStorage.setItem(savedKey, String(t.id)) } catch { /* 이번 화면에서만 골라요 */ }
  }, [])
  const leavingUpload = useRef(null)
  const created = useRef(null)
  function enterTeam(t) {
    seq.current++
    setTeams(list => [...list.filter(x => x.id !== t.id), t])
    select(t)
    created.current = t.id
    window.dispatchEvent(new Event('orbit:teams-changed'))
    if (window.history.state?.idx > 0) navigate(-1)
    else navigate('/m', { replace: true })
  }
  const invalid = !valid || (routeTeam && (!team || (team.personal && ['chat', 'dm'].includes(kind))))
  const leave = useCallback(() => {
    if (leaving.current) return
    leaving.current = true
    leavingUpload.current?.()
    previous.current = null
    seq.current++
    setReturning(true)
    setTeams(null)
    setSelected(null)
    const idx = window.history.state?.idx ?? 0
    if (idx > 0) navigate(-idx)
  }, [navigate])

  useEffect(() => {
    if (!returning || window.history.state?.idx > 0) return
    if (location.pathname !== '/m' || location.state?.sheet) {
      navigate('/m', { replace: true })
      return
    }
    leaving.current = false
    setReturning(false)
    setNotice('이 팀에서 나왔어요')
    reloadTeams()
  }, [returning, location, navigate, reloadTeams])

  useEffect(() => {
    if (!teams || returning) return
    const removed = previous.current && !teams.some(t => t.id === previous.current)
    previous.current = team?.id
    if (removed) {
      leave()
      return
    }
    if (invalid) {
      if (routeTeam && team?.personal) select(team)
      if (routeTeam && !team) setNotice('들어갈 수 없는 팀이에요')
      navigate('/m', { replace: true })
    } else if (team) select(team)
  }, [teams, team, invalid, routeTeam, navigate, select, returning, leave])
  useEffect(() => {
    if (!notice) return
    const timer = setTimeout(() => setNotice(''), 4500)
    return () => clearTimeout(timer)
  }, [notice])

  return <>
    {notice && <div className="m-notice" role="status">{notice}</div>}
    <Failure error={error} retry={reloadTeams} />
    {!teams && !error && <p>팀을 불러오고 있어요…</p>}
    {teams && !returning && !invalid && <TeamScope teamId={team?.id}>
      <Workspace key={team?.id ?? 'empty'} {...{ user, team, teams, select, leave, leavingUpload, created, enterTeam, reloadTeams, roomId, tabs, setNotice }}>
        {team || profile ? children : <main className="m-scroll">
          {teams.length ? <><h1>팀 고르기</h1><TeamList teams={teams} choose={select} /></> :
            <h1>팀에서 시작해요</h1>}
          <TeamActions />
        </main>}
      </Workspace>
    </TeamScope>}
  </>
}

function Workspace({ team, user, children, roomId, leave, tabs, ...rest }) {
  const id = team?.personal ? null : team?.id ?? null
  useEffect(() => { setDmTeam(team?.id ?? null) }, [team?.id])
  const dm = useDm()
  const ready = !!id && dm.userId === user.id && dm.team === id && dm.ready === true
  const chat = useMobileRooms(id, user.id, roomId, leave)
  const unread = chat.rooms.reduce((sum, r) => sum + r.unreadCount, 0) + (ready ? dm.unread : 0)
  // 다른 팀에 온 1:1 대화는 이 팀 화면에서 안 보여서 점으로 알려요
  const elsewhere = dm.others.some(u => u.count > 0 && rest.teams?.some(t => t.id === u.teamId))
  const fail = useCallback(e => {
    if (!['NOT_TEAM_MEMBER', 'TEAM_NOT_FOUND'].includes(e.code)) return false
    leave()
    return true
  }, [leave])
  return <Frame tabs={tabs} value={{ ...rest, team, user, ready, dm, chat, unread, elsewhere, fail, leave }}>
    {children}
  </Frame>
}

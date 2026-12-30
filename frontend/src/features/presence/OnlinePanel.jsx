import { useEffect, useId, useMemo, useRef, useState } from 'react'
import { api } from '../../api.js'
import Avatar from '../../components/Avatar.jsx'
import { TEAM_PROFILE_EVENT } from '../../avatars.js'
import Icon from '../../components/Icon.jsx'
import { openDm, useDm } from '../dm/dmStore.js'
import { STATUS_LABEL, usePresence } from './presence.js'
import './presence.css'

/** AppShell 의 TEAMS_CHANGED_EVENT 와 같아요 (AppShell 을 import 하면 서로 불러서 피해요) */
const TEAMS_CHANGED_EVENT = 'orbit:teams-changed'

/**
 * 위쪽 막대, 알림 종 왼쪽의 "n명 온라인" 버튼과 팀원 접속 창 (디스코드 멤버 목록처럼).
 * - 평소엔 종만 한 동그란 버튼, 마우스를 올리면 옆으로 늘어나며 "n명 온라인" 이 보여요
 * - 누르면 버튼 아래에 창이 열려요. 알림 창처럼 버튼을 다시 누르거나, 바깥을 누르거나, Esc 로 닫혀요
 * - 자리 비움도 접속한 것으로 세요
 */
export default function OnlinePanel({ team, userId }) {
  const statusOf = usePresence(team.id)
  const [open, setOpen] = useState(false)
  const [members, setMembers] = useState(null)
  const [error, setError] = useState('')
  const [reload, setReload] = useState(0)
  const panelId = useId()
  const dmReady = useDm().ready === true
  const startDm = dmReady ? (m) => { setOpen(false); openDm({ id: m.userId, name: m.name }) } : null
  const rootRef = useRef(null)

  // 팀원 목록: 팀이 바뀌거나, 팀원이 바뀌었거나(AppShell 의 notifyTeamsChanged), 내 프로필을 바꿨거나, 창을 열 때 새로 받아요
  useEffect(() => {
    const bump = () => setReload((n) => n + 1)
    window.addEventListener(TEAMS_CHANGED_EVENT, bump)
    window.addEventListener(TEAM_PROFILE_EVENT, bump)
    return () => {
      window.removeEventListener(TEAMS_CHANGED_EVENT, bump)
      window.removeEventListener(TEAM_PROFILE_EVENT, bump)
    }
  }, [])
  useEffect(() => {
    if (open) setReload((n) => n + 1)
  }, [open])
  useEffect(() => {
    let alive = true
    setError('')
    api(`/api/teams/${team.id}/members`)
      .then((list) => alive && setMembers(list))
      .catch((e) => alive && setError(e.message))
    return () => {
      alive = false
    }
  }, [team.id, reload])

  // 알림 창과 같아요: 버튼을 다시 누르거나, 바깥을 누르거나, Esc 를 누르면 닫혀요
  useEffect(() => {
    if (!open) return undefined
    const onDown = (e) => {
      if (rootRef.current && !rootRef.current.contains(e.target)) setOpen(false)
    }
    const onKey = (e) => {
      if (e.key === 'Escape') setOpen(false)
    }
    document.addEventListener('mousedown', onDown)
    document.addEventListener('keydown', onKey)
    return () => {
      document.removeEventListener('mousedown', onDown)
      document.removeEventListener('keydown', onKey)
    }
  }, [open])

  const { online, offline } = useMemo(() => {
    const on = []
    const off = []
    for (const m of members ?? []) {
      const s = statusOf(m.userId)
      ;(s === 'offline' ? off : on).push({ ...m, status: s })
    }
    const byName = (a, b) => a.name.localeCompare(b.name, 'ko')
    // 온라인 → 자리 비움, 같은 상태끼리는 이름 순
    on.sort((a, b) => (a.status === b.status ? byName(a, b) : a.status === 'online' ? -1 : 1))
    off.sort(byName)
    return { online: on, offline: off }
  }, [members, statusOf])

  const count = members ? online.length : 0
  const label = `${count}명 온라인`

  return (
    <div className="pres" ref={rootRef}>
      <button type="button" className={`pres-btn${open ? ' is-open' : ''}`} aria-expanded={open} aria-controls={panelId}
        aria-label={`팀원 접속 상태, ${label}`} onClick={() => setOpen((v) => !v)}>
        <Icon name="users" size={17} />
        <span className="pres-btn-label">{label}</span>
        {count > 0 && <span className="pres-btn-count num" aria-hidden="true">{count}</span>}
      </button>

      {open && (
        <section id={panelId} className="pres-panel" role="dialog" aria-label={`${team.name} 팀원 접속 상태`}>
          <header className="pres-head">
            <div className="pres-head-text">
              <strong>팀원</strong>
              <span className="muted small">{team.name}</span>
            </div>
          </header>
          <div className="pres-body">
            {error && <p className="bad small pres-msg" role="alert">{error} <button type="button" className="as-link" onClick={() => setReload((n) => n + 1)}>다시 시도</button></p>}
            {!members && !error && <p className="muted small pres-msg">불러오는 중…</p>}
            {members && (
              <>
                <Group title="온라인" list={online} userId={userId} onDm={startDm} />
                <Group title="오프라인" list={offline} userId={userId} onDm={startDm} />
              </>
            )}
          </div>
        </section>
      )}
    </div>
  )
}

function Group({ title, list, userId, onDm }) {
  if (!list.length) return null
  return (
    <div className="pres-group">
      <h3 className="pres-group-title">{title} — {list.length}</h3>
      <ul className="pres-list">
        {list.map((m) => (
          <li key={m.userId} className={`pres-row is-${m.status}`} data-user-name={m.userId === userId ? undefined : m.name}
            data-user-id={m.userId === userId ? undefined : m.userId}>
            <Avatar user={{ id: m.userId, name: m.name }} size="sm" status={m.status} />
            <span className="pres-name">
              {m.name}
              {m.userId === userId && <span className="pres-me">나</span>}
            </span>
            {m.status === 'away' && <span className="pres-state">{STATUS_LABEL.away}</span>}
            {onDm && m.userId !== userId && (
              <button type="button" className="icon-btn pres-dm" onClick={() => onDm(m)} title="1:1 대화" aria-label={`${m.name}님과 1:1 대화`}>
                <Icon name="chat" size={15} />
              </button>
            )}
          </li>
        ))}
      </ul>
    </div>
  )
}

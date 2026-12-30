import { useCallback, useEffect, useRef, useState } from 'react'
import { api, post } from '../../api.js'
import { openContextMenu } from '../../components/AppContextMenu.jsx'
import Avatar from '../../components/Avatar.jsx'
import Icon from '../../components/Icon.jsx'
import { formatDay, formatTime, sameDay } from '../../format.js'
import { useWorkspace } from '../../components/AppShell.jsx'
import { dmUrl, getListCache, loadUnread, onDm, setListCache, useDm } from './dmStore.js'

const when = (iso) => (sameDay(iso, new Date()) ? formatTime(iso) : formatDay(iso))

/**
 * 대화 목록: 고정된 AI 비서 칸, 지금 프로젝트에서 대화한 사람. 아직 대화하지 않은 팀원은 검색하거나 + 를 눌렀을 때만.
 * 다른 프로젝트에 안 읽은 대화가 있으면 아래에 알려 주고, 누르면 그 프로젝트로 바꿔요
 */
export default function DmList({ team, teamsLoading, aiUsable, onOpenAi, onOpenPerson, onClose }) {
  const [data, setData] = useState(() => getListCache())
  const [error, setError] = useState('')
  const [query, setQuery] = useState('')
  const [everyone, setEveryone] = useState(false) // + : 팀원 전체 보기
  const searchRef = useRef(null)
  const seq = useRef(0)

  const { others: otherUnread } = useDm()
  const { teams, selectTeam } = useWorkspace() ?? {}
  const teamId = team?.id ?? null

  const load = useCallback(() => {
    const mine = ++seq.current
    if (teamId === null) {
      setData({ threads: [], people: [] })
      return
    }
    Promise.all([api(dmUrl('/api/dm/threads', teamId)), api(dmUrl('/api/dm/people', teamId))])
      .then(([threads, people]) => {
        if (mine !== seq.current) return
        setListCache({ threads, people })
        setData({ threads, people })
        setError('')
      })
      .catch((e) => mine === seq.current && setError(e.message))
  }, [teamId])

  useEffect(() => {
    load()
    const off = onDm((event) => event.type !== 'OUTBOX' && load())
    return () => {
      off()
      seq.current += 1
    }
  }, [load])

  useEffect(() => {
    searchRef.current?.focus({ preventScroll: true })
  }, [])

  const hide = (peer) =>
    post(dmUrl(`/api/dm/with/${peer.id}/hide`, teamId))
      .then(() => { load(); loadUnread() })
      .catch((e) => setError(e.message))

  const menu = (e, peer) =>
    openContextMenu(e, [{ key: 'dm-hide', label: '목록에서 숨기기', icon: 'close', onSelect: () => hide(peer) }], `${peer.name} 대화 메뉴`)

  const q = query.trim().toLowerCase()
  const match = (name) => !q || name.toLowerCase().includes(q)
  const threads = data?.threads ?? []
  const chatted = new Set(threads.map((t) => t.peer.id))
  const people = data?.people ?? []
  const statusById = new Map(threads.map((t) => [t.peer.id, t.status]))
  const shownThreads = everyone ? [] : threads.filter((t) => match(t.peer.name))
  const others = everyone || q ? people.filter((p) => (everyone || !chatted.has(p.id)) && match(p.name)) : []
  const showStart = !q && !everyone && people.length > 0 // 대화가 하나도 없을 때
  const showAll = () => { setEveryone(true); searchRef.current?.focus() }

  const elsewhere = (otherUnread ?? [])
    .map((u) => ({ ...u, team: teams?.find((t) => t.id === u.teamId) }))
    .filter((u) => u.team && u.count > 0)

  const aiSub = teamsLoading ? '불러오는 중…'
    : !team ? '팀을 만들면 쓸 수 있어요'
      : !aiUsable ? '내 팀 화면에서 쓸 수 있어요'
        : '일정 질문과 일정·회의 관리를 도와요'

  return (
    <>
      <header className="as-head">
        <div className="as-head-text">
          <strong>대화</strong>
          {team && <small className="dm-team-name">{team.name}</small>}
        </div>
        <button type="button" className="as-icon-btn" aria-pressed={everyone} title="새 대화" aria-label="새 대화"
          onClick={() => { setEveryone((v) => !v); searchRef.current?.focus() }}>
          <Icon name="plus" size={17} />
        </button>
        <button type="button" className="as-icon-btn" onClick={onClose} title="닫기" aria-label="닫기">
          <Icon name="close" size={17} />
        </button>
      </header>

      <div className="dm-search">
        <input ref={searchRef} type="search" value={query} placeholder="이름으로 찾기" aria-label="이름으로 찾기"
          onChange={(e) => setQuery(e.target.value)} />
      </div>

      {/* 목록을 내리거나 검색해도 늘 같은 자리 */}
      <div className="dm-pinned">
        <button type="button" className="dm-row dm-ai-row" disabled={!aiUsable} onClick={onOpenAi}>
          <span className="dm-ai-face" aria-hidden="true"><Icon name="sparkles" size={18} /></span>
          <span className="dm-row-text">
            <b>AI 비서</b>
            <small>{aiSub}</small>
          </span>
        </button>
      </div>

      <div className="dm-list">
        {error && (
          <p className="dm-note bad" role="alert">
            {error} <button type="button" className="as-link" onClick={load}>새로고침</button>
          </p>
        )}
        {!data && !error && <p className="dm-note">불러오는 중…</p>}

        {shownThreads.length > 0 && (
          <ul className="dm-rows" aria-label="대화한 사람">
            {shownThreads.map((t) => (
              <li key={t.peer.id} className="dm-item" onContextMenu={(e) => menu(e, t.peer)}>
                <button type="button" className="dm-row" onClick={() => onOpenPerson(t.peer)}>
                  <Avatar user={t.peer} status={t.status ?? undefined} />
                  <span className="dm-row-text">
                    <b>{t.peer.name}</b>
                    <small>{t.lastMine ? '나: ' : ''}{t.lastText}</small>
                  </span>
                  <span className="dm-row-side">
                    <time dateTime={t.lastAt}>{when(t.lastAt)}</time>
                    {t.unread > 0 && (
                      <span className="dm-count num">
                        <span aria-hidden="true">{t.unread > 99 ? '99+' : t.unread}</span>
                        <span className="sr-only">안 읽은 메시지 {t.unread}개</span>
                      </span>
                    )}
                  </span>
                </button>
                <button type="button" className="as-icon-btn dm-more" aria-haspopup="menu" aria-label={`${t.peer.name} 대화 메뉴`}
                  onClick={(e) => menu(e, t.peer)}>
                  <Icon name="more" size={16} filled />
                </button>
              </li>
            ))}
          </ul>
        )}

        {others.length > 0 && (
          <>
            <h3 className="dm-group">{everyone ? '이 프로젝트 팀원' : '새 대화'}</h3>
            <ul className="dm-rows">
              {others.map((p) => (
                <li key={p.id} className="dm-item">
                  <button type="button" className="dm-row" onClick={() => onOpenPerson(p)}>
                    <Avatar user={p} status={statusById.get(p.id) ?? undefined} />
                    <span className="dm-row-text"><b>{p.name}</b></span>
                  </button>
                </li>
              ))}
            </ul>
          </>
        )}

        {data && !shownThreads.length && !others.length && (
          <>
            <p className="dm-note">
              {q ? '찾는 사람이 없어요'
                : !team ? '프로젝트에 들어가면 그 프로젝트 사람과 대화할 수 있어요'
                  : showStart ? '이 프로젝트에서는 아직 대화가 없어요' : '이 프로젝트에 팀원이 생기면 여기서 대화할 수 있어요'}
            </p>
            {showStart && (
              <div className="dm-start"><button type="button" className="btn btn-primary btn-sm" onClick={showAll}>대화 시작하기</button></div>
            )}
          </>
        )}

        {elsewhere.length > 0 && (
          <div className="dm-elsewhere">
            <h3 className="dm-group">다른 프로젝트의 안 읽은 대화</h3>
            <ul className="dm-rows">
              {elsewhere.map((u) => (
                <li key={u.teamId} className="dm-item">
                  <button type="button" className="dm-row dm-elsewhere-row" onClick={() => selectTeam?.(u.teamId)}>
                    <span className="dm-row-text">
                      <b>{u.team.name}</b>
                      <small>눌러서 이 프로젝트로 바꾸기</small>
                    </span>
                    <span className="dm-row-side">
                      <span className="dm-count num">
                        <span aria-hidden="true">{u.count > 99 ? '99+' : u.count}</span>
                        <span className="sr-only">안 읽은 메시지 {u.count}개</span>
                      </span>
                    </span>
                  </button>
                </li>
              ))}
            </ul>
          </div>
        )}
      </div>
    </>
  )
}

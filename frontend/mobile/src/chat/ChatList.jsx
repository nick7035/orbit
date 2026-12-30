import { useEffect } from 'react'
import { Link } from 'react-router-dom'
import Avatar from '../../../src/components/Avatar.jsx'
import Icon from '../../../src/components/Icon.jsx'
import { dmUrl, loadUnread, onDm } from '../../../src/features/dm/dmStore.js'
import { lastLine, whenLabel } from '../lib/rules.js'
import useData from '../shell/useData.js'
import { Badge, Failure, Header, useMobile } from '../shell/navigation.jsx'

export default function ChatList() {
  const { team } = useMobile()
  return <>
    <Header title="대화" over={team.name} />
    <main className="m-scroll"><Chats /></main>
  </>
}

export function Chats({ onlyUnread = false, revision }) {
  const { team, teams, select, ready, dm, chat, user } = useMobile()
  const base = `/m/t/${team.id}`
  const elsewhere = dm.others.map(u => ({ ...u, team: teams.find(t => t.id === u.teamId) })).filter(u => u.team && u.count > 0)
  const threads = useData(ready && dmUrl('/api/dm/threads', team.id))
  const people = useData(ready && !onlyUnread && dmUrl('/api/dm/people', team.id))
  useEffect(() => {
    if (!ready) return
    return onDm(e => {
      if (e.type !== 'OUTBOX') threads.reload()
      if (['RESYNC', 'HIDDEN'].includes(e.type)) people.reload()
    })
  }, [ready, threads.reload, people.reload])
  useEffect(() => { if (revision) threads.reload() }, [revision])
  const talked = new Set(threads.data?.map(t => t.peer.id))
  const rooms = chat.rooms.filter(r => !onlyUnread || r.unreadCount)
  const direct = threads.data?.filter(t => !onlyUnread || t.unread) ?? []
  if (onlyUnread && !rooms.length && !direct.length && !chat.error && !threads.error) return null
  const roomRows = <>
    <Failure error={chat.error} retry={chat.reload} />
    {rooms.map(r => <Row key={r.id} to={`${base}/chat/${r.id}`} name={r.name} count={r.unreadCount} locked={r.privateRoom}
      text={chat.hidden.has(r.last?.id) ? '' : lastLine(r.last, user.id)} at={r.last?.createdAt} />)}
  </>
  const peopleRows = ready && <>
    <Failure error={threads.error} retry={threads.reload} />
    {direct.map(t => <Row key={t.peer.id} to={`${base}/dm/${t.peer.id}`} peer={t.peer}
      name={t.peer.name} count={t.unread} text={t.lastText} at={t.lastAt} />)}
    <Failure error={people.error} retry={people.reload} />
    {people.data?.filter(p => p.id !== user.id && !talked.has(p.id)).map(p =>
      <Row key={p.id} to={`${base}/dm/${p.id}`} peer={p} name={p.name} />)}
  </>
  if (onlyUnread) return <section className="m-section"><h2>안 읽은 대화</h2>{roomRows}{peopleRows}</section>
  return <>
    <section className="m-section"><h2>팀 방</h2>{roomRows}</section>
    {ready ? <section className="m-section"><h2>1:1 대화</h2>{peopleRows}</section>
      : dm.failed && <Failure error="1:1 대화를 불러오지 못했어요" retry={loadUnread} />}
    {elsewhere.length > 0 && <section className="m-section"><h2>다른 팀의 안 읽은 1:1 대화</h2>
      {elsewhere.map(u => <button key={u.teamId} className="m-plain m-row" onClick={() => select(u.team)}>
        <span className="m-grow"><b className="m-cut">{u.team.name}</b><small>눌러서 이 팀으로 바꾸기</small></span><Badge count={u.count} />
      </button>)}
    </section>}
  </>
}

function Row({ to, peer, locked, name, text, at, count }) {
  return <Link className="m-row" to={to}>
    {peer ? <Avatar user={peer} />
      : <span className="m-tile" aria-hidden="true">{locked ? <Icon name="lock" size={20} /> : '#'}</span>}
    <span className="m-grow">
      <span className="m-line"><b className="m-cut">{name}</b>
        {at && <time>{whenLabel(at)}</time>}</span>
      {(text || count > 0) && <span className="m-line"><small className="m-cut">{text}</small><Badge count={count} /></span>}
    </span>
  </Link>
}

import { useCallback, useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { get, post } from '../../../src/api.js'
import Icon from '../../../src/components/Icon.jsx'
import { TYPE } from '../../../src/features/notification/types.js'
import openAlert from '../lib/openAlert.js'
import { freshAlerts, whenLabel } from '../lib/rules.js'
import { Failure, Header, Loading, useMobile } from '../shell/navigation.jsx'
import useData from '../shell/useData.js'
import useRefresh from '../shell/useRefresh.js'
import { isOrbit, UNREAD } from './Bell.jsx'

export default function Alerts() {
  const { teams, select, setNotice, exitConversation } = useMobile()
  const navigate = useNavigate()
  const unread = useData(UNREAD)
  const [page, setPage] = useState(null)
  const [error, setError] = useState('')
  const [moreError, setMoreError] = useState('') // 더 보기 실패는 누른 단추 옆에 보여 줘요
  const [reading, setReading] = useState(false)
  const [loading, setLoading] = useState(false)
  const seq = useRef(0)
  const alive = useRef(true)
  const opening = useRef(false)
  useEffect(() => () => { alive.current = false }, [])

  const load = useCallback(async before => {
    const n = ++seq.current
    setLoading(true)
    setMoreError('')
    if (!before) setError('')
    try {
      const next = await get('/api/notifications?area=ORBIT&size=20' + (before ? '&before=' + before : ''))
      if (n !== seq.current) return
      setPage(prev => before ? { ...next, items: [...prev.items, ...next.items] } : freshAlerts(prev, next))
    } catch (e) {
      if (n === seq.current) (before ? setMoreError : setError)(e.message)
    } finally {
      if (n === seq.current) setLoading(false)
    }
  }, [])
  useEffect(() => {
    load()
    return () => { seq.current++ }
  }, [load])
  const refresh = useRefresh(useCallback(() => {
    load()
    unread.reload()
  }, [load, unread.reload]), isOrbit)

  const markRead = id => setPage(prev => prev && {
    ...prev, items: prev.items.map(n => !id || n.id === id ? { ...n, read: true } : n),
  })

  async function show(n) {
    if (opening.current) return
    opening.current = true
    setError('')
    try {
      const { ok, message, link, teamId, target } = await openAlert(n.id)
      if (!alive.current) return
      markRead(n.id)
      unread.reload()
      if (!ok) return setNotice(message)
      if (!link) return
      const team = teams.find(t => t.id === teamId)
      // 방금 들어간 팀은 아직 목록에 없어요. 푸시처럼 팀 목록부터 새로 받게 해요.
      if (teamId && !team) navigate('/m/open?n=' + n.id)
      else if (target === '/m') {
        if (team) select(team)
        exitConversation('/m')
      } else if (target.startsWith('/m/')) navigate(target)
      else window.location.assign(target)
    } catch (e) {
      if (alive.current) setError(e.message)
    } finally {
      opening.current = false
    }
  }

  async function readAll() {
    if (reading) return
    setReading(true)
    setError('')
    try {
      await post('/api/notifications/read-all?area=ORBIT&tab=ALL')
      if (!alive.current) return
      markRead()
      unread.reload()
    } catch (e) {
      if (alive.current) setError(e.message)
    } finally {
      setReading(false)
    }
  }

  return <>
    <Header title="알림" back="/m">
      {unread.data?.total > 0 && <button className="m-plain m-head-text" disabled={reading} onClick={readAll}>모두 읽음</button>}
    </Header>
    <main className="m-scroll">
      <Failure error={error} retry={refresh} />
      {!page && !error && <Loading label="알림을 불러오고 있어요" />}
      {page && !page.items.length && <p className="m-empty">아직 알림이 없어요</p>}
      {page?.items.map(n => <button key={n.id} className={n.read ? 'm-plain m-row m-alert' : 'm-plain m-row m-alert is-new'}
        onClick={() => show(n)}>
        <span className="m-tile" aria-hidden="true"><Icon name={TYPE[n.type]?.icon ?? 'bell'} size={20} /></span>
        <span className="m-grow">{n.title}
          {n.body && <small className="m-cut">{n.body}</small>}
          <small>{[n.teamName, whenLabel(n.createdAt)].filter(Boolean).join(' · ')}</small>
        </span>
        {!n.read && <span className="m-dot" role="img" aria-label="안 읽음" />}
      </button>)}
      {page?.hasMore && <div className="m-stack">
        {moreError && <p className="m-error" role="alert">{moreError}</p>}
        <button className="secondary" disabled={loading} onClick={() => load(page.nextBefore)}>{moreError ? '다시 시도' : '더 보기'}</button>
      </div>}
    </main>
  </>
}

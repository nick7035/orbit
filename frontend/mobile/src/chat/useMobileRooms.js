import { useCallback, useEffect, useRef, useState } from 'react'
import { api, get } from '../../../src/api.js'
import { subscribe, onStatus } from '../../../src/realtime.js'
import { afterReconnect, roomEvent } from '../lib/rules.js'

const visible = () => document.visibilityState === 'visible'

export default function useMobileRooms(teamId, me, current, leave) {
  const [rooms, setRooms] = useState([])
  const [loaded, setLoaded] = useState(false)
  const [error, setError] = useState('')
  const seq = useRef(0)
  const previews = useRef(null)
  const shown = useRef(rooms)
  shown.current = rooms
  const active = useRef(current)
  active.current = current
  const key = `orbit.chat.hidden.${me}`
  const [hidden, setHidden] = useState(() => {
    try { return new Set(JSON.parse(localStorage.getItem(key))) } catch { return new Set() }
  })
  function hide(id) {
    const next = new Set([...hidden, id].slice(-2000))
    setHidden(next)
    try { localStorage.setItem(key, JSON.stringify([...next])) } catch { /* 이번 화면에서만 숨겨요 */ }
  }
  const update = useCallback((id, fn) => {
    setRooms(list => list.map(r => r.id === id ? fn(r) : r))
  }, [])
  const read = useCallback(id => update(id, r => ({ ...r, unreadCount: 0 })), [update])
  const reload = useCallback(async () => {
    if (!teamId) return
    const n = ++seq.current
    previews.current?.abort()
    const controller = new AbortController()
    previews.current = controller
    setError('')
    try {
      const list = await get(`/api/teams/${teamId}/rooms`)
      if (seq.current !== n) return
      setRooms(prev => list.map(r => {
        const old = prev.find(x => x.id === r.id)
        const last = old?.lastMessageId === r.lastMessageId ? old?.last : null
        return { ...r, last, unreadCount: r.id === active.current && visible() ? 0 : r.unreadCount }
      }))
      setLoaded(true)
      const queue = list.slice(0, 20).filter(r => r.lastMessageId)
      while (queue.length && n === seq.current) {
        await Promise.all(queue.splice(0, 4).map(async room => {
          try {
            const [last] = await api(`/api/rooms/${room.id}/messages?size=1`, { signal: controller.signal })
            if (n === seq.current) update(room.id, r => last?.id === r.lastMessageId ? { ...r, last } : r)
          } catch (e) {
            if (n === seq.current && ['NOT_TEAM_MEMBER', 'TEAM_NOT_FOUND'].includes(e.code)) leave()
          }
        }))
      }
    } catch (e) {
      if (seq.current !== n) return
      if (e.status === 403 || ['NOT_TEAM_MEMBER', 'TEAM_NOT_FOUND'].includes(e.code)) leave()
      else setError(e.message)
    }
  }, [teamId, leave, update])

  useEffect(() => {
    if (!teamId) return
    reload()
    const off = subscribe(`/topic/teams/${teamId}/chat`, reload, { onDenied: leave })
    const status = onStatus(afterReconnect(reload))
    let last = 0
    const back = () => {
      if (!visible() || Date.now() - last < 1000) return
      last = Date.now()
      reload()
    }
    window.addEventListener('focus', back)
    document.addEventListener('visibilitychange', back)
    return () => {
      seq.current++
      previews.current?.abort()
      off()
      status()
      window.removeEventListener('focus', back)
      document.removeEventListener('visibilitychange', back)
    }
  }, [teamId, leave, reload])

  const ids = rooms.map(r => r.id).join(',')
  useEffect(() => {
    if (!ids) return
    const offs = ids.split(',').map(Number).map(id => subscribe(`/topic/rooms/${id}`, e => {
      if (e.event === 'ROOM_DELETED' || e.event === 'ROOM_MEMBERS_UPDATED') return reload()
      if (!e.message) return
      const viewing = id === active.current && visible()
      update(id, r => roomEvent(r, e, me, viewing))
      // 안 읽은 글이 지워졌을 수 있어요. 안 읽은 수는 서버가 세요.
      if (e.event === 'MESSAGE_DELETED' && shown.current.find(r => r.id === id)?.unreadCount > 0) reload()
    }, { onDenied: reload }))
    return () => offs.forEach(off => off())
  }, [ids, me, reload, update])
  return { rooms, loaded, error, reload, read, hide, hidden }
}

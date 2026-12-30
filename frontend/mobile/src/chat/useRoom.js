import { useCallback, useEffect, useRef, useState } from 'react'
import { get, put } from '../../../src/api.js'
import { subscribe, onStatus } from '../../../src/realtime.js'
import { advanceReads, afterReconnect, broadcast } from '../lib/rules.js'
import { useMobile } from '../shell/navigation.jsx'
import useMessages from './useMessages.js'

export function useExitRoom() {
  const { team, setNotice, chat, exitConversation } = useMobile()
  return useCallback(() => {
    setNotice('방이 없어졌거나 들어갈 수 없어요')
    exitConversation(`/m/t/${team.id}/chat`)
    chat.reload()
  }, [exitConversation, team.id, chat.reload, setNotice])
}

export default function useRoom(id) {
  const { chat, fail } = useMobile()
  const exit = useExitRoom()
  const [members, setMembers] = useState(null)
  const [reads, setReads] = useState(null)
  const [error, setError] = useState('')
  const alive = useRef(true)
  useEffect(() => () => { alive.current = false }, [])
  const base = `/api/rooms/${id}`
  const handle = useCallback(e => {
    if (!alive.current || fail(e)) return
    if (e.status === 403 || e.status === 404) exit()
    else setError(e.message)
  }, [exit, fail])
  const history = useMessages(base + '/messages?size=30', 30, 'beforeId', handle)
  const { reload, update, messages, loaded, progress } = history
  const positions = useRef({})
  const gen = useRef(0)
  const sync = useCallback(() => {
    const n = ++gen.current
    const failed = e => { if (n === gen.current) handle(e) }
    get(base + '/members').then(list => {
      if (n === gen.current) setMembers(list)
    }).catch(failed)
    get(base + '/reads').then(list => {
      if (n !== gen.current) return
      positions.current = advanceReads(positions.current, list)
      setReads(positions.current)
    }).catch(failed)
  }, [base, handle])
  const refresh = useCallback(() => {
    setError('')
    reload()
    sync()
  }, [reload, sync])
  useEffect(() => {
    sync()
    let hiddenAt = document.hidden ? Date.now() : 0
    const back = () => {
      if (document.hidden) hiddenAt = Date.now()
      else if (hiddenAt && Date.now() - hiddenAt > 30000) refresh()
    }
    const status = onStatus(afterReconnect(refresh))
    document.addEventListener('visibilitychange', back)
    const off = subscribe(`/topic/rooms/${id}`, e => {
      if (e.event === 'ROOM_DELETED') exit()
      else if (e.event === 'ROOM_MEMBERS_UPDATED') sync()
      else if (e.event === 'ROOM_READ') {
        positions.current = advanceReads(positions.current, [e])
        setReads(prev => prev && positions.current)
      } else {
        if (e.event === 'MESSAGE_CREATED') progress.created(e.message.id, !document.hidden)
        update(list => broadcast(list, e))
      }
    }, { onDenied: exit })
    return () => {
      gen.current++
      off()
      status()
      document.removeEventListener('visibilitychange', back)
    }
  }, [id, sync, refresh, update, exit, progress])

  const last = messages.at(-1)?.id
  const sent = useRef(0)
  useEffect(() => {
    function mark() {
      // 다시 불러오는 중에는 빠진 글까지 읽은 것이 되지 않게 미뤄요.
      if (!loaded || !progress.ready || !last || document.hidden || last <= sent.current) return
      sent.current = last
      chat.read(id)
      put(base + '/read', { messageId: last }).catch(e => {
        if (!alive.current || sent.current !== last) return
        sent.current = 0
        handle(e)
      })
    }
    mark()
    document.addEventListener('visibilitychange', mark)
    return () => document.removeEventListener('visibilitychange', mark)
  }, [base, id, last, loaded, chat.read, handle, messages, progress])
  return { ...history, members, reads, handle, error, refresh, clearError: () => setError('') }
}

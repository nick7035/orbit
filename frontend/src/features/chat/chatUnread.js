import { useCallback, useEffect, useRef, useState } from 'react'
import { get } from '../../api.js'
import { onStatus, subscribe } from '../../realtime.js'
import { afterReconnect } from '../../reconnect.js'
import { notifyTeamChat } from './chatDesktopNotify.js'

/**
 * 팀 채팅 안 읽은 수 (왼쪽 메뉴 "팀 대화" 빨간 배지). 어느 화면에 있든 새로고침 없이 따라와요.
 * - 방마다 /topic/rooms/{id} 를 듣고, 다른 사람이 보낸 새 메시지면 +1
 * - 팀 채팅 화면이 그 방을 읽으면 (notifyChatRead) 그 방은 0
 * - 채팅방이 생기거나 지워지면 (/topic/teams/{id}/chat), 다시 연결되면, 창으로 돌아오면 서버에서 다시 세요
 * - 화면을 보고 있지 않을 때 다른 사람의 새 메시지가 오면 브라우저 알림도 띄워요 (chatDesktopNotify.js)
 */

let activeRoom = null // 팀 채팅 화면에서 지금 보고 있는 방 (그 방의 새 메시지는 바로 읽혀서 세지 않아요)
const readListeners = new Set()

/** 팀 채팅 화면이 지금 보고 있는 방을 알려요 (화면을 떠나면 null) */
export function setActiveChatRoom(roomId) {
  activeRoom = roomId
}

/** 팀 채팅 화면이 방을 읽었어요 */
export function notifyChatRead(roomId) {
  readListeners.forEach((fn) => fn(roomId))
}

const REFRESH_GAP = 15_000

export function useTeamChatUnread(teamId, meId, teamName) {
  const [rooms, setRooms] = useState([]) // [{ id, unread }]
  const names = useRef(new Map()) // 방 id → 방 이름 (알림 제목)
  const teamNameRef = useRef(teamName)
  useEffect(() => { teamNameRef.current = teamName }, [teamName])
  const lastLoad = useRef(0)
  const seq = useRef(0) // 팀·계정이 바뀐 뒤 늦게 온 앞 응답은 버려요

  const load = useCallback(async () => {
    const mine = ++seq.current
    if (!teamId || !meId) {
      setRooms([])
      return
    }
    lastLoad.current = Date.now()
    try {
      const list = await get(`/api/teams/${teamId}/rooms`)
      if (mine !== seq.current) return
      if (Array.isArray(list)) {
        names.current = new Map(list.map((r) => [r.id, r.name]))
        // 지금 보고 있는 방은 읽었다고 알리는 중이라, 그전에 센 수가 와도 0 이에요
        const seen = document.visibilityState === 'visible' ? activeRoom : null
        setRooms(list.map((r) => ({ id: r.id, unread: r.id === seen ? 0 : Number(r.unreadCount) || 0 })))
      }
    } catch {
      // 못 세면 그대로 둬요 (다음 이벤트나 창으로 돌아올 때 다시 세요)
    }
  }, [teamId, meId])

  useEffect(() => {
    setRooms([])
    load()
  }, [load])

  // 채팅방이 생기거나 지워지면 목록부터 다시
  useEffect(() => {
    if (!teamId || !meId) return undefined
    return subscribe(`/topic/teams/${teamId}/chat`, () => load())
  }, [teamId, meId, load])

  // 방마다 새 메시지
  const roomKey = rooms.map((r) => r.id).join(',')
  useEffect(() => {
    if (!meId || !roomKey) return undefined
    const offs = roomKey.split(',').map(Number).map((rid) =>
      subscribe(`/topic/rooms/${rid}`, (e) => {
        if (e.event === 'ROOM_DELETED') {
          setRooms((list) => list.filter((r) => r.id !== rid))
          return
        }
        if (e.event !== 'MESSAGE_CREATED' || String(e.message?.sender?.id) === String(meId)) return
        notifyTeamChat({ teamId, teamName: teamNameRef.current, roomId: rid, roomName: names.current.get(rid), message: e.message, meId })
        if (activeRoom === rid && document.visibilityState === 'visible') return
        setRooms((list) => list.map((r) => (r.id === rid ? { ...r, unread: r.unread + 1 } : r)))
      }, { onDenied: () => load() }))
    return () => offs.forEach((off) => off())
  }, [roomKey, meId, teamId, load])

  // 채팅 화면에서 읽으면 0
  useEffect(() => {
    const fn = (rid) => setRooms((list) => list.map((r) => (r.id === rid ? { ...r, unread: 0 } : r)))
    readListeners.add(fn)
    return () => readListeners.delete(fn)
  }, [])

  // 연결이 끊겼다 붙거나, 다른 창에 있다가 돌아오면 서버 값으로 맞춰요
  useEffect(() => {
    const off = onStatus(afterReconnect(load))
    const onVisible = () => {
      if (document.visibilityState === 'visible' && Date.now() - lastLoad.current > REFRESH_GAP) load()
    }
    document.addEventListener('visibilitychange', onVisible)
    window.addEventListener('focus', onVisible)
    return () => {
      off()
      document.removeEventListener('visibilitychange', onVisible)
      window.removeEventListener('focus', onVisible)
    }
  }, [load])

  return rooms.reduce((sum, r) => sum + r.unread, 0)
}

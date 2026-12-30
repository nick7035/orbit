/**
 * 팀원 접속 상태 (온라인 · 자리 비움 · 오프라인).
 *
 *   const statusOf = usePresence(teamId)   // (userId) => 'online' | 'away' | 'offline'
 *   <Avatar user={m} status={statusOf(m.userId)} />
 *
 * 처음에 GET /api/teams/{teamId}/presence 로 받고, 바뀌면 /topic/teams/{teamId}/presence 로 받아요.
 * 같은 팀을 여러 곳에서 써도 서버에는 한 번만 묻고 한 번만 구독해요.
 *
 * startAwayReporter(): 10분 동안 움직임이 없거나 창을 안 보면 이 탭을 "자리 비움"으로 서버에 알려요.
 */
import { useEffect, useState } from 'react'
import { api } from '../../api.js'
import { onStatus, publish, subscribe } from '../../realtime.js'

export const STATUS_LABEL = { online: '온라인', away: '자리 비움', offline: '오프라인' }

const RETRY_MS = 5000
const teams = new Map() // teamId → { statuses: Map, listeners: Set, stop }

function emit(entry) {
  entry.listeners.forEach((fn) => fn(entry.statuses))
}

function open(teamId) {
  const entry = { statuses: new Map(), listeners: new Set(), stop: null }
  let seq = 0
  let retry = null
  let wait = RETRY_MS
  let pending = null // 목록을 받는 동안 온 소식들. 목록이 오면 그 위에 다시 적용해요
  const apply = (map, e) => {
    if (e.status === 'online' || e.status === 'away') map.set(Number(e.userId), e.status)
    else map.delete(Number(e.userId))
  }
  const load = () => {
    const mine = ++seq // 더 늦게 시작한 요청이 있으면 이 응답은 버려요
    clearTimeout(retry)
    pending = []
    api(`/api/teams/${teamId}/presence`)
      .then((data) => {
        if (mine !== seq) return
        wait = RETRY_MS
        // 소식 하나 때문에 전체 목록을 버리지 않고, 목록에 그사이 온 소식을 얹어요
        const next = new Map(Object.entries(data ?? {}).map(([id, s]) => [Number(id), s]))
        pending?.forEach((e) => apply(next, e))
        pending = null
        entry.statuses = next
        emit(entry)
      })
      .catch(() => {
        if (mine !== seq) return
        pending = null
        // 못 받은 채로 두면 모두 오프라인으로 보여요. 점점 뜸하게 다시 물어요
        retry = setTimeout(load, wait)
        wait = Math.min(wait * 2, 60_000)
      })
  }
  const off = subscribe(`/topic/teams/${teamId}/presence`, (e) => {
    if (e?.type !== 'PRESENCE') return
    pending?.push(e)
    const next = new Map(entry.statuses)
    apply(next, e)
    entry.statuses = next
    emit(entry)
  })
  // 끊겼다 다시 붙을 때 (그사이 놓친 것) 다시 받아요.
  // onStatus 는 등록하자마자 지금 상태로 한 번 불러서, 처음에는 건너뛰고 아래 load() 한 번만 해요
  let initial = true
  const offStatus = onStatus((s) => {
    if (s === 'connected' && !initial) load()
  })
  initial = false
  load()
  entry.stop = () => {
    seq += 1
    clearTimeout(retry)
    off()
    offStatus()
  }
  return entry
}

/** 이 팀 팀원의 상태를 알려 주는 함수. teamId 가 없으면 모두 오프라인 */
export function usePresence(teamId) {
  const key = teamId == null ? null : Number(teamId)
  const [statuses, setStatuses] = useState(() => (key != null && teams.get(key)?.statuses) || new Map())

  useEffect(() => {
    if (key == null) {
      setStatuses(new Map())
      return undefined
    }
    let entry = teams.get(key)
    if (!entry) {
      entry = open(key)
      teams.set(key, entry)
    }
    entry.listeners.add(setStatuses)
    setStatuses(entry.statuses)
    return () => {
      entry.listeners.delete(setStatuses)
      if (entry.listeners.size === 0) {
        entry.stop()
        teams.delete(key)
      }
    }
  }, [key])

  return (userId) => statuses.get(Number(userId)) ?? 'offline'
}

// ── 이 탭의 자리 비움 ──

const IDLE_MS = 10 * 60 * 1000
const ACTIVITY = ['pointerdown', 'pointermove', 'keydown', 'wheel', 'touchstart']

/** 로그인해 있는 동안 한 번 켜 두세요. 끄는 함수를 돌려줘요 */
export function startAwayReporter() {
  let lastActive = Date.now()
  let away = false

  const send = (next) => {
    away = next
    publish('/app/presence', { away })
  }
  // 창을 숨기면 움직임이 안 잡혀요. 숨겨도 바로는 아니고, 마지막으로 움직인 뒤 10분이 지나야 자리 비움이에요
  const check = () => {
    const next = Date.now() - lastActive >= IDLE_MS
    if (next !== away) send(next)
  }
  let lastMark = 0
  const onActivity = () => {
    const now = Date.now()
    if (now - lastMark < 5000 && !away) return // 너무 자주 하지 않게
    lastMark = now
    lastActive = now
    if (away) send(false)
  }
  const onVisible = () => document.visibilityState === 'visible' && onActivity()

  ACTIVITY.forEach((t) => window.addEventListener(t, onActivity, { passive: true }))
  document.addEventListener('visibilitychange', onVisible)
  const timer = setInterval(check, 30_000)
  // 새 연결은 서버에서 "온라인"으로 시작해요. 다시 붙을 때(잠자기에서 깨어난 직후 등) 자리 비움인지 바로 다시 보고,
  // 자리 비움이면 다시 알려요 (30초 확인을 기다리면 그사이 온라인으로 보여요)
  const offStatus = onStatus((s) => {
    if (s !== 'connected') return
    if (Date.now() - lastActive >= IDLE_MS) away = true
    if (away) publish('/app/presence', { away: true })
  })

  return () => {
    ACTIVITY.forEach((t) => window.removeEventListener(t, onActivity))
    document.removeEventListener('visibilitychange', onVisible)
    clearInterval(timer)
    offStatus()
  }
}

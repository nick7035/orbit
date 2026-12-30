import { useEffect, useState } from 'react'
import { get } from '../../../api.js'
import { useLoginUser } from '../../../auth.js'
import { onStatus, subscribe } from '../../../realtime.js'

/*
 * 마켓 메시지의 안 읽은 개수. 새 메시지·읽음 이벤트(/user/queue/market)가 오면 바로 다시 세요.
 * 왼쪽 큰 메뉴의 "마켓"과 마켓 안 "메시지" 메뉴가 같이 쓰는데, 구독과 조회는 한 번만 해요 (같은 값을 나눠 봐요).
 * 연결이 끊겼다 다시 붙으면 그사이 놓친 것까지 다시 세요.
 */
const listeners = new Set()
let count = 0
let userId = null
let stop = null

function setCount(n) {
  count = n
  listeners.forEach((fn) => fn(n))
}

function start(id) {
  userId = id
  let alive = true
  const load = () => get('/api/market/threads/unread-count')
    .then((r) => alive && userId === id && setCount(r.count))
    .catch(() => {})
  load()
  const off = subscribe('/user/queue/market', (ev) => {
    if (ev.type === 'MESSAGE' || ev.type === 'READ') load()
  })
  let was = null
  const offStatus = onStatus((s) => {
    if (s !== 'connected') { if (was === 'connected') was = 'lost'; return }
    if (was === 'lost') load()
    was = 'connected'
  })
  stop = () => {
    alive = false
    off()
    offStatus()
    stop = null
    userId = null
  }
}

export default function useMarketUnread() {
  const user = useLoginUser()
  const id = user?.id ?? null
  const [value, setValue] = useState(count)
  useEffect(() => {
    if (id == null) {
      setValue(0)
      return undefined
    }
    // 다른 계정으로 바뀌었으면 처음부터 다시
    if (userId !== id) {
      stop?.()
      setCount(0)
      start(id)
    }
    listeners.add(setValue)
    setValue(count)
    return () => {
      listeners.delete(setValue)
      if (listeners.size === 0) stop?.()
    }
  }, [id])
  return id == null ? 0 : value
}

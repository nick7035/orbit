import { useCallback, useEffect, useRef } from 'react'
import { onStatus, subscribe } from '../../../src/realtime.js'
import { afterReconnect } from '../../../src/reconnect.js'

// 화면으로 돌아왔을 때(15초 넘었으면), 맞는 알림이 왔을 때, 끊긴 연결이 돌아왔을 때 다시 받아요.
export default function useRefresh(reload, wants) {
  const last = useRef(Date.now())
  const filter = useRef()
  filter.current = wants
  const refresh = useCallback(() => {
    last.current = Date.now()
    reload()
  }, [reload])
  useEffect(() => {
    const back = () => {
      if (!document.hidden && Date.now() - last.current > 15000) refresh()
    }
    const off = subscribe('/user/queue/notifications', n => {
      if (filter.current(n)) refresh()
    })
    const offStatus = onStatus(afterReconnect(refresh)) // 끊긴 사이의 알림은 다시 오지 않아요
    document.addEventListener('visibilitychange', back)
    window.addEventListener('focus', back)
    window.addEventListener('online', refresh)
    return () => {
      off()
      offStatus()
      window.removeEventListener('online', refresh)
      window.removeEventListener('focus', back)
      document.removeEventListener('visibilitychange', back)
    }
  }, [refresh])
  return refresh
}

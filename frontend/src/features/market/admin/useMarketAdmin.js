import { useEffect, useSyncExternalStore } from 'react'
import { useLoginUser } from '../../../auth.js'
import { fetchAdminMe } from './adminApi.js'

/**
 * 지금 로그인한 사람이 마켓 관리자인지. { ready, admin, canAct }
 * 메뉴와 화면을 보여 줄지만 정해요. 진짜 권한은 서버가 요청마다 다시 확인해요.
 * 여러 곳(메뉴·계정 메뉴·화면)이 같이 써서 한 번 받은 것을 나눠 써요.
 */
const NOBODY = { ready: true, admin: false, canAct: false }
const WAIT = { ready: false, admin: false, canAct: false }
let cache = null // { userId, me }
let asking = null
const listeners = new Set()

function load(userId) {
  if (cache?.userId === userId || asking === userId) return
  asking = userId
  fetchAdminMe()
    .then((me) => ({ ready: true, ...me }))
    .catch(() => NOBODY)
    .then((me) => {
      if (asking !== userId) return // 그 사이 다른 계정으로 바뀌었어요
      asking = null
      cache = { userId, me }
      listeners.forEach((fn) => fn())
    })
}

const subscribe = (fn) => {
  listeners.add(fn)
  return () => listeners.delete(fn)
}
const read = () => cache

export default function useMarketAdmin() {
  const userId = useLoginUser()?.id ?? null
  const current = useSyncExternalStore(subscribe, read)
  useEffect(() => {
    if (userId != null) load(userId)
  }, [userId])
  if (userId == null) return NOBODY
  return current?.userId === userId ? current.me : WAIT
}

export const isAdminPath = (pathname) => /^\/market\/admin(\/|$)/.test(pathname)

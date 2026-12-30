import { useEffect, useSyncExternalStore } from 'react'
import { get } from '../../../api.js'
import { useLoginUser } from '../../../auth.js'

/** 내 마켓 약관 동의 상태 (GET /api/market/terms/me). 계정마다 한 번 받아 여러 화면이 같이 써요 */
let state = null // { userId, status } 또는 { userId, error }
let loading = null
const listeners = new Set()
const subscribe = (fn) => {
  listeners.add(fn)
  return () => listeners.delete(fn)
}
const read = () => state

function set(next) {
  state = next
  listeners.forEach((fn) => fn())
}

/** 서버가 돌려준 새 상태를 바로 써요 (동의하기·소식 받기를 누른 뒤) */
export function setMarketTerms(userId, status) {
  set({ userId, status })
}

export function loadMarketTerms(userId) {
  if (loading === userId) return
  loading = userId
  get('/api/market/terms/me')
    .then((status) => ({ status }), (e) => ({ error: e.message }))
    .then((result) => {
      if (loading !== userId) return // 그사이 다른 계정으로 바뀌었어요
      loading = null
      set({ userId, ...result })
    })
}

/** { user, status, error }. status·error 가 둘 다 없으면 확인하는 중 */
export default function useMarketTerms() {
  const user = useLoginUser()
  const userId = user?.id ?? null
  const current = useSyncExternalStore(subscribe, read)
  const mine = userId != null && current?.userId === userId ? current : null
  const known = Boolean(mine)
  useEffect(() => {
    if (userId != null && !known) loadMarketTerms(userId)
  }, [userId, known])
  return { user, status: mine?.status ?? null, error: mine?.error ?? '' }
}

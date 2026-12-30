import { useEffect, useSyncExternalStore } from 'react'
import { get } from '../../../api.js'
import { useLoginUser } from '../../../auth.js'

/**
 * 마켓에서 "일 받는 사람" 인지 (12/14 정기회의 혼합안).
 * 계정 종류를 따로 저장하지 않고, 마켓 프로필이 있는지로 정해요:
 *   개인 프로필이 있거나, 내가 속한 팀(크루)에 크루 프로필이 있으면 → 나의 스튜디오가 열려요.
 *   없으면 맡기기만 하는 사람 → 나의 스튜디오 메뉴를 숨기고 "일 받기 시작하기" 를 보여요.
 * 여러 화면이 같이 써서 한 번 받은 것을 나눠 써요. 프로필을 만들면 refreshMarketRole() 로 새로 받아요.
 */
let cache = null // { userId, mine }
let pending = null
const listeners = new Set()

function load(userId) {
  if (cache?.userId === userId) return Promise.resolve(cache.mine)
  if (pending?.userId === userId) return pending.promise
  const promise = get('/api/market/profiles/me')
    .then((mine) => {
      cache = { userId, mine }
      listeners.forEach((fn) => fn())
      return mine
    })
    .catch((e) => {
      // 못 받으면 막지 않아요: 일 받는 사람 메뉴를 그대로 보여 줘요 (서버가 권한을 다시 확인해요)
      cache = { userId, mine: null, failed: true }
      listeners.forEach((fn) => fn())
      throw e
    })
    .finally(() => {
      pending = null
    })
  pending = { userId, promise }
  return promise
}

/** 프로필을 만들거나 고친 뒤 부르면 위 막대·메뉴가 바로 바뀌어요 */
export function refreshMarketRole() {
  const userId = cache?.userId ?? pending?.userId
  cache = null
  if (userId != null) load(userId).catch(() => {})
}

export function roleOf(mine) {
  if (!mine) return { personal: null, crews: [], hasProfile: false }
  const crews = (mine.teams ?? []).filter((t) => t.profile)
  return { personal: mine.personal, crews, hasProfile: Boolean(mine.personal) || crews.length > 0 }
}

const subscribe = (fn) => {
  listeners.add(fn)
  return () => listeners.delete(fn)
}
const readCache = () => cache

/** { ready, hasProfile, personal, crews, mine }. 로그인 안 했으면 ready=true, hasProfile=false */
export default function useMarketRole() {
  const user = useLoginUser()
  const userId = user?.id ?? null
  // 화면을 그린 뒤 구독하기 전에 응답이 와도 놓치지 않아요 (놓치면 나의 스튜디오가 빈 화면으로 남았어요)
  const current = useSyncExternalStore(subscribe, readCache)
  useEffect(() => {
    if (userId != null) load(userId).catch(() => {})
  }, [userId])
  if (userId == null) return { ready: true, ...roleOf(null), mine: null }
  const mine = current?.userId === userId ? current.mine : null
  if (current?.userId === userId && current.failed) return { ready: true, personal: null, crews: [], hasProfile: true, mine: null }
  return { ready: Boolean(mine), ...roleOf(mine), mine }
}

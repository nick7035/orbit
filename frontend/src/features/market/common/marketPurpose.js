import { useSyncExternalStore } from 'react'
import { getLoginUser, onAuthChange } from '../../../auth.js'

/**
 * 마켓에 무엇을 하러 왔는지 (12/14 정기회의: 맡기기 / 개인 / 크루).
 * 계정에 저장하지 않고(회의 결정) 이 브라우저에만 둬요:
 *   - 이번 창(sessionStorage): 마켓 창을 새로 열면 다시 물어봐요
 *   - 지난번 선택(localStorage): 다시 물을 때 미리 골라 둬요
 * 한 브라우저를 여러 계정이 쓸 수 있어서 계정마다 따로 기억해요. 로그인 전에 고른 것은 로그인한 계정이 이어받아요.
 * 'client' = 의뢰인, 'solo' = 개인 전문가, 'crew' = 팀 전문가
 */
const NOW = 'orbit.market.purpose'
const LAST = 'orbit.market.purpose.last'
const SIDE = 'orbit.market.side' // 이번 창에서 보고 있는 쪽 (client / worker). 목적을 고르면 지워서 목적을 따라가요
export const PURPOSES = ['client', 'solo', 'crew']
const listeners = new Set()
const GUEST = 'guest'
const keyOf = (base, owner = getLoginUser()?.id ?? GUEST) => `${base}.${owner}`

function read(store, key) {
  try {
    const v = store.getItem(key)
    return PURPOSES.includes(v) ? v : null
  } catch {
    return null
  }
}

export function lastPurpose() {
  return read(localStorage, keyOf(LAST))
}

/** 목적을 정해요. null 이면 지워서 선택창을 다시 띄워요 */
export function setMarketPurpose(p) {
  try {
    sessionStorage.removeItem(keyOf(SIDE))
    if (p) {
      sessionStorage.setItem(keyOf(NOW), p)
      localStorage.setItem(keyOf(LAST), p)
    } else {
      sessionStorage.removeItem(keyOf(NOW))
    }
  } catch {
    // 저장소를 못 쓰면 이번 화면에서만 기억해요
  }
  listeners.forEach((fn) => fn())
}

/** 로그인 전에 고른 것을 지금 계정으로 옮겨요 (다음에 로그인하는 다른 계정에는 안 남게 지워요) */
function claimGuestChoice() {
  if (!getLoginUser()) return
  try {
    for (const [store, base] of [[sessionStorage, NOW], [localStorage, LAST]]) {
      const picked = read(store, keyOf(base, GUEST))
      if (picked) store.setItem(keyOf(base), picked)
      store.removeItem(keyOf(base, GUEST))
    }
  } catch {
    // 저장이 막힌 브라우저
  }
}

// 계정 구분 없이 저장하던 예전 값은 누구 것인지 몰라서 지워요
try {
  sessionStorage.removeItem(NOW)
  localStorage.removeItem(LAST)
} catch {
  // 저장이 막힌 브라우저
}
claimGuestChoice()
onAuthChange(() => {
  claimGuestChoice()
  listeners.forEach((fn) => fn())
})

const subscribe = (fn) => {
  listeners.add(fn)
  return () => listeners.delete(fn)
}
const readNow = () => read(sessionStorage, keyOf(NOW))

/** 지금 목적 (안 골랐으면 null). 고르거나 계정이 바뀌면 다시 그려요 */
export default function useMarketPurpose() {
  return useSyncExternalStore(subscribe, readNow)
}

export const isWorkerPurpose = (p) => p === 'solo' || p === 'crew'

/** 지금 전문가 쪽을 보고 있는지. 같이 쓰는 화면(둘러보기)에서 어느 메뉴를 보여 줄지 정해요 */
let sideMemory = null // 저장소를 못 쓰는 브라우저에서 이번 화면 동안만
function readWorkerSide() {
  let side = sideMemory
  try {
    side = sessionStorage.getItem(keyOf(SIDE))
  } catch {
    // 저장이 막힌 브라우저
  }
  return side ? side === 'worker' : isWorkerPurpose(readNow())
}
export function setWorkerSide(worker) {
  if (readWorkerSide() === worker) return
  sideMemory = worker ? 'worker' : 'client'
  try {
    sessionStorage.setItem(keyOf(SIDE), sideMemory)
  } catch {
    // 저장이 막힌 브라우저
  }
  listeners.forEach((fn) => fn())
}
export function useWorkerSide() {
  return useSyncExternalStore(subscribe, readWorkerSide)
}

import { useCallback, useSyncExternalStore } from 'react'

/**
 * 시계·D-day 가 같이 쓰는 "지금". 타이머는 하나만 두고, 초를 보는 곳이 없으면 분마다만 깨어나요.
 * 탭이 숨어 있으면 멈추고, 다시 보이면 바로 맞춰요.
 */
const listeners = new Map() // fn → 초가 필요한지
let now = Date.now()
let timer = null

function tick() {
  now = Date.now()
  listeners.forEach((_, fn) => fn())
  schedule()
}

function schedule() {
  clearTimeout(timer)
  timer = null
  if (!listeners.size || document.visibilityState === 'hidden') return
  const unit = [...listeners.values()].some(Boolean) ? 1000 : 60_000
  // 다음 초·분이 막 지난 때에 깨어나요 (조금씩 밀리지 않게 매번 다시 계산)
  timer = setTimeout(tick, unit - (Date.now() % unit) + 15)
}

function onVisibility() {
  if (document.visibilityState === 'hidden') {
    clearTimeout(timer)
    timer = null
  } else {
    tick()
  }
}

function subscribe(fn, seconds) {
  if (!listeners.size) document.addEventListener('visibilitychange', onVisibility)
  now = Date.now()
  listeners.set(fn, seconds)
  schedule()
  return () => {
    listeners.delete(fn)
    if (!listeners.size) document.removeEventListener('visibilitychange', onVisibility)
    schedule()
  }
}

/** 지금 시각(ms). seconds=false 면 분이 바뀔 때만 다시 그려요 */
export function useNow(seconds = false) {
  const unit = seconds ? 1000 : 60_000
  const sub = useCallback((fn) => subscribe(fn, seconds), [seconds])
  return useSyncExternalStore(sub, () => {
    if (!listeners.size) now = Date.now()
    return Math.floor(now / unit) * unit
  })
}

const KST_DATE = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit', day: '2-digit' })

/** 한국 날짜 YYYY-MM-DD */
export const todayKst = (time = Date.now()) => KST_DATE.format(time)

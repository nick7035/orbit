/** 어두운 모드. 저장 열쇠(orbit.theme)와 표시(html 의 data-theme)는 Orbit 의 src/theme.js 와 같아요 */
import { useSyncExternalStore } from 'react'

const KEY = 'orbit.theme'
const listeners = new Set()

function subscribe(fn) {
  listeners.add(fn)
  return () => listeners.delete(fn)
}

const read = () => document.documentElement.dataset.theme === 'dark'

export function useDark() {
  return useSyncExternalStore(subscribe, read)
}

function apply(next) {
  if (next === 'dark') document.documentElement.dataset.theme = 'dark'
  else delete document.documentElement.dataset.theme
}

if (typeof window !== 'undefined') {
  window.addEventListener('storage', (e) => {
    if (e.key !== KEY && e.key !== null) return
    apply(e.key === KEY ? e.newValue : null)
    listeners.forEach((fn) => fn())
  })
}

export function toggleTheme() {
  const next = read() ? 'light' : 'dark'
  apply(next)
  try {
    localStorage.setItem(KEY, next)
  } catch {
    // 저장이 막힌 브라우저에서도 이번 화면에서는 바뀌어요
  }
  listeners.forEach((fn) => fn())
}

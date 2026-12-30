import { useSyncExternalStore } from 'react'

const KEY = 'orbit.theme'
const listeners = new Set()

let current
let locked = false // 라이트로만 보여 주는 화면 (마켓)
function read() {
  if (current === undefined) {
    try {
      current = localStorage.getItem(KEY) === 'dark' ? 'dark' : 'light'
    } catch {
      current = 'light'
    }
    apply(current)
  }
  return current
}

function apply(theme) {
  if (typeof document === 'undefined') return
  if (theme === 'dark') document.documentElement.dataset.theme = 'dark'
  else delete document.documentElement.dataset.theme
  if (typeof window !== 'undefined' && window.orbitDesktop?.isDesktop) {
    document.documentElement.dataset.desktop = 'true'
    if (window.orbitDesktop.platform) document.documentElement.dataset.platform = window.orbitDesktop.platform
    if (!locked) window.orbitDesktop.setTheme?.(theme) // 앱은 받은 값을 저장해서, 고정한 화면이 Orbit 창까지 바꾸지 않게 해요
  }
}

if (typeof window !== 'undefined') {
  window.addEventListener('storage', (e) => {
    if (locked || (e.key !== KEY && e.key !== null)) return
    current = e.key === KEY && e.newValue === 'dark' ? 'dark' : 'light'
    apply(current)
    listeners.forEach((fn) => fn())
  })
}

/**
 * 이 화면은 늘 라이트로 보여 줘요 (마켓, 12/29). 화면을 그리기 전에 한 번만 불러요.
 * 저장된 값은 Orbit·커뮤니티와 같이 쓰니까 지우거나 바꾸지 않아요.
 */
export function lockLight() {
  locked = true
  current = 'light'
  apply(current)
}

export function setTheme(next) {
  if (locked) return
  const value = next === 'dark' ? 'dark' : 'light'
  current = value
  apply(value)
  try {
    localStorage.setItem(KEY, value)
  } catch {
    // 저장이 막힌 환경에서도 현재 세션 테마는 유지돼요
  }
  listeners.forEach((fn) => fn())
}

export function toggleTheme() {
  setTheme(read() === 'dark' ? 'light' : 'dark')
}

function subscribe(fn) {
  listeners.add(fn)
  return () => listeners.delete(fn)
}

// 미리 그린 소개 페이지는 라이트 모습이라, 이어받는 순간에는 라이트로 맞추고 바로 실제 값으로 바꿔요
const serverTheme = () => 'light'

export function useTheme() {
  return useSyncExternalStore(subscribe, read, serverTheme)
}

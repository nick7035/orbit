import { useEffect, useLayoutEffect, useRef } from 'react'
import { useLocation, useNavigationType } from 'react-router-dom'

/**
 * 화면을 옮길 때 스크롤 위치.
 *   링크로 새 화면에 가면 맨 위에서, 뒤로·앞으로 가면 아까 보던 자리에서 시작해요.
 * 목록은 서버에서 받은 뒤에야 길어져서, 브라우저에 맡기면 뒤로 갔을 때 자리를 잃어요.
 * 그래서 자리를 직접 기억해 두고, 화면이 그만큼 길어질 때까지 잠깐 기다렸다가 맞춰요.
 * 앱의 맨 위(App · MarketApp)에서 한 번만 불러요.
 */
const KEY = 'orbit.scrollPlaces'
const MAX = 60 // 기억할 화면 수
const HOLD_MS = 300 // 화면이 뜨면서 맨 위로 올리는 것까지 기다려요
const WAIT_MS = 3000 // 이만큼 기다려도 안 길어지면 그만둬요

function readPlaces() {
  try {
    return new Map(JSON.parse(sessionStorage.getItem(KEY)) ?? [])
  } catch {
    return new Map()
  }
}

/** 새로 고침이나 다른 사이트에서 뒤로 온 게 아니라 새로 연 화면인지 */
function freshVisit() {
  const type = performance.getEntriesByType?.('navigation')[0]?.type
  return type !== 'reload' && type !== 'back_forward'
}

export default function useScrollPlace() {
  const { key, pathname, hash } = useLocation()
  const navType = useNavigationType()
  const now = useRef({ id: null, path: null, restoring: false })
  const id = `${key}:${pathname}`
  const places = useRef(null)
  if (!places.current) {
    places.current = readPlaces()
    if (freshVisit()) places.current.delete(id) // 새로 연 화면은 맨 위에서
  }

  useEffect(() => {
    const before = window.history.scrollRestoration
    window.history.scrollRestoration = 'manual'
    const onScroll = () => {
      if (now.current.restoring) return
      places.current.delete(now.current.id) // 최근 것이 뒤로 가게
      places.current.set(now.current.id, window.scrollY)
    }
    const save = () => {
      try {
        sessionStorage.setItem(KEY, JSON.stringify([...places.current].slice(-MAX)))
      } catch {
        // 저장이 막힌 브라우저에서는 이번 화면에서만 기억해요
      }
    }
    window.addEventListener('scroll', onScroll, { passive: true })
    window.addEventListener('pagehide', save)
    return () => {
      window.history.scrollRestoration = before
      window.removeEventListener('scroll', onScroll)
      window.removeEventListener('pagehide', save)
    }
  }, [])

  // 그리기 전에 지금 화면을 바꿔 둬야, 앞 화면의 자리를 새 화면의 자리로 덮어쓰지 않아요
  useLayoutEffect(() => {
    const moved = now.current.path !== pathname
    now.current = { id, path: pathname, restoring: false }
    if (navType !== 'POP') {
      if (moved && !hash) window.scrollTo(0, 0) // 같은 화면에서 거르기·탭만 바꾸면 그대로 둬요
      return undefined
    }
    const y = places.current.get(id) ?? 0
    if (!y) {
      if (moved && !hash) window.scrollTo(0, 0)
      return undefined
    }

    const started = performance.now()
    let frame = 0
    now.current.restoring = true
    const stop = () => {
      cancelAnimationFrame(frame)
      now.current.restoring = false
      events.forEach((e) => window.removeEventListener(e, stop))
    }
    const events = ['wheel', 'touchstart', 'pointerdown', 'keydown'] // 직접 움직이면 바로 손을 떼요
    const tick = () => {
      const spent = performance.now() - started
      window.scrollTo(0, y)
      const there = Math.abs(window.scrollY - y) < 2
      if ((there && spent > HOLD_MS) || spent > WAIT_MS) stop()
      else frame = requestAnimationFrame(tick)
    }
    events.forEach((e) => window.addEventListener(e, stop, { passive: true }))
    tick()
    return stop
  }, [id]) // eslint-disable-line react-hooks/exhaustive-deps
}

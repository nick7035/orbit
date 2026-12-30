/**
 * 뒤로 · 앞으로 가기로 돌아오면 보던 목록과 자리를 그대로 보여 줘요.
 * 방문(주소 기록 한 칸)마다 목록과 스크롤 자리를 기억해요. 목록은 이 탭의 메모리에만, 자리는 새로고침해도 남게 sessionStorage 에 둬요.
 */
import { useCallback, useLayoutEffect, useState } from 'react'
import { useLocation, useNavigationType } from 'react-router-dom'
import { put } from './recent.js'

const LISTS = 30
const SPOTS = 100
const SPOT_KEY = 'orbit.community.spots'
const GIVE_UP = 8000 // 자료가 이보다 늦으면 자리를 찾지 않아요
const SETTLE = 1000 // 자리를 찾은 뒤에도 위쪽 칸이 늦게 채워질 수 있어서 이만큼은 자리를 지켜요
const HANDS = ['wheel', 'touchstart', 'pointerdown', 'keydown'] // 사람이 움직이면 그만둬요

const lists = new Map() // `${방문}/${이름}` → 받은 쪽들
let spots = new Map() // `${방문}${주소}` → 스크롤 자리
try {
  spots = new Map(JSON.parse(sessionStorage.getItem(SPOT_KEY) ?? '[]'))
  // 새로 들어온 첫 화면의 방문 이름은 늘 'default' 라서, 예전에 들어왔을 때의 자리를 쓰지 않게 지워요
  if (performance.getEntriesByType('navigation')[0]?.type === 'navigate') {
    for (const id of [...spots.keys()]) if (id.startsWith('default/')) spots.delete(id)
  }
} catch {
  // 못 읽으면 처음부터 기억해요
}

/** [돌아온 화면이면 그때의 값, 지금 값을 기억하기]. name 에는 계정과 조건을 같이 넣어요 */
export function useBackKeep(name) {
  const { key } = useLocation()
  const type = useNavigationType()
  const id = `${key}/${name}`
  const [found] = useState(() => (type === 'POP' ? lists.get(id) : undefined))
  const keep = useCallback((value) => put(lists, id, value, LISTS), [id])
  return [found, keep]
}

/** 돌아오면 보던 자리로 내려가요. 화면 전체에서 한 번만 불러요 */
export function useBackScroll() {
  const { key, pathname, search } = useLocation()
  const id = `${key}${pathname}${search}`
  const type = useNavigationType()

  // 자리는 여기서 돌려 놓아요. 브라우저는 목록이 오기 전에 돌려 놓으려다 끝까지 못 내려가요.
  // 새로고침할 때만 브라우저에 맡겨요
  useLayoutEffect(() => {
    const mine = () => { window.history.scrollRestoration = 'manual' }
    const leave = () => {
      window.history.scrollRestoration = 'auto'
      try {
        sessionStorage.setItem(SPOT_KEY, JSON.stringify([...spots]))
      } catch {
        // 저장이 막힌 브라우저: 새로고침하면 자리만 잊어요
      }
    }
    mine()
    window.addEventListener('pageshow', mine)
    window.addEventListener('pagehide', leave)
    return () => {
      window.removeEventListener('pageshow', mine)
      window.removeEventListener('pagehide', leave)
      window.history.scrollRestoration = 'auto'
    }
  }, [])

  useLayoutEffect(() => {
    const want = type === 'POP' ? spots.get(id) : undefined
    if (want === 0) window.scrollTo(0, 0)
    let finding = want > 0
    let last = window.scrollY
    let timer

    const room = () => document.documentElement.scrollHeight - window.innerHeight
    const go = () => {
      window.scrollTo({ top: want, behavior: 'instant' })
      if (room() >= want - 1 && !timer) timer = setTimeout(stop, SETTLE)
    }
    const watch = new ResizeObserver(() => finding && go())
    const giveUp = setTimeout(() => stop(), finding ? GIVE_UP : 0)
    function stop() {
      if (finding) last = window.scrollY
      finding = false
      watch.disconnect()
      clearTimeout(timer)
      clearTimeout(giveUp)
      HANDS.forEach((name) => window.removeEventListener(name, stop, true))
    }
    // 찾는 동안의 움직임(짧은 화면에서 위로 밀린 것)은 기억하지 않아요
    const onScroll = () => {
      if (finding) return
      last = window.scrollY
      put(spots, id, last, SPOTS)
    }
    window.addEventListener('scroll', onScroll, { passive: true })
    if (finding) {
      HANDS.forEach((name) => window.addEventListener(name, stop, { capture: true, passive: true }))
      watch.observe(document.body)
      go()
    }
    return () => {
      put(spots, id, finding ? want : last, SPOTS)
      stop()
      window.removeEventListener('scroll', onScroll)
    }
  }, [id])
}

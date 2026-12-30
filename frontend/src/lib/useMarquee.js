import { useCallback, useEffect, useRef } from 'react'
import { edgeScroll, moved, pickedBy, rectOf } from './marquee.js'
import './marquee.css'

/**
 * 빈 곳을 끌어 여러 개 고르기 (클라우드 · 문서가 같이 써요). 마우스 왼쪽 단추만 — 손가락 · 펜은 스크롤이에요.
 * 고를 수 있는 것은 data-pick="file:12" 처럼 적힌 것. 스크롤 칸에는 position: relative 가 있어야 해요.
 * 좌표는 스크롤한 내용 기준이라, 끄는 중에 스크롤해도 시작점이 따라가요.
 *
 * @param canStart 누른 곳에서 시작해도 되는지 (target)
 * @param current  지금 고른 것들의 이름
 * @param onPick   고른 것들의 이름 (Set)
 * @returns 스크롤 칸의 onPointerDown
 */
export default function useMarquee({ canStart, current, onPick }) {
  const session = useRef(null)
  const latest = useRef(null)
  latest.current = { canStart, current, onPick }
  useEffect(() => () => session.current?.(), [])

  return useCallback((down) => {
    if (down.pointerType !== 'mouse' || down.button !== 0 || !latest.current.canStart(down.target)) return
    if (onScrollbar(down.target, down.clientX, down.clientY)) return
    session.current?.()
    const area = down.currentTarget
    const additive = down.ctrlKey || down.metaKey || down.shiftKey
    const before = [...latest.current.current()]
    let pointer = { x: down.clientX, y: down.clientY }
    const point = () => {
      const r = area.getBoundingClientRect()
      return { x: pointer.x - r.left - area.clientLeft + area.scrollLeft, y: pointer.y - r.top - area.clientTop + area.scrollTop }
    }
    const from = point()
    let box = null
    let frame = 0

    const update = () => {
      const rect = rectOf(from, point())
      // 내용 밖으로 네모가 나가면 스크롤 칸이 끝없이 늘어나요
      rect.right = Math.min(rect.right, area.scrollWidth)
      rect.bottom = Math.min(rect.bottom, area.scrollHeight)
      Object.assign(box.style, {
        left: `${rect.left}px`, top: `${rect.top}px`, width: `${rect.right - rect.left}px`, height: `${rect.bottom - rect.top}px`,
      })
      const origin = area.getBoundingClientRect()
      const dx = area.scrollLeft - origin.left - area.clientLeft
      const dy = area.scrollTop - origin.top - area.clientTop
      const items = [...area.querySelectorAll('[data-pick]')].map((el) => {
        const r = el.getBoundingClientRect()
        return { key: el.dataset.pick, rect: { left: r.left + dx, top: r.top + dy, right: r.right + dx, bottom: r.bottom + dy } }
      })
      latest.current.onPick(pickedBy(rect, items, additive ? before : []))
    }
    const scroll = () => {
      const r = area.getBoundingClientRect()
      const by = edgeScroll(pointer.y, r.top, r.bottom)
      if (by) area.scrollTop += by // 스크롤 알림이 다시 그려요
      frame = requestAnimationFrame(scroll)
    }
    const begin = () => {
      box = document.createElement('div')
      box.className = 'marquee-box'
      area.append(box)
      area.style.userSelect = 'none'
      window.getSelection()?.removeAllRanges()
      area.addEventListener('scroll', update)
      frame = requestAnimationFrame(scroll)
    }
    const move = (e) => {
      pointer = { x: e.clientX, y: e.clientY }
      if (!box) {
        if (!moved(from, point())) return
        begin()
      }
      e.preventDefault()
      update()
    }
    /** 끝난 직후의 click 한 번은 막아요. 안 막으면 빈 곳 누르기가 방금 고른 것을 풀어요 */
    const swallowClick = () => {
      const stop = (e) => { e.preventDefault(); e.stopPropagation() }
      window.addEventListener('click', stop, true)
      // 창 밖에서 놓으면 click 이 오지 않아서 꼭 풀어 줘요
      setTimeout(() => window.removeEventListener('click', stop, true), 0)
    }
    const clear = () => {
      cancelAnimationFrame(frame)
      area.removeEventListener('scroll', update)
      box?.remove()
      area.style.userSelect = ''
      window.removeEventListener('pointermove', move)
      window.removeEventListener('keydown', key, true)
      window.removeEventListener('dragstart', noDrag, true)
    }
    const end = () => {
      clear()
      window.removeEventListener('pointerup', up)
      window.removeEventListener('pointercancel', end)
      window.removeEventListener('blur', end)
      session.current = null
    }
    const up = () => {
      if (box) swallowClick()
      end()
    }
    // Esc: 시작 전으로 되돌려요. 단추를 아직 누르고 있어서, 뗄 때의 click 은 여전히 막아야 해요
    const key = (e) => {
      if (e.key !== 'Escape' || !box) return
      e.preventDefault()
      e.stopPropagation()
      latest.current.onPick(new Set(before))
      clear()
    }
    const noDrag = (e) => { if (box) e.preventDefault() }

    window.addEventListener('pointermove', move)
    window.addEventListener('pointerup', up)
    window.addEventListener('pointercancel', end)
    window.addEventListener('blur', end)
    window.addEventListener('keydown', key, true)
    window.addEventListener('dragstart', noDrag, true)
    session.current = end
  }, [])
}

/** 스크롤 막대를 누른 것인지 */
function onScrollbar(el, x, y) {
  if (el.scrollWidth <= el.clientWidth && el.scrollHeight <= el.clientHeight) return false
  const r = el.getBoundingClientRect()
  return x - r.left - el.clientLeft >= el.clientWidth || y - r.top - el.clientTop >= el.clientHeight
}

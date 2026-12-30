import { useCallback, useRef, useState } from 'react'
import './splitter.css'

/** 두 칸을 나눈 크기(앞 칸의 %). null 이면 기본 크기. 이 브라우저에 기억해요 */
export function useSplit(key) {
  const [split, setSplit] = useState(() => {
    try {
      const n = Number(localStorage.getItem(key))
      return n > 0 && n < 100 ? n : null
    } catch {
      return null
    }
  })
  const change = useCallback((next) => {
    setSplit(next)
    try {
      if (next == null) localStorage.removeItem(key)
      else localStorage.setItem(key, String(next))
    } catch { /* 저장이 막혀 있으면 이번에만 */ }
  }, [key])
  return [split, change]
}

/**
 * 두 칸 사이의 선. 끌거나 화살표 키로 크기를 바꾸고, 두 번 누르면(Home) 기본 크기로 돌아가요.
 * 끄는 동안에는 부모의 CSS 변수(varName)만 바꿔요. 화면 전체를 매번 다시 그리면 버벅여요
 *   axis    'x' 좌우 · 'y' 위아래
 *   unit    CSS 변수에 붙일 단위. flex 비율로 쓸 때는 비워요
 *   percent (앞 칸의 px, 전체 px) => 앞 칸의 %. 최소 크기는 여기서 지켜요
 *   area    (선) => { start, size } 나누는 범위. 안 주면 부모 전체예요
 */
export default function Splitter({ axis = 'x', className = '', label, varName, unit = '%', value, fallback = 50, percent, area, onChange, resizing, onResizing }) {
  const grab = useRef(null) // { bar, offset, from, last }
  const vertical = axis === 'y'
  const at = (e) => (vertical ? e.clientY : e.clientX)
  const startOf = (el) => {
    const r = el.getBoundingClientRect()
    return vertical ? r.top : r.left
  }
  const areaOf = (el) => {
    if (area) return area(el)
    const r = el.parentElement.getBoundingClientRect()
    return vertical ? { start: r.top, size: r.height } : { start: r.left, size: r.width }
  }

  const start = (e) => {
    if (e.button !== 0) return
    e.currentTarget.setPointerCapture(e.pointerId)
    grab.current = { bar: e.currentTarget, offset: at(e) - startOf(e.currentTarget), from: at(e), last: null }
  }
  const move = (e) => {
    const g = grab.current
    if (!g || (g.last == null && Math.abs(at(e) - g.from) < 3)) return // 그냥 누른 것은 크기를 바꾸지 않아요
    const box = areaOf(g.bar)
    const first = g.last == null
    g.last = percent(at(e) - g.offset - box.start, box.size)
    g.bar.parentElement.style.setProperty(varName, `${g.last}${unit}`)
    if (first) onResizing(true)
  }
  const end = () => {
    const g = grab.current
    grab.current = null
    if (g?.last == null) return
    onChange(g.last)
    onResizing(false)
  }
  const nudge = (el, by) => {
    const box = areaOf(el)
    onChange(percent(startOf(el) - box.start + (box.size * by) / 100, box.size))
  }
  const [back, forward] = vertical ? ['ArrowUp', 'ArrowDown'] : ['ArrowLeft', 'ArrowRight']

  return (
    <div className={`splitter is-${axis}${resizing ? ' is-on' : ''} ${className}`} role="separator" tabIndex={0}
      aria-orientation={vertical ? 'horizontal' : 'vertical'} aria-label={label}
      aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(value ?? fallback)}
      title={resizing ? undefined : `${vertical ? '위아래' : '좌우'}로 끌어서 크기 조절 · 두 번 누르면 처음 크기로`}
      onPointerDown={start} onPointerMove={move} onPointerUp={end} onPointerCancel={end} onLostPointerCapture={end}
      onDoubleClick={() => onChange(null)}
      onKeyDown={(e) => {
        if (e.key === back) nudge(e.currentTarget, -4)
        else if (e.key === forward) nudge(e.currentTarget, 4)
        else if (e.key === 'Home') onChange(null)
        else return
        e.preventDefault()
      }} />
  )
}

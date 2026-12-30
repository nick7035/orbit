import { useEffect, useRef, useState } from 'react'
import './zoom-image.css'

const MIN = 1
const MAX = 8
const STEP = 1.2
const clamp = (v) => Math.min(MAX, Math.max(MIN, v))

/**
 * 마우스 휠로 확대·축소하는 사진 (팀 대화·팀 클라우드 미리보기, 1:1 대화 사진 크게 보기).
 * - 휠: 마우스가 있는 곳을 기준으로 확대·축소 (1배 ~ 8배)
 * - 확대한 뒤에는 끌어서 옮기고, 사진을 한 번 누르거나 배율 버튼을 누르면 원래대로
 * - 1배일 때 한 번 누르면 그 자리를 2배로
 * 감싼 칸을 꽉 채우고 넘치는 부분은 잘라요. 사진 크기 제한(max-width 등)은 바깥 CSS 그대로예요.
 */
export default function ZoomImage({ src, alt, className = '' }) {
  const box = useRef(null)
  const [view, setView] = useState({ s: 1, x: 0, y: 0 })
  const viewRef = useRef(view)
  const drag = useRef(null)
  const justDragged = useRef(false) // 끌어서 옮긴 뒤 따라오는 click 은 바깥(창 닫기)으로 보내지 않아요
  // 휠은 그리기 전에 여러 번 올 수 있어서, 바꾼 값을 ref 에도 바로 적어 다음 휠이 그 값에서 이어 가게 해요
  const apply = (v) => {
    viewRef.current = v
    setView(v)
  }
  const reset = () => apply({ s: 1, x: 0, y: 0 })

  // 새 사진이면 원래 크기로
  useEffect(() => { reset() }, [src]) // eslint-disable-line react-hooks/exhaustive-deps

  /** 칸 가운데를 0 으로 한 화면 좌표 p 를 기준으로 배율을 next 로 */
  const zoomAt = (next, px, py) => {
    const { s, x, y } = viewRef.current
    const s2 = clamp(next)
    if (s2 === 1) return reset()
    // p 아래에 있던 사진의 점이 확대 뒤에도 p 아래에 있게 옮겨요
    apply({ s: s2, x: px - (s2 / s) * (px - x), y: py - (s2 / s) * (py - y) })
  }

  const pointOf = (e) => {
    const r = box.current.getBoundingClientRect()
    return [e.clientX - (r.left + r.width / 2), e.clientY - (r.top + r.height / 2)]
  }

  // 휠은 페이지 스크롤을 막아야 해서 passive: false 로 직접 걸어요
  useEffect(() => {
    const el = box.current
    if (!el) return undefined
    const onWheel = (e) => {
      if (e.ctrlKey && Math.abs(e.deltaY) < 1) return
      e.preventDefault()
      const [px, py] = pointOf(e)
      // 휠 한 칸(약 100px)에 1.2배쯤. 터치패드처럼 잘게 오면 조금씩, 크게 오면 많이 (한 번에 2배까지)
      const px100 = e.deltaMode === 1 ? e.deltaY * 33 : e.deltaMode === 2 ? e.deltaY * 400 : e.deltaY
      const factor = Math.min(2, Math.max(0.5, STEP ** (-px100 / 100)))
      zoomAt(viewRef.current.s * factor, px, py)
    }
    el.addEventListener('wheel', onWheel, { passive: false })
    return () => el.removeEventListener('wheel', onWheel)
  }, [])

  const onPointerDown = (e) => {
    if (e.button !== 0) return
    drag.current = { id: e.pointerId, sx: e.clientX, sy: e.clientY, x: view.x, y: view.y, moved: false }
  }
  const onPointerMove = (e) => {
    const d = drag.current
    if (!d || d.id !== e.pointerId || viewRef.current.s === 1) return
    const dx = e.clientX - d.sx
    const dy = e.clientY - d.sy
    if (!d.moved && Math.hypot(dx, dy) < 4) return
    if (!d.moved) box.current.setPointerCapture?.(e.pointerId)
    d.moved = true
    apply({ ...viewRef.current, x: d.x + dx, y: d.y + dy })
  }
  const onPointerUp = (e) => {
    const d = drag.current
    drag.current = null
    justDragged.current = !!d?.moved
    if (!d || d.moved || e.target.tagName !== 'IMG') return
    // 끌지 않고 사진을 눌렀어요: 1배면 그 자리를 2배로, 확대 중이면 원래대로
    if (viewRef.current.s === 1) zoomAt(2, ...pointOf(e))
    else reset()
  }

  const zoomed = view.s > 1
  return (
    <div ref={box} className={`zoom-img${zoomed ? ' is-zoomed' : ''} ${className}`}
      onPointerDown={onPointerDown} onPointerMove={onPointerMove} onPointerUp={onPointerUp}
      onPointerCancel={() => { drag.current = null }}
      // 바깥(창 닫기 등)으로 누르기가 새지 않게: 사진을 누른 건 여기서 끝내요
      onClick={(e) => {
        if (e.target.tagName === 'IMG' || justDragged.current) e.stopPropagation()
        justDragged.current = false
      }}>
      <img src={src} alt={alt} draggable={false}
        style={{ transform: `translate(${view.x}px, ${view.y}px) scale(${view.s})` }}
        title="휠로 확대·축소, 누르면 2배" />
      {zoomed && (
        <button type="button" className="zoom-img-reset" onClick={(e) => { e.stopPropagation(); reset() }}
          title="원래 크기로">
          {Math.round(view.s * 100)}%
        </button>
      )}
    </div>
  )
}

import { useEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'

/**
 * 공통 말풍선. 앱에 한 번만 달아 두면(main.jsx) 아래 요소에 마우스를 올리거나 키보드(Tab)로 가면 설명이 떠요.
 *   - data-tip="내려받기" 가 붙은 요소 (가장 먼저 써요. 짧게)
 *   - 아이콘 버튼(.icon-btn) → title, 없으면 aria-label
 * title 이 있는 요소는 말풍선이 떠 있는 동안 title 을 잠깐 떼어서 브라우저 기본 말풍선과 겹치지 않게 해요.
 * 손가락(터치)으로 누를 때는 띄우지 않아요.
 */
const TARGET = '[data-tip], .icon-btn'
const SHOW_DELAY = 300
const GAP = 8 // 요소와 말풍선 사이
const EDGE = 8 // 화면 가장자리 여백

function textOf(el) {
  return (el.dataset.tip || el.dataset.tipTitle || el.getAttribute('title') || el.getAttribute('aria-label') || '').trim()
}

export default function TooltipLayer() {
  const [tip, setTip] = useState(null) // { text, el }
  const [pos, setPos] = useState(null) // { left, top, below }
  const bubbleRef = useRef(null)
  const current = useRef(null)
  const timer = useRef(null)

  useEffect(() => {
    const restoreTitle = (el) => {
      if (el?.dataset.tipTitle !== undefined) {
        el.setAttribute('title', el.dataset.tipTitle)
        delete el.dataset.tipTitle
      }
    }
    const hide = () => {
      clearTimeout(timer.current)
      restoreTitle(current.current)
      current.current = null
      setTip(null)
    }
    const show = (el) => {
      const text = textOf(el)
      if (!text) return
      if (el.hasAttribute('title')) {
        el.dataset.tipTitle = el.getAttribute('title')
        el.removeAttribute('title')
      }
      setTip({ text, el })
    }
    const start = (el, delay) => {
      if (current.current === el) return
      hide()
      current.current = el
      // 마우스는 조금 기다렸다가, 바로 지나가는 건 띄우지 않아요. 기다리는 동안 기본 말풍선이 먼저 뜨지 않게 title 은 미리 떼요
      if (el.hasAttribute('title')) {
        el.dataset.tipTitle = el.getAttribute('title')
        el.removeAttribute('title')
      }
      timer.current = setTimeout(() => current.current === el && show(el), delay)
    }

    const onOver = (e) => {
      if (e.pointerType === 'touch') return
      const el = e.target.closest?.(TARGET)
      if (el && textOf(el)) start(el, SHOW_DELAY)
    }
    const onOut = (e) => {
      if (!current.current) return
      // 같은 버튼 안의 아이콘으로 옮겨 간 건 나간 게 아니에요
      if (e.relatedTarget && current.current.contains(e.relatedTarget)) return
      if (e.target.closest?.(TARGET) === current.current) hide()
    }
    const onFocus = (e) => {
      const el = e.target.closest?.(TARGET)
      // 키보드로 왔을 때만 (마우스로 누른 뒤 남은 포커스에는 띄우지 않아요)
      if (el && textOf(el) && el.matches(':focus-visible')) start(el, 0)
    }
    const onBlur = (e) => {
      if (e.target.closest?.(TARGET) === current.current) hide()
    }
    const onKey = (e) => {
      if (e.key === 'Escape' && current.current) hide()
    }

    document.addEventListener('pointerover', onOver)
    document.addEventListener('pointerout', onOut)
    document.addEventListener('focusin', onFocus)
    document.addEventListener('focusout', onBlur)
    document.addEventListener('pointerdown', hide, true)
    document.addEventListener('keydown', onKey)
    window.addEventListener('scroll', hide, true)
    window.addEventListener('resize', hide)
    return () => {
      document.removeEventListener('pointerover', onOver)
      document.removeEventListener('pointerout', onOut)
      document.removeEventListener('focusin', onFocus)
      document.removeEventListener('focusout', onBlur)
      document.removeEventListener('pointerdown', hide, true)
      document.removeEventListener('keydown', onKey)
      window.removeEventListener('scroll', hide, true)
      window.removeEventListener('resize', hide)
      hide()
    }
  }, [])

  // 그린 뒤 크기를 재서 위치를 정해요: 기본은 위쪽 가운데, 위가 좁으면 아래, 좌우는 화면 안으로
  useEffect(() => {
    if (!tip || !bubbleRef.current) {
      setPos(null)
      return
    }
    // 창이 열리는 중이거나 사진을 받아 창이 커지면 버튼이 움직여요. 떠 있는 동안 버튼을 따라가요
    let frame = 0
    let last = ''
    const place = () => {
      frame = requestAnimationFrame(place)
      if (!bubbleRef.current) return
      const r = tip.el.getBoundingClientRect()
      const b = bubbleRef.current.getBoundingClientRect()
      const key = [r.left, r.top, r.width, r.height, b.width, b.height].join()
      if (key === last) return
      last = key
      if (!r.width && !r.height) return setPos(null) // 버튼이 사라졌어요
      const below = r.top - GAP - b.height < EDGE
      const top = below ? r.bottom + GAP : r.top - GAP - b.height
      const left = Math.min(Math.max(r.left + r.width / 2 - b.width / 2, EDGE), window.innerWidth - b.width - EDGE)
      setPos({ left, top, below })
    }
    place()
    return () => cancelAnimationFrame(frame)
  }, [tip])

  if (!tip) return null
  return createPortal(
    <div ref={bubbleRef} role="tooltip" className={`tooltip${pos ? ' is-on' : ''}${pos?.below ? ' is-below' : ''}`}
      style={pos ? { left: pos.left, top: pos.top } : { left: -9999, top: -9999 }}>
      {tip.text}
    </div>,
    document.body,
  )
}

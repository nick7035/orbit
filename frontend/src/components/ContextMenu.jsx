import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import Icon from './Icon.jsx'
import './context-menu.css'

/**
 * 앱 공통 우클릭 메뉴 (팀 대화 메시지·채팅방, 할 일 카드, 왼쪽 메뉴, 빈 곳).
 * 화면 맨 위(body)에 띄워서 애니메이션·스크롤 영역에 잘리지 않아요.
 *
 *   <ContextMenu x={...} y={...} label="메뉴 이름" items={items} onClose={...} />
 *   items: [
 *     { key, label, icon, onSelect, danger?, disabled?, hint?, tip? },  // hint: 오른쪽 작은 글 (단축키 등), tip: 올려 두면 보이는 글 (잘리는 긴 이름)
 *     { divider: true },
 *     { title: '단계 옮기기' },                                     // 묶음 제목
 *   ]
 * ↑↓·Home·End 로 고르고 Enter, Esc·바깥 누르기·스크롤로 닫혀요. 닫히면 열기 전 자리로 포커스를 돌려줘요.
 */
export default function ContextMenu({ x, y, items, label, onClose }) {
  const ref = useRef(null)
  const [pos, setPos] = useState({ left: x, top: y, ready: false })
  const returnTo = useRef(typeof document !== 'undefined' ? document.activeElement : null)

  useLayoutEffect(() => {
    const el = ref.current
    if (!el) return
    const { width, height } = el.getBoundingClientRect()
    const m = 8
    let left = x
    let top = y
    if (left + width > window.innerWidth - m) left = Math.max(m, x - width)
    if (top + height > window.innerHeight - m) top = Math.max(m, window.innerHeight - m - height)
    setPos({ left, top, ready: true })
    el.querySelector('[role="menuitem"]:not(:disabled)')?.focus({ preventScroll: true })
  }, [x, y])

  // onClose 를 그때그때 새로 넘겨도(인라인 함수) 열려 있는 동안 정리·포커스 되돌리기가 돌지 않게 ref 로 들고 있어요
  const closeRef = useRef(onClose)
  closeRef.current = onClose
  useEffect(() => {
    const close = () => closeRef.current()
    const onDown = (e) => {
      if (!ref.current?.contains(e.target)) close()
    }
    const onKey = (e) => {
      if (e.key === 'Escape') {
        e.preventDefault()
        close()
      }
    }
    document.addEventListener('pointerdown', onDown, true)
    document.addEventListener('keydown', onKey)
    window.addEventListener('scroll', close, true)
    window.addEventListener('resize', close)
    window.addEventListener('blur', close)
    const back = returnTo.current
    const menuEl = ref.current
    return () => {
      document.removeEventListener('pointerdown', onDown, true)
      document.removeEventListener('keydown', onKey)
      window.removeEventListener('scroll', close, true)
      window.removeEventListener('resize', close)
      window.removeEventListener('blur', close)
      // 고른 항목이 다른 곳(댓글 칸 등)으로 포커스를 옮겼으면 그대로 둬요
      const now = document.activeElement
      const lost = !now || now === document.body || menuEl?.contains(now)
      if (lost && back && document.contains(back)) back.focus?.({ preventScroll: true })
    }
  }, [])

  const onKeyDown = (e) => {
    const list = [...ref.current.querySelectorAll('[role="menuitem"]:not(:disabled)')]
    const i = list.indexOf(document.activeElement)
    let next = null
    if (e.key === 'ArrowDown') next = (i + 1) % list.length
    else if (e.key === 'ArrowUp') next = (i - 1 + list.length) % list.length
    else if (e.key === 'Home') next = 0
    else if (e.key === 'End') next = list.length - 1
    else if (e.key === 'Tab') {
      e.preventDefault()
      onClose()
      return
    }
    if (next == null) return
    e.preventDefault()
    list[next]?.focus()
  }

  return createPortal(
    <div
      ref={ref}
      className={`ctx-menu${pos.ready ? ' is-ready' : ''}`}
      role="menu"
      aria-label={label}
      style={{ left: pos.left, top: pos.top }}
      onKeyDown={onKeyDown}
      onContextMenu={(e) => e.preventDefault()}
    >
      {items.map((it, i) => {
        if (it.divider) return <div key={`d${i}`} className="ctx-menu-divider" role="separator" />
        if (it.title) return <div key={`t${i}`} className="ctx-menu-title" role="presentation">{it.title}</div>
        return (
          <button
            key={it.key}
            type="button"
            role="menuitem"
            className={`ctx-menu-item${it.danger ? ' is-danger' : ''}`}
            disabled={it.disabled}
            title={it.tip}
            onClick={() => {
              onClose()
              it.onSelect()
            }}
          >
            {it.icon ? <Icon name={it.icon} size={15} /> : <span className="ctx-menu-noicon" aria-hidden="true" />}
            <span className="ctx-menu-label">{it.label}</span>
            {it.hint && <span className="ctx-menu-hint">{it.hint}</span>}
          </button>
        )
      })}
    </div>,
    document.body,
  )
}

/** 메뉴 항목 정리: 앞뒤·연달아 나오는 구분선과, 아래 항목이 없는 묶음 제목을 빼요 */
export function tidyMenu(items) {
  const out = []
  items.forEach((it, i) => {
    if (!it) return
    if (it.divider && (!out.length || out.at(-1).divider)) return
    if (it.title) {
      const rest = items.slice(i + 1)
      const nextReal = rest.findIndex((x) => x && (x.divider || x.title || x.key))
      if (nextReal < 0 || !rest[nextReal].key) return
    }
    out.push(it)
  })
  while (out.length && (out.at(-1).divider || out.at(-1).title)) out.pop()
  return out
}

/** 글을 클립보드로 (권한이 막힌 브라우저는 예전 방식으로). 됐으면 true */
export async function copyToClipboard(text) {
  try {
    await navigator.clipboard.writeText(text)
    return true
  } catch {
    const ta = document.createElement('textarea')
    ta.value = text
    ta.setAttribute('readonly', '')
    ta.style.position = 'fixed'
    ta.style.opacity = '0'
    document.body.appendChild(ta)
    ta.select()
    const ok = document.execCommand('copy')
    ta.remove()
    return ok
  }
}

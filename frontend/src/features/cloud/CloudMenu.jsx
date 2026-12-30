import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import Icon from '../../components/Icon.jsx'
import Modal from '../../components/Modal.jsx'
import { MENU_ITEMS, resetMenuConfig } from './cloudMenu.js'

/**
 * 우클릭 메뉴. items: [{ key, label, icon, danger, disabled, hint, onClick }]
 * 바깥을 누르거나 Esc · 스크롤 · 창 크기가 바뀌면 닫혀요. ↑↓ 로 고르고 Enter 로 실행해요.
 */
export function ContextMenu({ x, y, items, onClose, onCustomize }) {
  const ref = useRef(null)
  const [pos, setPos] = useState({ left: x, top: y })

  useLayoutEffect(() => {
    const el = ref.current
    if (!el) return
    const r = el.getBoundingClientRect()
    setPos({
      left: Math.max(8, Math.min(x, window.innerWidth - r.width - 8)),
      top: Math.max(8, Math.min(y, window.innerHeight - r.height - 8)),
    })
    el.querySelector('button:not(:disabled)')?.focus({ preventScroll: true })
  }, [x, y, items.length])

  useEffect(() => {
    const close = () => onClose()
    const onDown = (e) => { if (!ref.current?.contains(e.target)) onClose() }
    const onKey = (e) => {
      if (e.key === 'Escape') { e.preventDefault(); onClose(); return }
      if (e.key !== 'ArrowDown' && e.key !== 'ArrowUp') return
      e.preventDefault()
      const btns = [...ref.current.querySelectorAll('button:not(:disabled)')]
      if (!btns.length) return
      const i = btns.indexOf(document.activeElement)
      const next = e.key === 'ArrowDown' ? (i + 1) % btns.length : (i - 1 + btns.length) % btns.length
      btns[next].focus()
    }
    window.addEventListener('mousedown', onDown, true)
    window.addEventListener('keydown', onKey)
    window.addEventListener('resize', close)
    window.addEventListener('scroll', close, true)
    window.addEventListener('blur', close)
    return () => {
      window.removeEventListener('mousedown', onDown, true)
      window.removeEventListener('keydown', onKey)
      window.removeEventListener('resize', close)
      window.removeEventListener('scroll', close, true)
      window.removeEventListener('blur', close)
    }
  }, [onClose])

  return (
    // is-ready: 앱 공통 우클릭 메뉴(components/context-menu.css)와 클래스 이름이 같아서,
    // 그쪽 규칙(처음엔 투명, is-ready 가 붙으면 보임)에 맞춰 붙여 둬요. 빼면 메뉴가 안 보여요
    <div className="ctx-menu is-ready" role="menu" ref={ref} style={pos} onContextMenu={(e) => e.preventDefault()}>
      {items.map((it, i) => (
        <div key={it.key} className="ctx-row">
          {it.danger && i > 0 && <hr className="ctx-sep" />}
          <button type="button" role="menuitem" className={`ctx-item${it.danger ? ' is-danger' : ''}`} disabled={it.disabled}
            onClick={() => { onClose(); it.onClick?.() }}>
            <Icon name={it.icon} size={15} />
            <span className="ctx-label">{it.label}</span>
            {it.hint && <small className="ctx-hint">{it.hint}</small>}
          </button>
        </div>
      ))}
      {items.length === 0 && <p className="ctx-empty">보여 줄 메뉴가 없어요</p>}
      {onCustomize && (
        <>
          <hr className="ctx-sep" />
          <button type="button" role="menuitem" className="ctx-item is-sub" onClick={() => { onClose(); onCustomize() }}>
            <Icon name="sliders" size={15} />
            <span className="ctx-label">메뉴 설정…</span>
          </button>
        </>
      )}
    </div>
  )
}

/** 우클릭 메뉴 고치기: 보일 항목 고르기 · 순서 바꾸기 · 처음대로 */
export function MenuSettings({ config, onChange, onClose }) {
  const label = (key) => MENU_ITEMS.find((i) => i.key === key)
  const toggle = (key) => onChange(config.map((c) => (c.key === key ? { ...c, on: !c.on } : c)))
  const move = (i, d) => {
    const j = i + d
    if (j < 0 || j >= config.length) return
    const out = [...config]
    ;[out[i], out[j]] = [out[j], out[i]]
    onChange(out)
  }
  return (
    <Modal title="우클릭 메뉴 설정" onClose={onClose} width={440}
      footer={<>
        <button type="button" className="btn btn-ghost" onClick={() => onChange(resetMenuConfig())}>처음대로</button>
        <button type="button" className="btn btn-primary" onClick={onClose}>완료</button>
      </>}>
      <p className="muted menu-set-note">파일을 우클릭했을 때 보일 항목을 고르고, 위·아래 버튼으로 순서를 바꿔요. 이 브라우저에만 저장돼요.</p>
      <ul className="menu-set-list">
        {config.map((c, i) => {
          const it = label(c.key)
          return (
            <li key={c.key} className={c.on ? '' : 'is-off'}>
              <label className="menu-set-check">
                <input type="checkbox" checked={c.on} onChange={() => toggle(c.key)} />
                <Icon name={it.icon} size={15} />
                <span>{it.label.replace('…', '')}</span>
              </label>
              <span className="menu-set-move">
                <button type="button" className="icon-btn" aria-label={`${it.label} 위로`} disabled={i === 0} onClick={() => move(i, -1)}><Icon name="arrowUp" size={14} /></button>
                <button type="button" className="icon-btn" aria-label={`${it.label} 아래로`} disabled={i === config.length - 1} onClick={() => move(i, 1)}><Icon name="arrowDown" size={14} /></button>
              </span>
            </li>
          )
        })}
      </ul>
    </Modal>
  )
}

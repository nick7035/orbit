import { useEffect, useId, useRef, useState } from 'react'
import Icon from '../../../components/Icon.jsx'

/**
 * 마켓 거르기 줄의 고르기 (가격대 · 정렬). 기본 <select> 는 운영체제 목록이 떠서 마켓 모양과 안 맞아요.
 * 둥근 칸을 누르면 아래에 목록이 열려요. 바깥을 누르거나 Esc 면 닫혀요. ↑↓ · Enter 로도 골라요.
 *
 *   <PickMenu label="가격대" value={price} options={[{ value: '', label: '가격 전체' }, …]} onChange={setPrice} />
 *
 * @param label   화면 읽기용 이름 (칸에는 고른 값이 보여요)
 * @param active  기본값이 아닌 걸 골랐을 때 칸을 진하게 (거르기가 걸려 있다는 표시)
 */
export default function PickMenu({ label, value, options, onChange, active = false }) {
  const [open, setOpen] = useState(false)
  const [cursor, setCursor] = useState(0)
  const box = useRef(null)
  const listId = useId()
  const current = options.find((o) => o.value === value) ?? options[0]

  useEffect(() => {
    if (!open) return
    const close = (e) => { if (!box.current?.contains(e.target)) setOpen(false) }
    document.addEventListener('pointerdown', close)
    return () => document.removeEventListener('pointerdown', close)
  }, [open])

  const show = () => {
    setCursor(Math.max(0, options.findIndex((o) => o.value === value)))
    setOpen(true)
  }
  const pick = (v) => {
    setOpen(false)
    if (v !== value) onChange(v)
  }
  const onKey = (e) => {
    if (e.key === 'Escape' && open) { e.preventDefault(); setOpen(false); return }
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
      e.preventDefault()
      if (!open) return show()
      const step = e.key === 'ArrowDown' ? 1 : -1
      setCursor((c) => (c + step + options.length) % options.length)
      return
    }
    if ((e.key === 'Enter' || e.key === ' ') && open) {
      e.preventDefault()
      pick(options[cursor].value)
    }
  }

  return (
    <div className={`mk-pick${open ? ' is-open' : ''}${active ? ' is-active' : ''}`} ref={box}>
      <button type="button" className="mk-pick-btn" aria-label={`${label}: ${current.label}`}
        aria-haspopup="listbox" aria-expanded={open} aria-controls={open ? listId : undefined}
        onClick={() => (open ? setOpen(false) : show())} onKeyDown={onKey}>
        <span>{current.label}</span>
        <Icon name="chevronDown" size={15} className="mk-pick-caret" />
      </button>
      {open && (
        <ul className="mk-pick-list" role="listbox" id={listId} aria-label={label}>
          {options.map((o, i) => (
            <li key={o.value || 'all'} role="option" aria-selected={o.value === value}
              className={`mk-pick-opt${i === cursor ? ' is-cursor' : ''}`}
              onPointerEnter={() => setCursor(i)} onClick={() => pick(o.value)}>
              <span>{o.label}</span>
              {o.value === value && <Icon name="check" size={15} />}
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}

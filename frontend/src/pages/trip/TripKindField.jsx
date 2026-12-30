import { useEffect, useId, useRef, useState } from 'react'
import Icon from '../../components/Icon.jsx'
import { KIND_SUGGESTIONS } from './tripCodes.js'

/**
 * 일정 종류 칸: 직접 적거나, 오른쪽 ▾ 를 눌러 자주 쓰는 종류에서 골라요.
 * (브라우저 자동 목록은 칸을 누르기만 해도 떠서, 목록은 화살표를 눌렀을 때만 열어요)
 */
export default function TripKindField({ value, onChange, placeholder = '종류' }) {
  const [open, setOpen] = useState(false)
  const boxRef = useRef(null)
  const inputRef = useRef(null)
  const listId = useId()

  useEffect(() => {
    if (!open) return undefined
    const onDown = (e) => {
      if (!boxRef.current?.contains(e.target)) setOpen(false)
    }
    document.addEventListener('mousedown', onDown)
    return () => document.removeEventListener('mousedown', onDown)
  }, [open])

  const pick = (k) => {
    onChange(k)
    setOpen(false)
    inputRef.current?.focus()
  }

  const onKeyDown = (e) => {
    if (e.key === 'Escape' && open) {
      // 목록만 닫아요 (일정 창은 그대로)
      e.stopPropagation()
      e.preventDefault()
      setOpen(false)
    } else if (e.key === 'ArrowDown' && e.altKey) {
      e.preventDefault()
      setOpen(true)
    }
  }

  return (
    <div className="trip-kind-field" ref={boxRef} onKeyDown={onKeyDown}>
      <input ref={inputRef} value={value} onChange={(e) => onChange(e.target.value)} maxLength={20}
        placeholder={placeholder} aria-label="종류" />
      <button type="button" className="trip-kind-toggle" aria-label="종류 목록 열기" aria-haspopup="listbox"
        aria-expanded={open} aria-controls={listId} onClick={() => setOpen((o) => !o)}>
        <Icon name="chevronDown" size={16} />
      </button>
      {open && (
        <ul id={listId} className="trip-kind-list" role="listbox" aria-label="자주 쓰는 종류">
          {KIND_SUGGESTIONS.map((k) => (
            <li key={k} role="option" aria-selected={k === value}>
              <button type="button" className={k === value ? 'is-on' : ''} onClick={() => pick(k)}>{k}</button>
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}

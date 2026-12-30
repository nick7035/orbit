import { useCallback, useState } from 'react'
import Icon from '../../../components/Icon.jsx'

/** 켜짐·꺼짐 하나를 이 브라우저에 기억해요 */
export function useRemembered(key, initial) {
  const [on, setOn] = useState(() => {
    try {
      const saved = localStorage.getItem(key)
      return saved == null ? initial : saved === '1'
    } catch {
      return initial
    }
  })
  const change = useCallback((next) => {
    setOn(next)
    try {
      localStorage.setItem(key, next ? '1' : '0')
    } catch { /* 저장이 막혀 있으면 이번에만 */ }
  }, [key])
  return [on, change]
}

/** 여행 계획 목차: 사이드바의 "여행 계획" 메뉴 아래에 붙고, 화살표로 접었다 펴요 */
export default function PlanOutline({ list, here, open, onOpen, daysOpen, onDays, onJump }) {
  return (
    <>
      <button type="button" className="icon-btn pl-outline-toggle" aria-expanded={open} aria-controls="pl-outline"
        aria-label={open ? '목차 접기' : '목차 펴기'} title={open ? '목차 접기' : '목차 펴기'} onClick={() => onOpen(!open)}>
        <Icon name="chevronDown" size={14} className={`pl-outline-fold${open ? ' is-open' : ''}`} />
      </button>
      {open && (
        <ul id="pl-outline" className="pl-outline" aria-label="여행 계획 목차">
          {list.map((o) => (
            <li key={o.id}>
              <button type="button" className={`${o.sub ? 'is-sub' : ''}${here === o.id ? ' is-on' : ''}`} aria-current={here === o.id ? 'true' : undefined}
                aria-expanded={o.fold ? daysOpen : undefined} onClick={() => (o.fold ? onDays(!daysOpen) : onJump(o.id))}>
                <span>{o.label}</span>
                {o.count > 0 && <small className="num muted">{o.count}</small>}
                {o.fold && <Icon name="chevronDown" size={14} className={`pl-outline-fold${daysOpen ? ' is-open' : ''}`} />}
              </button>
            </li>
          ))}
        </ul>
      )}
    </>
  )
}

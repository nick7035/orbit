import { useEffect, useId, useLayoutEffect, useRef, useState } from 'react'
import Icon from '../../../components/Icon.jsx'
import { formatDay } from '../../../format.js'

/**
 * 마켓 날짜 고르기. 기본 <input type="date"> 는 브라우저 달력이 떠서 마켓 모양과 안 맞아요.
 * 누르면 달력이 열리고, 날짜를 누르면 바로 골라지고 닫혀요. ←→↑↓ · PageUp/PageDown · Enter · Esc 로도 써요.
 *
 *   <DatePicker label="견적 마감일" value="2026-12-31" min="2026-12-24" max="2027-02-22" onChange={(day) => …} />
 *
 * value · min · max · onChange 값은 모두 'YYYY-MM-DD' 예요. <label> 안에 넣지 마세요 (글자를 눌러도 달력이 열려요).
 */
const WEEK = ['일', '월', '화', '수', '목', '금', '토']
const pad = (n) => String(n).padStart(2, '0')
const toDay = (d) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
const toDate = (day) => { const [y, m, d] = day.split('-').map(Number); return new Date(y, m - 1, d) }
const addDays = (day, n) => { const d = toDate(day); d.setDate(d.getDate() + n); return toDay(d) }
/** 달을 옮겨요. 1월 31일의 다음 달은 2월 마지막 날 */
const addMonths = (day, n) => {
  const d = toDate(day)
  const last = new Date(d.getFullYear(), d.getMonth() + n + 1, 0).getDate()
  return toDay(new Date(d.getFullYear(), d.getMonth() + n, Math.min(d.getDate(), last)))
}

export default function DatePicker({ label, value, min = '', max = '', onChange, active = false }) {
  const [open, setOpen] = useState(false)
  const [cursor, setCursor] = useState('') // 키보드로 짚고 있는 날. 이 날이 든 달을 보여 줘요
  const [shift, setShift] = useState(0)
  const box = useRef(null)
  const button = useRef(null)
  const panel = useRef(null)
  const moveFocus = useRef(false)
  const panelId = useId()
  const today = toDay(new Date())
  const clamp = (day) => (min && day < min ? min : max && day > max ? max : day)

  useEffect(() => {
    if (!open) return undefined
    const close = (e) => { if (!box.current?.contains(e.target)) setOpen(false) }
    document.addEventListener('pointerdown', close)
    return () => document.removeEventListener('pointerdown', close)
  }, [open])

  // 화면 오른쪽으로 넘치면 그만큼 왼쪽으로, 아래로 넘치면 보이는 곳까지 스크롤
  useLayoutEffect(() => {
    if (!open || !panel.current) return
    const left = box.current.getBoundingClientRect().left
    const room = document.documentElement.clientWidth - 12
    setShift(Math.min(0, Math.max(room - left - panel.current.offsetWidth, 12 - left)))
    panel.current.scrollIntoView({ block: 'nearest', behavior: 'instant' })
  }, [open])

  useEffect(() => {
    if (!open || !moveFocus.current) return
    moveFocus.current = false
    panel.current?.querySelector(`[data-day="${cursor}"]`)?.focus({ preventScroll: true }) // 스크롤은 위에서 한 번만
  }, [open, cursor])

  const show = () => {
    moveFocus.current = true
    setCursor(clamp(value || today))
    setOpen(true)
  }
  const hide = () => { setOpen(false); button.current?.focus() }
  const pick = (day) => { onChange(day); hide() }
  const go = (day) => { moveFocus.current = true; setCursor(clamp(day)) }

  const onKey = (e) => {
    if (!open) return
    if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); hide(); return }
    if (!e.target.dataset?.day) return
    const next = {
      ArrowLeft: () => addDays(cursor, -1), ArrowRight: () => addDays(cursor, 1),
      ArrowUp: () => addDays(cursor, -7), ArrowDown: () => addDays(cursor, 7),
      PageUp: () => addMonths(cursor, -1), PageDown: () => addMonths(cursor, 1),
    }[e.key]
    if (next) { e.preventDefault(); go(next()) }
  }

  const month = cursor.slice(0, 7)
  const first = cursor ? toDate(`${month}-01`) : null
  const blanks = first ? first.getDay() : 0
  const count = first ? new Date(first.getFullYear(), first.getMonth() + 1, 0).getDate() : 0
  const days = Array.from({ length: count }, (_, i) => `${month}-${pad(i + 1)}`)
  const canPrev = !min || `${month}-01` > min
  const canNext = !max || (days.length > 0 && days[days.length - 1] < max)

  return (
    <div className={`mk-date${open ? ' is-open' : ''}${active ? ' is-on' : ''}`} ref={box} onKeyDown={onKey}>
      <button type="button" className="mk-date-btn" ref={button} aria-label={`${label}: ${value ? formatDay(value) : '고르지 않음'}`}
        aria-haspopup="dialog" aria-expanded={open} aria-controls={open ? panelId : undefined}
        onClick={() => (open ? setOpen(false) : show())}>
        <Icon name="calendar" size={16} />
        <span>{value ? formatDay(value) : '날짜 고르기'}</span>
      </button>
      {open && (
        <div className="mk-date-panel" id={panelId} role="dialog" aria-label={`${label} 고르기`} ref={panel} style={{ left: shift }}>
          <div className="mk-date-head">
            <button type="button" aria-label="이전 달" disabled={!canPrev} onClick={() => setCursor(clamp(addMonths(cursor, -1)))}><Icon name="chevronLeft" size={16} /></button>
            <strong aria-live="polite">{first.getFullYear()}년 {first.getMonth() + 1}월</strong>
            <button type="button" aria-label="다음 달" disabled={!canNext} onClick={() => setCursor(clamp(addMonths(cursor, 1)))}><Icon name="chevron" size={16} /></button>
          </div>
          <div className="mk-date-grid">
            {WEEK.map((w) => <span key={w} className="mk-date-week" aria-hidden="true">{w}</span>)}
            {days.map((day, i) => (
              <button key={day} type="button" data-day={day} tabIndex={day === cursor ? 0 : -1}
                className={`mk-date-day${day === value ? ' is-picked' : ''}${day === today ? ' is-today' : ''}${(blanks + i) % 7 === 0 ? ' is-sun' : ''}`}
                style={i === 0 ? { gridColumnStart: blanks + 1 } : undefined}
                aria-label={formatDay(day)} aria-pressed={day === value} aria-current={day === today ? 'date' : undefined}
                disabled={(!!min && day < min) || (!!max && day > max)} onClick={() => pick(day)}>{i + 1}</button>
            ))}
          </div>
        </div>
      )}
    </div>
  )
}

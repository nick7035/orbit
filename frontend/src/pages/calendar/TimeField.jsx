import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import Icon from '../../components/Icon.jsx'
import Wheel from './Wheel.jsx'

/**
 * 시각 입력칸 ("오후 09:23"). 칸 어디를 눌러도 시간 고르기가 열려요.
 *   오전/오후 · 시 · 분 휠을 굴린 뒤 [확인]을 눌러야 바뀌어요.
 *   바깥을 누르거나 Esc·[취소]면 원래 시각 그대로예요.
 *   value / onChange 는 "HH:MM" (24시간)
 *   placeholder (선택): 값이 비어 있을 때 칸에 보일 글자 (예: "시간 없음"). 고르기 창은 오전 09:00 에서 시작해요.
 *     주지 않으면 지금처럼 빈 값도 "오전 09:00" 으로 보여요 (캘린더 일정 창은 그대로)
 * 모달 안에서 잘리지 않게 고르기 창은 body 에 띄워요
 */
const AMPM = [{ value: 'am', label: '오전' }, { value: 'pm', label: '오후' }]
const HOURS = Array.from({ length: 12 }, (_, i) => ({ value: i + 1, label: String(i + 1) }))
const MINUTES = Array.from({ length: 60 }, (_, i) => ({ value: i, label: String(i).padStart(2, '0') }))

const split = (hhmm) => {
  const [h, m] = (hhmm || '09:00').split(':').map(Number)
  return { ap: h < 12 ? 'am' : 'pm', h: h % 12 === 0 ? 12 : h % 12, m: m || 0 }
}
const join = ({ ap, h, m }) => `${String((h % 12) + (ap === 'pm' ? 12 : 0)).padStart(2, '0')}:${String(m).padStart(2, '0')}`
export const timeLabel = (hhmm) => {
  const { ap, h, m } = split(hhmm)
  return `${ap === 'am' ? '오전' : '오후'} ${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}`
}

/** 바깥을 눌러 닫을 때, 그 누름이 뒤의 버튼(입력칸·추가 등)까지 눌리지 않게 이번 클릭 하나를 삼켜요 */
function swallowNextClick() {
  const stop = (e) => {
    e.stopPropagation()
    e.preventDefault()
  }
  const done = () => window.setTimeout(() => window.removeEventListener('click', stop, true), 0)
  window.addEventListener('click', stop, true)
  window.addEventListener('mouseup', done, { capture: true, once: true })
}

export default function TimeField({ value, onChange, label, placeholder }) {
  const empty = !value && placeholder != null
  const [open, setOpen] = useState(false)
  const fieldRef = useRef(null)
  return (
    <>
      <button
        type="button"
        ref={fieldRef}
        className={`input cal-time-field${open ? ' is-open' : ''}${empty ? ' is-empty' : ''}`}
        onClick={() => setOpen((v) => !v)}
        aria-label={`${label} ${empty ? placeholder : timeLabel(value)}`}
        aria-haspopup="dialog"
        aria-expanded={open}
      >
        <span className="num">{empty ? placeholder : timeLabel(value)}</span>
        <Icon name="clock" size={16} />
      </button>
      {open && (
        <TimePopover
          anchor={fieldRef}
          value={value}
          label={label}
          onCancel={() => {
            setOpen(false)
            fieldRef.current?.focus()
          }}
          onConfirm={(next) => {
            onChange(next)
            setOpen(false)
            fieldRef.current?.focus()
          }}
        />
      )}
    </>
  )
}

function TimePopover({ anchor, value, label, onCancel, onConfirm }) {
  const [draft, setDraft] = useState(() => split(value))
  const [pos, setPos] = useState(null)
  const ref = useRef(null)
  const draftRef = useRef(draft)
  draftRef.current = draft
  const handlers = useRef({ onCancel, onConfirm })
  handlers.current = { onCancel, onConfirm }

  // 입력칸 바로 아래 (모자라면 위), 오른쪽 끝 맞춤
  useLayoutEffect(() => {
    const place = () => {
      const r = anchor.current?.getBoundingClientRect()
      const box = ref.current?.getBoundingClientRect()
      if (!r || !box) return
      const below = r.bottom + 6 + box.height <= window.innerHeight - 8
      const top = below ? r.bottom + 6 : Math.max(8, r.top - 6 - box.height)
      const left = Math.min(window.innerWidth - box.width - 8, Math.max(8, r.right - box.width))
      setPos({ top, left })
    }
    place()
    window.addEventListener('resize', place)
    window.addEventListener('scroll', place, true)
    return () => {
      window.removeEventListener('resize', place)
      window.removeEventListener('scroll', place, true)
    }
  }, [anchor])

  // 바깥 누르기·Esc 는 취소. 모달보다 먼저 받아서 모달까지 닫히지 않게 막아요
  useEffect(() => {
    ref.current?.querySelector('.cal-wheel-list')?.focus({ preventScroll: true })
    const onDown = (e) => {
      if (ref.current?.contains(e.target)) return
      e.stopPropagation()
      e.preventDefault()
      swallowNextClick()
      handlers.current.onCancel()
    }
    const onKey = (e) => {
      if (e.key === 'Escape') {
        e.stopPropagation()
        handlers.current.onCancel()
      } else if (e.key === 'Enter') {
        e.stopPropagation()
        // 아래 버튼(취소·확인)에 포커스가 있으면 그 버튼이 눌리게 둬요 (취소에서 Enter 를 쳤는데 저장되지 않게)
        if (document.activeElement?.closest?.('.cal-tp-foot button')) return
        e.preventDefault()
        handlers.current.onConfirm(join(draftRef.current))
      } else if (e.key === 'Tab') {
        // 고르기 창 안에서만 돌아요
        e.stopPropagation()
        const items = [...ref.current.querySelectorAll('.cal-wheel-list, .cal-tp-foot button')]
        const at = items.indexOf(document.activeElement)
        e.preventDefault()
        items[(at + (e.shiftKey ? -1 : 1) + items.length) % items.length]?.focus()
      }
    }
    document.addEventListener('mousedown', onDown, true)
    window.addEventListener('keydown', onKey, true)
    return () => {
      document.removeEventListener('mousedown', onDown, true)
      window.removeEventListener('keydown', onKey, true)
    }
  }, [])

  const set = (k) => (v) => setDraft((d) => ({ ...d, [k]: v }))
  // 11시 ↔ 12시 를 넘을 때마다 오전·오후가 바뀌어요 (행 번호 10 = 11시, 11 = 12시)
  const rollHour = (from, to) => {
    const flips = Math.floor((to + 1) / 12) - Math.floor((from + 1) / 12)
    if (flips % 2 !== 0) setDraft((d) => ({ ...d, ap: d.ap === 'am' ? 'pm' : 'am' }))
  }
  const preview = useMemo(() => timeLabel(join(draft)), [draft])

  return createPortal(
    <div
      className="cal-tp"
      ref={ref}
      role="dialog"
      aria-label={`${label} 고르기`}
      style={pos ? { top: pos.top, left: pos.left } : { visibility: 'hidden' }}
    >
      <div className="cal-tp-head">
        <span className="muted">{label}</span>
        <b className="num">{preview}</b>
      </div>
      <div className="cal-tp-wheels">
        <Wheel items={AMPM} value={draft.ap} onChange={set('ap')} label="오전 오후" width={64} />
        <Wheel items={HOURS} value={draft.h} onChange={set('h')} onRoll={rollHour} stepWheel label="시" width={56} loop />
        <span className="cal-tp-colon" aria-hidden="true">:</span>
        <Wheel items={MINUTES} value={draft.m} onChange={set('m')} stepWheel label="분" width={56} loop />
      </div>
      <div className="cal-tp-foot">
        <button type="button" className="btn btn-sm btn-secondary" onClick={onCancel}>취소</button>
        <button type="button" className="btn btn-sm btn-primary" onClick={() => onConfirm(join(draft))}>확인</button>
      </div>
    </div>,
    document.body,
  )
}

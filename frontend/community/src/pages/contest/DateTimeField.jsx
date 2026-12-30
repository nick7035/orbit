import { useEffect, useId, useRef, useState } from 'react'

/**
 * 날짜 + 시각 고르기 (값은 한국 시간 'YYYY-MM-DDTHH:mm', datetime-local 과 같은 모양)
 *   날짜: 브라우저 달력. 칸 어디를 눌러도 달력이 열려요
 *   시각: 10분 단위 휠 (오전·오후 / 시 / 분)
 *   min: 이보다 앞은 못 골라요. 앞을 고르면 min 으로 맞춰요
 */
export default function DateTimeField({ value, onChange, min = null, disabled = false, labelId }) {
  const date = value.slice(0, 10)
  const time = value.slice(11, 16) || '10:00'
  const clamp = (v) => (min && v < min ? min : v)
  const minTime = min && date === min.slice(0, 10) ? min.slice(11, 16) : null

  return (
    <div className="cm-dt" role="group" aria-labelledby={labelId}>
      <input
        type="date"
        className="cm-dt-date"
        required
        value={date}
        min={min?.slice(0, 10)}
        disabled={disabled}
        aria-label="날짜"
        onClick={(e) => {
          try { e.currentTarget.showPicker() } catch { /* 못 펼치는 브라우저는 그냥 칸에 써요 */ }
        }}
        onChange={(e) => e.target.value && onChange(clamp(`${e.target.value}T${time}`))}
      />
      <TimeWheel value={time} minTime={minTime} disabled={disabled || !date} onChange={(t) => onChange(clamp(`${date}T${t}`))} />
    </div>
  )
}

const ITEM = 36 // 휠 한 줄 높이(px). CSS 의 --cm-wheel-item 과 같아야 해요
const pad = (n) => String(n).padStart(2, '0')
const HOURS = [12, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11] // 화면 순서 (12시가 맨 위)

/** '21:50' → '오후 09:50' */
export const timeText = (t) => {
  const [h, m] = t.split(':').map(Number)
  return `${h < 12 ? '오전' : '오후'} ${pad(h % 12 === 0 ? 12 : h % 12)}:${pad(m)}`
}

function TimeWheel({ value, minTime, disabled, onChange }) {
  const [open, setOpen] = useState(false)
  const box = useRef(null)
  const button = useRef(null)
  const popId = useId()
  const [h, m] = value.split(':').map(Number)
  const [minH, minM] = minTime ? minTime.split(':').map(Number) : [-1, -1]
  const isPm = h >= 12
  // 분은 10분 단위. 서버에서 받은 값이 10분 단위가 아니면 그 값도 끼워 둬요
  const minutes = [0, 10, 20, 30, 40, 50]
  if (!minutes.includes(m)) minutes.push(m)
  minutes.sort((a, b) => a - b)

  const set = (hour, minute) => onChange(`${pad(hour)}:${pad(minute)}`)

  useEffect(() => {
    if (!open) return
    const away = (e) => { if (!box.current?.contains(e.target)) setOpen(false) }
    document.addEventListener('pointerdown', away)
    document.addEventListener('focusin', away) // Tab 으로 벗어날 때도 닫아요
    return () => {
      document.removeEventListener('pointerdown', away)
      document.removeEventListener('focusin', away)
    }
  }, [open])

  const close = () => {
    setOpen(false)
    button.current?.focus()
  }

  return (
    <div className="cm-dt-time" ref={box}>
      <button
        ref={button}
        type="button"
        className="cm-dt-time-button"
        disabled={disabled}
        aria-expanded={open}
        aria-controls={popId}
        aria-label={`시각 ${timeText(value)}`}
        onClick={() => setOpen((o) => !o)}
      >
        {timeText(value)}
      </button>
      {open && (
        <div
          id={popId}
          className="cm-wheel-pop"
          onKeyDown={(e) => {
            if (e.key === 'Escape') {
              e.preventDefault()
              e.stopPropagation()
              close()
            }
          }}
        >
          <div className="cm-wheel-cols">
            <Wheel
              label="오전 오후"
              items={[{ text: '오전', off: minH >= 12 }, { text: '오후', off: false }]}
              index={isPm ? 1 : 0}
              onPick={(i) => set((h % 12) + (i === 1 ? 12 : 0), m)}
            />
            <Wheel
              label="시"
              items={HOURS.map((n) => ({ text: pad(n), off: (n % 12) + (isPm ? 12 : 0) < minH }))}
              index={HOURS.indexOf(h % 12 === 0 ? 12 : h % 12)}
              onPick={(i) => set((HOURS[i] % 12) + (isPm ? 12 : 0), m)}
            />
            <Wheel
              label="분"
              items={minutes.map((n) => ({ text: pad(n), off: h === minH && n < minM }))}
              index={minutes.indexOf(m)}
              onPick={(i) => set(h, minutes[i])}
            />
          </div>
          <button type="button" className="btn btn-primary btn-sm cm-wheel-done" onClick={close}>완료</button>
        </div>
      )}
    </div>
  )
}

/** 휠 한 줄: 굴려서 가운데 온 값을 골라요. 눌러도 되고, 위·아래 화살표도 돼요 */
function Wheel({ label, items, index, onPick }) {
  const ref = useRef(null)
  const timer = useRef(null)
  const first = useRef(true)
  const uid = useId()
  const [settled, setSettled] = useState(0) // 굴리기를 마친 횟수

  // 고른 값이 가운데 오게 (처음엔 바로, 그다음엔 부드럽게).
  // 못 고르는 시각에 멈추면 값이 그대로라, 굴리기를 마칠 때마다 실제 값으로 되돌려요
  useEffect(() => {
    const el = ref.current
    if (!el) return
    const top = index * ITEM
    if (Math.abs(el.scrollTop - top) < 2) return
    el.scrollTo({ top, behavior: first.current ? 'instant' : 'smooth' })
    first.current = false
  }, [index, settled])
  useEffect(() => { first.current = false }, [])
  useEffect(() => () => clearTimeout(timer.current), [])

  // 굴리기가 멈추면 가운데 줄을 골라요
  const onScroll = () => {
    clearTimeout(timer.current)
    timer.current = setTimeout(() => {
      const el = ref.current
      if (!el) return
      const i = Math.max(0, Math.min(items.length - 1, Math.round(el.scrollTop / ITEM)))
      if (i === index) return
      onPick(i)
      setSettled((n) => n + 1)
    }, 120)
  }

  const onKeyDown = (e) => {
    const step = e.key === 'ArrowDown' ? 1 : e.key === 'ArrowUp' ? -1 : 0
    if (!step) return
    e.preventDefault()
    const i = index + step
    if (i >= 0 && i < items.length) onPick(i)
  }

  return (
    <div
      ref={ref}
      className="cm-wheel"
      role="listbox"
      tabIndex={0}
      aria-label={label}
      aria-activedescendant={`${uid}-${index}`}
      onScroll={onScroll}
      onKeyDown={onKeyDown}
    >
      {items.map((it, i) => (
        <div
          key={it.text}
          id={`${uid}-${i}`}
          role="option"
          aria-selected={i === index}
          aria-disabled={it.off || undefined}
          className={`cm-wheel-item${i === index ? ' is-on' : ''}${it.off ? ' is-off' : ''}`}
          onClick={() => onPick(i)}
        >
          {it.text}
        </div>
      ))}
    </div>
  )
}

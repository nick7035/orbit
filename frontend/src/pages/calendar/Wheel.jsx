import { useEffect, useRef, useState } from 'react'

/**
 * 휠 피커 한 줄 (아이폰 알람 시간 고르기처럼).
 * 휠·드래그로 굴리면 가운데 줄 값이 골라지고, 보이는 값을 누르면 그 값으로 굴러가요. ↑/↓ 키로 한 칸씩.
 *   <Wheel items={[{ value: 2026, label: '2026' }]} value={2026} onChange={setYear} label="연도" />
 *   loop: 끝에서 처음으로 이어져요 (59분 → 00분, 12시 → 1시)
 *   stepWheel: 마우스 휠 한 칸에 한 줄씩만 (터치패드는 일정 거리마다 한 줄)
 *   onRoll(from, to): 굴린 만큼의 행 번호 (loop 여도 끊기지 않고 이어지는 번호). 11시 → 12시 넘어감 같은 걸 셀 때
 * value 가 밖에서 바뀌면 (예: 시를 넘겨 오전·오후가 바뀜) 그 값으로 굴러가요
 */
export const WHEEL_ITEM = 30
export const WHEEL_ROWS = 5

export default function Wheel({ items, value, onChange, onRoll, stepWheel = false, label, width = 84, itemClass, loop = false }) {
  const len = items.length
  // 돌아가는 휠은 같은 목록을 넉넉히 이어 붙여요. 끝 가까이 갔을 때만, 멈춘 뒤 가운데 쪽 같은 값으로 옮겨요
  const copies = loop ? Math.max(7, Math.ceil(360 / len)) : 1
  const base = loop ? Math.floor(copies / 2) * len : 0
  const total = len * copies
  const ref = useRef(null)
  const frame = useRef(0)
  const idle = useRef(0)
  const start = base + Math.max(0, items.findIndex((it) => it.value === value))
  const [pos, setPos] = useState(start) // 가운데 줄에 있는 행 (이어 붙인 목록 기준)
  const last = useRef({ row: start, rolled: start, value }) // rolled: 옮겨도 이어지는 행 번호

  useEffect(() => {
    if (ref.current) ref.current.scrollTop = start * WHEEL_ITEM
    return () => {
      cancelAnimationFrame(frame.current)
      window.clearTimeout(idle.current)
    }
  }, []) // 열 때 한 번만

  // 밖에서 값이 바뀌면 가장 가까운 그 값 행으로 굴러가요
  useEffect(() => {
    if (value === last.current.value) return
    const idx = items.findIndex((it) => it.value === value)
    if (idx < 0) return
    const row = last.current.row
    let target = row - (row % len) + idx
    if (loop && Math.abs(target + len - row) < Math.abs(target - row)) target += len
    if (loop && Math.abs(target - len - row) < Math.abs(target - row)) target -= len
    last.current.value = value
    ref.current?.scrollTo({ top: target * WHEEL_ITEM, behavior: 'smooth' })
  }, [value, items, len, loop])

  // 휠 한 칸 = 한 줄. 연달아 굴리면 가던 목표에서 한 줄씩 더 가요
  const goal = useRef(null)
  useEffect(() => {
    const el = ref.current
    if (!el || !stepWheel) return undefined
    let acc = 0
    let settle = 0
    const onWheel = (e) => {
      e.preventDefault()
      acc += e.deltaMode === 1 ? e.deltaY * 40 : e.deltaY
      if (Math.abs(acc) < 40) return
      const dir = acc > 0 ? 1 : -1
      acc = 0
      const from = goal.current ?? last.current.row
      const row = Math.min(total - 1, Math.max(0, from + dir))
      goal.current = row
      el.scrollTo({ top: row * WHEEL_ITEM, behavior: 'smooth' })
      window.clearTimeout(settle)
      settle = window.setTimeout(() => { goal.current = null }, 300)
    }
    el.addEventListener('wheel', onWheel, { passive: false })
    return () => {
      el.removeEventListener('wheel', onWheel)
      window.clearTimeout(settle)
    }
  }, [stepWheel, total])

  const rowAt = (el) => Math.min(total - 1, Math.max(0, Math.round(el.scrollTop / WHEEL_ITEM)))

  const recenter = () => {
    const el = ref.current
    if (!el || !loop) return
    const row = rowAt(el)
    if (row >= len * 2 && row < total - len * 2) return // 아직 넉넉하면 그대로 (옮기는 순간 걸리지 않게)
    const centered = base + (row % len)
    el.scrollTop += (centered - row) * WHEEL_ITEM // 같은 값 줄이라 눈에는 안 보여요
    last.current.row = centered
    setPos(centered)
  }

  const onScroll = () => {
    cancelAnimationFrame(frame.current)
    frame.current = requestAnimationFrame(() => {
      const el = ref.current
      if (!el) return
      const row = rowAt(el)
      const prev = last.current
      if (row === prev.row) return
      const rolled = prev.rolled + (row - prev.row)
      const next = items[row % len].value
      onRoll?.(prev.rolled, rolled)
      last.current = { row, rolled, value: next }
      setPos(row)
      if (next !== prev.value) onChange(next)
    })
    if (!loop) return
    window.clearTimeout(idle.current)
    idle.current = window.setTimeout(recenter, 400)
  }
  const scrollToRow = (row) => ref.current?.scrollTo({ top: row * WHEEL_ITEM, behavior: 'smooth' })
  const onKeyDown = (e) => {
    if (e.key !== 'ArrowUp' && e.key !== 'ArrowDown') return
    e.preventDefault()
    scrollToRow(Math.min(total - 1, Math.max(0, last.current.row + (e.key === 'ArrowUp' ? -1 : 1))))
  }

  const rows = []
  for (let c = 0; c < copies; c++) {
    items.forEach((it, i) => rows.push({ it, row: c * len + i }))
  }

  return (
    <div className="cal-wheel" style={{ '--wheel-item': `${WHEEL_ITEM}px`, '--wheel-rows': WHEEL_ROWS, flexBasis: width, width }}>
      <span className="cal-wheel-band" aria-hidden="true" />
      <div
        className="cal-wheel-list"
        ref={ref}
        onScroll={onScroll}
        onKeyDown={onKeyDown}
        tabIndex={0}
        role="listbox"
        aria-label={label}
      >
        {rows.map(({ it, row }) => {
          const far = Math.min(3, Math.abs(row - pos))
          return (
            <button
              key={row}
              type="button"
              role="option"
              aria-selected={row === pos}
              tabIndex={-1}
              className={`cal-wheel-item num is-far${far}${itemClass ? ` ${itemClass(it.value)}` : ''}`}
              onClick={() => scrollToRow(row)}
            >
              {it.label}
            </button>
          )
        })}
      </div>
    </div>
  )
}

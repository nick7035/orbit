import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import Icon from '../../components/Icon.jsx'
import DayWeather from './DayWeather.jsx'
import { menuScope } from '../../components/AppContextMenu.jsx'
import { SCHEDULE_KINDS, formatDateLabel, formatShort, hhmm, labelOf, parseDate, sortDay, timeRange, todayKey, tripDays } from './tripCodes.js'

/**
 * 여행 일정 표 보기: 열 = 여행 날짜, 줄 = 30분 칸 (구글 캘린더 주 보기처럼).
 * 블록에는 제목과 시간만 보여요 (장소·메모는 눌러서 봐요).
 *
 * mode = 'view' (일정 보기): 일정을 누르면 간단한 정보(onOpen). 완료 체크만 돼요 (오른쪽 클릭). 추가·수정·옮기기는 안 돼요
 * mode = 'edit' (일정 편집):
 *   - 빈 칸에 마우스를 올리면 + 가 보이고, 누르면 그 날짜·시간으로 일정 추가 창(onAdd)
 *   - 일정을 누르면 수정 창(onEdit), 끌면 다른 시간·다른 날로 옮겨요(onMove, 10분 단위)
 *
 * 보기 모드에서 5일 이상이면 열을 접어요 (가로 스크롤 없이 한 화면에): 접힌 열은 날짜·몇 일차와 제목 앞 글자만.
 * 날짜나 일정을 누르면 그 열만 펼쳐지고 (한 번에 하나, 폭은 늘 280px), 펼친 열의 일정을 누르면 정보 창. 펼친 날은 기억해요 (rememberKey).
 * 편집 모드는 자세히 짜야 해서 항상 모든 열이 넓고, 넘치면 옆으로 스크롤해요.
 *
 * 기간 밖 날짜 열에는 새 일정을 넣을 수 없어요 (있는 일정은 고치고 옮길 수 있어요).
 * 시간 미정 일정은 맨 위 한 줄에. 체크인·체크아웃은 블록 위에 겹치는 얇은 표시.
 * 기본 07:00~24:00. 더 이르거나 늦은 일정이 있으면 그만큼 늘려요. 예전에 겹쳐 넣은 일정은 나란히 나눠 보여요.
 */
const SLOT_MIN = 30
const SLOT_PX = 24
const SNAP_MIN = 10
const MIN_BLOCK_PX = 12
const DEFAULT_FROM = 7 * 60
const DAY_END = 24 * 60
/** 이만큼(px) 움직여야 끌기로 봐요. 그보다 적으면 누르기 */
const DRAG_PX = 5
/** 보기 모드에서 이 날수부터 열을 접어요 */
const FOLD_FROM_DAYS = 5
const TIME_COL = 56
const FOLDED_COL = 64
/** 펼친 열의 폭 (여행 날수와 상관없이 늘 같아요) */
const OPEN_COL = 280
const WEEK = ['일', '월', '화', '수', '목', '금', '토']

function readOpenDay(key) {
  try {
    return key ? localStorage.getItem(key) : null
  } catch {
    return null
  }
}

const toMin = (t) => {
  const [h, m] = hhmm(t).split(':').map(Number)
  return h * 60 + m
}
const label = (min) => `${String(Math.floor(min / 60)).padStart(2, '0')}:${String(min % 60).padStart(2, '0')}`
const spanOf = (s) => Math.max(s.durationMinutes || 0, SLOT_MIN)
const endOf = (s) => Math.min(toMin(s.startTime) + spanOf(s), DAY_END)

/** 시간이 겹치는 블록끼리 나란히 놓을 줄(lane) 정하기 */
function layout(blocks) {
  const out = new Map()
  let cluster = []
  let clusterEnd = -1
  let lanes = []
  const flush = () => {
    cluster.forEach((b) => out.set(b.item.id, { ...out.get(b.item.id), lanes: lanes.length }))
    cluster = []
    lanes = []
  }
  for (const b of blocks) {
    if (b.start >= clusterEnd) flush()
    let lane = lanes.findIndex((end) => end <= b.start)
    if (lane < 0) lane = lanes.length
    lanes[lane] = b.end
    out.set(b.item.id, { lane })
    cluster.push(b)
    clusterEnd = Math.max(clusterEnd, b.end)
  }
  flush()
  return out
}

export default function ScheduleGrid({ info, items, days, clashIds, mode, rememberKey, weather = new Map(), onOpen, onAdd, onEdit, onMove, onToggleDone, onRemove }) {
  const trip = tripDays(info)
  const editing = mode === 'edit'
  const canAdd = (d) => editing && (!trip.length || trip.includes(d))

  // ── 접고 펼치기 (보기 모드 · 5일 이상) ──
  const folding = !editing && days.length >= FOLD_FROM_DAYS
  const [openDay, setOpenDayState] = useState(() => readOpenDay(rememberKey))
  // 기억한 날이 없거나 지금 날짜에 없으면: 여행 중이면 오늘, 아니면 1일차 (없으면 첫 날)
  const today = todayKey()
  const shownOpen = openDay === '' ? null
    : days.includes(openDay) ? openDay
      : days.includes(today) ? today : (trip.find((d) => days.includes(d)) ?? days[0])
  const setOpenDay = (d) => {
    setOpenDayState(d ?? '')
    try {
      if (rememberKey) localStorage.setItem(rememberKey, d ?? '')
    } catch {
      // 기억하지 못해도 이번에는 바뀌어요
    }
  }
  const isFolded = (d) => folding && d !== shownOpen
  const toggleDay = (d) => setOpenDay(shownOpen === d ? null : d)
  // 열 폭은 px 로 계산해요. 'fr'·'minmax' 는 브라우저가 중간값을 못 만들어서 펼칠 때 뚝 끊겨 보여요
  const scrollRef = useRef(null)
  const [boxWidth, setBoxWidth] = useState(0)
  useLayoutEffect(() => {
    const el = scrollRef.current
    if (!el || typeof ResizeObserver === 'undefined') return undefined
    const ro = new ResizeObserver(() => setBoxWidth(el.clientWidth))
    ro.observe(el)
    setBoxWidth(el.clientWidth)
    return () => ro.disconnect()
  }, [])
  const columns = useMemo(() => {
    if (!folding) return undefined
    const room = Math.max(0, boxWidth - TIME_COL - 1)
    if (!shownOpen) {
      // 모두 접혀 있으면 똑같이 나눠요
      const each = Math.max(FOLDED_COL, Math.floor(room / days.length))
      return `${TIME_COL}px ${days.map(() => `${each}px`).join(' ')}`
    }
    // 펼친 열은 늘 같은 폭, 남는 폭은 접힌 열들이 똑같이 나눠요 (좁은 화면이면 접힌 열은 최소 폭)
    const folded = Math.max(FOLDED_COL, Math.floor((room - OPEN_COL) / (days.length - 1)))
    return `${TIME_COL}px ${days.map((d) => (d === shownOpen ? `${OPEN_COL}px` : `${folded}px`)).join(' ')}`
  }, [folding, boxWidth, shownOpen, days])

  // 보여 줄 시간 범위 (30분 단위로 맞춰요)
  const [from, to] = useMemo(() => {
    let lo = DEFAULT_FROM
    let hi = DAY_END
    for (const s of items) {
      if (!s.startTime || !days.includes(s.day)) continue // 안 보이는 날의 일정이 시간축을 늘리지 않게
      lo = Math.min(lo, Math.floor(toMin(s.startTime) / SLOT_MIN) * SLOT_MIN)
      hi = Math.max(hi, Math.ceil(endOf(s) / SLOT_MIN) * SLOT_MIN)
    }
    return [lo, Math.min(hi, DAY_END)]
  }, [items, days])
  const slots = []
  for (let m = from; m < to; m += SLOT_MIN) slots.push(m)
  const height = slots.length * SLOT_PX
  const y = (min) => ((min - from) / SLOT_MIN) * SLOT_PX

  const byDay = useMemo(() => {
    const map = new Map(days.map((d) => [d, []]))
    items.forEach((s) => map.get(s.day)?.push(s))
    map.forEach((list, d) => map.set(d, sortDay(list)))
    return map
  }, [days, items])

  // ── 끌어서 옮기기 ──
  // 다른 날 열로 넘어가면 블록이 다른 열에서 다시 그려져서, 움직임은 블록이 아니라 창(window)에서 받아요
  const cols = useRef(new Map()) // day → 열 요소
  const justDragged = useRef(false)
  const [drag, setDrag] = useState(null) // { id, day, start }

  const dayAt = (clientX, fallback) => {
    for (const [d, el] of cols.current) {
      const r = el?.getBoundingClientRect()
      if (r && clientX >= r.left && clientX < r.right) return d
    }
    return fallback
  }
  // 끌던 중에 화면이 사라지면 창에 걸어 둔 리스너를 걷어내요 (옮기기도 보내지 않아요)
  const stopDrag = useRef(null)
  useEffect(() => () => stopDrag.current?.(), [])
  const onDown = (e, item) => {
    if (!editing || e.button !== 0) return
    const o = { x: e.clientX, y: e.clientY, start: toMin(item.startTime), moved: false, target: null }
    const move = (ev) => {
      const dx = ev.clientX - o.x
      const dy = ev.clientY - o.y
      if (!o.moved && Math.hypot(dx, dy) < DRAG_PX) return
      o.moved = true
      ev.preventDefault()
      const delta = Math.round((dy / SLOT_PX) * SLOT_MIN / SNAP_MIN) * SNAP_MIN
      // 옆 날로만 옮기면 시각은 그대로 둬요. 위아래로 옮길 때만 표 안(시작이 마지막 칸 안)으로 맞춰요.
      // 끝까지 표 안에 넣으려고 하면 긴 일정·자정 넘는 일정의 시작이 맨 위나 앞 시각으로 튀어요
      const start = delta === 0 ? o.start : Math.max(from, Math.min(o.start + delta, to - SNAP_MIN))
      o.target = { id: item.id, day: dayAt(ev.clientX, item.day), start }
      setDrag(o.target)
    }
    const detach = () => {
      window.removeEventListener('pointermove', move)
      window.removeEventListener('pointerup', up)
      window.removeEventListener('pointercancel', cancel)
      stopDrag.current = null
    }
    const finish = (commit) => {
      detach()
      setDrag(null)
      if (!o.moved) return
      // 끈 뒤에 따라오는 click 은 무시해요 (바로 풀어서 다음 누르기는 그대로)
      justDragged.current = true
      setTimeout(() => { justDragged.current = false }, 0)
      const t = o.target
      if (commit && t && (t.day !== item.day || t.start !== o.start)) onMove(item, t.day, label(t.start))
    }
    const up = () => finish(true)
    const cancel = () => finish(false)
    window.addEventListener('pointermove', move)
    window.addEventListener('pointerup', up)
    window.addEventListener('pointercancel', cancel)
    stopDrag.current = detach
  }
  const open = (item) => {
    if (justDragged.current) return
    // 접힌 열의 일정은 먼저 그 열을 펼쳐요
    if (isFolded(item.day)) {
      setOpenDay(item.day)
      return
    }
    ;(editing ? onEdit : onOpen)(item)
  }

  const stopMenu = (item) => menuScope(() => ({
    title: item.title,
    items: editing ? [
      { key: 'g-edit', label: '일정 수정', icon: 'edit', onSelect: () => onEdit(item) },
      { key: 'g-done', label: item.done ? '완료 취소' : '완료로 표시', icon: 'checkCircle', onSelect: () => onToggleDone(item) },
      { divider: true },
      { key: 'g-del', label: '일정 지우기', icon: 'trash', danger: true, onSelect: () => onRemove(item) },
    ] : [
      { key: 'g-open', label: '자세히 보기', icon: 'eye', onSelect: () => onOpen(item) },
      folding && isFolded(item.day) && { key: 'g-unfold', label: '이 날 펼치기', icon: 'eye', onSelect: () => setOpenDay(item.day) },
      { key: 'g-done', label: item.done ? '완료 취소' : '완료로 표시', icon: 'checkCircle', onSelect: () => onToggleDone(item) },
    ],
  }))

  const blockOf = (item, style, extra = '') => {
    const span = drag?.id === item.id ? spanOf(item) : endOf(item) - toMin(item.startTime)
    const time = drag?.id === item.id
      ? timeRange({ ...item, startTime: label(drag.start) })
      : timeRange(item)
    return (
      <button key={item.id} type="button" ref={stopMenu(item)}
        className={`tg-block${item.done ? ' is-done' : ''}${clashIds.has(item.id) ? ' is-clash' : ''}${span <= SLOT_MIN ? ' is-short' : ''}${editing ? ' is-movable' : ''}${extra}`}
        style={style}
        onPointerDown={(e) => onDown(e, item)}
        onClick={() => open(item)}
        title={[item.title, timeRange(item), clashIds.has(item.id) && '시간 겹침', editing && '끌어서 옮길 수 있어요'].filter(Boolean).join(' · ')}>
        <strong>{item.title}</strong>
        <span className="tg-block-time num">{time}</span>
      </button>
    )
  }

  const hasUntimed = items.some((s) => !s.startTime)

  return (
    <div ref={scrollRef} className={`tg-scroll${editing ? ' is-edit' : ''}${drag ? ' is-dragging' : ''}`}>
      <div className={`tg${folding ? ' is-folding' : ''}`} style={{ '--tg-days': days.length, gridTemplateColumns: columns }}>
        {/* 머리줄: 날짜 */}
        <div className="tg-corner" />
        {days.map((d) => {
          const n = trip.indexOf(d)
          const nLabel = n >= 0 ? `${n + 1}일차` : '기간 밖'
          if (!folding) {
            return (
              <div key={d} className="tg-day-head">
                <span className="tg-day-n">{nLabel}</span>
                <strong>{formatDateLabel(d)} <DayWeather forecast={weather.get(d)} /></strong>
              </div>
            )
          }
          const folded = isFolded(d)
          return (
            <button key={d} type="button" className={`tg-day-head is-toggle${folded ? ' is-folded' : ' is-open'}`}
              aria-expanded={!folded} onClick={() => toggleDay(d)}
              title={folded ? `${formatDateLabel(d)} 펼치기` : `${formatDateLabel(d)} 접기`}>
              <span className="tg-day-n">{nLabel}</span>
              {folded
                ? <strong>{formatShort(d)}<small>{WEEK[parseDate(d).getDay()]}</small><DayWeather forecast={weather.get(d)} size={19} /></strong>
                : <strong className="tg-open-date">{formatDateLabel(d)} <DayWeather forecast={weather.get(d)} size={30} /></strong>}
            </button>
          )
        })}

        {/* 시간 미정 줄 */}
        <div className="tg-untimed-label">시간 미정</div>
        {days.map((d) => (
          <div key={d} className={`tg-untimed${hasUntimed ? '' : ' is-empty'}${isFolded(d) ? ' is-folded' : ''}`}>
            {byDay.get(d).filter((s) => !s.startTime).map((s) => (
              <button key={s.id} type="button" className={`tg-chip${s.done ? ' is-done' : ''}`} onClick={() => open(s)}
                ref={stopMenu(s)} title={s.title}>
                {s.title}
              </button>
            ))}
            {canAdd(d) && (
              <button type="button" className="tg-untimed-add" onClick={() => onAdd(d, '')}
                aria-label={`${formatDateLabel(d)} 시간 미정 일정 추가`} title="시간 미정 일정 추가">
                <Icon name="plus" size={13} />
              </button>
            )}
          </div>
        ))}

        {/* 시간 칸 */}
        <div className="tg-times" style={{ height }}>
          {slots.filter((m) => m % 60 === 0).map((m) => (
            <span key={m} className="tg-time" style={{ top: y(m) }}>{label(m)}</span>
          ))}
        </div>
        {days.map((d) => {
          const list = byDay.get(d)
          const normal = list
            .filter((s) => s.startTime && s.kind === 'NORMAL' && s.id !== drag?.id)
            .map((s) => ({ item: s, start: toMin(s.startTime), end: endOf(s) }))
          const places = layout(normal)
          const marks = list.filter((s) => s.startTime && s.kind !== 'NORMAL')
          const dragged = drag?.day === d ? items.find((s) => s.id === drag.id) : null
          return (
            <div key={d} className={`tg-col${isFolded(d) ? ' is-folded' : ''}`} style={{ height }}
              // 접힌 열은 빈 곳을 눌러도 펼쳐져요 (보기 모드라 빈 칸은 눌리지 않아요)
              onClick={isFolded(d) ? () => setOpenDay(d) : undefined} ref={(el) => { if (el) cols.current.set(d, el); else cols.current.delete(d) }}>
              {slots.map((m) => (canAdd(d) ? (
                <button key={m} type="button" tabIndex={-1} className={`tg-slot${m % 60 === 0 ? ' is-hour' : ''}`}
                  style={{ top: y(m), height: SLOT_PX }} onClick={() => onAdd(d, label(m))}
                  aria-label={`${formatDateLabel(d)} ${label(m)}에 일정 추가`}>
                  <Icon name="plus" size={13} />
                  <span>{label(m)}</span>
                </button>
              ) : (
                <span key={m} className={`tg-slot${m % 60 === 0 ? ' is-hour' : ''}`} style={{ top: y(m), height: SLOT_PX }} />
              )))}
              {normal.map(({ item, start, end }) => {
                const { lane, lanes } = places.get(item.id)
                return blockOf(item, {
                  top: y(start) + 1,
                  height: Math.max(MIN_BLOCK_PX, y(end) - y(start) - 2), // 자정 직전 몇 분짜리도 보이게
                  left: `calc(${(lane / lanes) * 100}% + 2px)`,
                  width: `calc(${100 / lanes}% - 4px)`,
                })
              })}
              {dragged && blockOf(dragged, {
                top: y(drag.start) + 1,
                height: Math.max(MIN_BLOCK_PX, y(Math.min(drag.start + spanOf(dragged), to)) - y(drag.start) - 2), // 표 아래로 넘치지 않게
                left: 2,
                right: 2,
              }, ' is-dragging')}
              {marks.map((item) => (
                <button key={item.id} type="button" ref={stopMenu(item)}
                  className={`tg-mark${item.done ? ' is-done' : ''}`} style={{ top: y(toMin(item.startTime)) }}
                  onClick={() => open(item)} title={`${labelOf(SCHEDULE_KINDS, item.kind)} · ${item.title} · ${hhmm(item.startTime)}`}>
                  <span className="num">{hhmm(item.startTime)}</span>
                  <span className="tg-mark-label">{labelOf(SCHEDULE_KINDS, item.kind)}</span>
                </button>
              ))}
            </div>
          )
        })}
      </div>
    </div>
  )
}

import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { api } from '../../api.js'
import Icon from '../../components/Icon.jsx'
import { menuScope } from '../../components/AppContextMenu.jsx'
import DeadlineLink from '../overview/DeadlineLink.jsx'
import { todayKst, useNow } from '../overview/useNow.js'
import EventDialog from './EventDialog.jsx'
import Splitter, { useSplit } from '../../components/Splitter.jsx'
import { askConfirm, showAlert } from '../../components/AskDialog.jsx'
import Wheel from './Wheel.jsx'
import {
  WEEKDAYS, addDays, clockLabel, daysBetween, dday, keyOf, keyOfInstant, labelOf, monthWeeks, parseKey, sidePercent, splitByDay, taskState, eventTone,
} from './calUtil.js'
import './calendar.css'
import './calendar-pale.css' // 일정 막대 파스텔 채움 — 이 줄을 지우면 원래 색으로 돌아가요

/**
 * 팀 캘린더 (/teams/:teamId/calendar) — 아이폰 캘린더처럼
 *   달 보기: 주마다 한 줄. 날짜 밑에 그날 일정·마감을 짧게
 *   날짜를 누르면 그 주 한 줄이 위로 올라가고, 아래에 그날을 보여 줘요
 *     - 이날까지 마무리할 일 (보드의 할 일 마감일)
 *     - 종일 일정 + 시간표 (여행·모임·회의처럼 시간이 있는 일정)
 * 일정은 /calendar API, 할 일은 /board, 최종 마감·기간은 /overview 에서 가져와요.
 */
export default function CalendarPage({ teamId, me, personal = false }) {
  const navigate = useNavigate()
  const [board, setBoard] = useState(null)
  const [overview, setOverview] = useState(null)
  const [events, setEvents] = useState([])
  const [error, setError] = useState('')
  const [eventsError, setEventsError] = useState('')

  const todayKey = todayKst(useNow()) // 한국 날짜. 켜 둔 채 자정을 넘기면 저절로 바뀌어요
  const [cursor, setCursor] = useState(() => ({ y: parseKey(todayKey).y, m: parseKey(todayKey).m }))
  const [selected, setSelected] = useState(todayKey)
  const [sideSplit, setSideSplit] = useSplit('orbit.cal.split') // '내 일정' 과 '그날 일정' 사이 선을 끌어서 정한 크기
  const [sideResizing, setSideResizing] = useState(false)
  // 누구 할 일을 볼지. 일정·회의는 늘 팀 전체예요
  //   내 할 일만(처음 켜짐) + 팀원 체크: 체크한 사람(과 나)의 할 일만. 아무도 안 고르고 '내 할 일만' 도 끄면 모두
  const [onlyMine, setOnlyMine] = useState(true)
  const [picked, setPicked] = useState([]) // 체크한 팀원 id (문자열)
  const [show, setShow] = useState('all') // all | tasks | events : 할 일만·일정만 골라 보기
  const [dialog, setDialog] = useState(null) // { draft } | { event }

  const weeks = useMemo(() => monthWeeks(cursor.y, cursor.m), [cursor])
  const range = useMemo(() => ({ from: weeks[0][0].key, to: weeks[weeks.length - 1][6].key }), [weeks])
  const rangeQuery = `from=${range.from}&to=${range.to}`

  // 할 일 보드·팀 정보는 들어올 때 한 번, 그리고 '동기화' 를 누를 때만 다시 가져와요 (일정 짜는 중에 저절로 바뀌면 헷갈려서)
  const [syncedAt, setSyncedAt] = useState(null)
  const [syncing, setSyncing] = useState(false)
  const loadSeq = useRef(0)
  const load = useCallback(async () => {
    const seq = ++loadSeq.current // 늦게 온 옛 답은 버려요
    try {
      const [b, o] = await Promise.all([api(`/api/teams/${teamId}/board`), api(`/api/teams/${teamId}/overview`)])
      if (seq !== loadSeq.current) return true
      setBoard(b)
      setOverview(o)
      setError('')
      setSyncedAt(new Date())
      return true
    } catch (e) {
      if (seq === loadSeq.current) setError(e.message)
      return false
    }
  }, [teamId])

  useEffect(() => {
    load()
  }, [load])

  // 보고 있는 달(6주)의 일정
  // 저장·삭제도 같은 번호표를 써요. 저장하기 전에 보낸 조회가 늦게 와서 새 일정을 옛 목록으로 덮지 않게
  const [eventsTick, setEventsTick] = useState(0)
  const eventsSeq = useRef(0)
  useEffect(() => {
    let alive = true
    const seq = ++eventsSeq.current
    api(`/api/teams/${teamId}/calendar?${rangeQuery}`)
      .then((list) => {
        if (!alive || seq !== eventsSeq.current) return
        setEvents(list)
        setEventsError('')
      })
      .catch((e) => alive && setEventsError(e.message))
    return () => {
      alive = false
    }
  }, [teamId, rangeQuery, eventsTick])

  // AI 비서가 일정을 만들면 다시 가져와요
  useEffect(() => {
    const onChanged = (e) => {
      if (String(e.detail?.teamId) === String(teamId)) setEventsTick((n) => n + 1)
    }
    window.addEventListener('orbit:calendar-changed', onChanged)
    return () => window.removeEventListener('orbit:calendar-changed', onChanged)
  }, [teamId])

  const sync = async () => {
    if (syncing) return
    setSyncing(true)
    setEventsTick((n) => n + 1)
    await load()
    setSyncing(false)
  }

  // 할 일·일정을 날짜별로 정리해요
  const index = useMemo(() => {
    // '일정만' 이면 할 일을, '할 일만' 이면 일정을 빼요
    const tasks = board && show !== 'events' ? board.columns.flatMap((c) => c.tasks.map((t) => ({ ...t, columnName: c.name }))) : []
    const shownEvents = show === 'tasks' ? [] : events
    const people = new Set([...(onlyMine ? [String(me.id)] : []), ...picked])
    const mineOk = (t) => people.size === 0 || people.has(String(t.assigneeId))
    const open = tasks.filter((t) => !t.completedAt && t.dueDate && mineOk(t))
      .sort((a, b) => a.dueDate.localeCompare(b.dueDate) || a.number - b.number)
    const due = new Map()
    const done = new Map()
    const push = (map, key, v) => {
      if (!map.has(key)) map.set(key, [])
      map.get(key).push(v)
    }
    for (const t of open) push(due, t.dueDate, t)
    for (const t of tasks) if (t.completedAt && mineOk(t)) push(done, keyOfInstant(t.completedAt), t)

    const timed = new Map()
    const allDay = new Map()
    for (const ev of shownEvents) {
      for (const part of splitByDay(ev)) {
        if (part.allDay) push(allDay, part.key, ev)
        else push(timed, part.key, { start: part.start, end: part.end, realEnd: part.realEnd, event: ev })
      }
    }
    // 여러 날에 걸친 일정은 한 줄로 이어진 막대. 색은 일정 종류 색 (연하게 채우고 왼쪽에 진한 띠)
    const eventSpans = shownEvents
      .map((ev) => ({ ev, parts: splitByDay(ev) }))
      .filter((x) => x.parts.length > 1)
      .sort((a, b) => a.parts[0].key.localeCompare(b.parts[0].key) || String(a.ev.id).localeCompare(String(b.ev.id)))
      .map(({ ev, parts }) => ({
        id: `e-${ev.source}-${ev.id}`, kind: 'event', event: ev, tone: eventTone(ev), title: ev.title,
        start: parts[0].key, end: parts[parts.length - 1].key,
      }))
    // 여러 날에 걸친 막대: 여러 날 일정, 시작일 < 마감일 인 안 끝난 할 일
    //   (마일스톤은 캘린더에 그리지 않아요. 할 일 타임라인에서만 봐요)
    const spans = [
      ...eventSpans,
      ...tasks
        .filter((t) => !t.completedAt && t.startDate && t.dueDate && t.startDate < t.dueDate && mineOk(t))
        .map((t) => ({ id: `t${t.id}`, kind: 'task', task: t, title: t.title, start: t.startDate, end: t.dueDate })),
    ].sort((a, b) => ORDER[a.kind] - ORDER[b.kind] || a.start.localeCompare(b.start) || b.end.localeCompare(a.end))
    return { open, due, done, timed, allDay, spans }
  }, [board, events, onlyMine, picked, me.id, show])

  const team = overview?.team
  const showTasks = show !== 'events'
  const days = useCallback((key) => ({
    due: index.due.get(key) ?? [],
    overdue: key === todayKey ? index.open.filter((t) => t.dueDate < todayKey) : [],
    soon: index.open.filter((t) => t.dueDate > key && t.dueDate <= addDays(key, 7)),
    done: index.done.get(key) ?? [],
    timed: index.timed.get(key) ?? [],
    allDay: index.allDay.get(key) ?? [],
    final: showTasks && team?.finalDeadline === key,
    // 여행 팀은 최종 마감일 = 돌아오는 날이라 이름만 바꿔 보여요
    finalText: isTravelTeam(team) ? '돌아오는 날' : '최종 마감',
    start: showTasks && team?.startDate === key,
    // 이날이 기간 안에 있는 할 일 (마감일 당일은 '이날 마감' 에 나와요)
    ongoing: index.spans.filter((s) => s.kind === 'task' && s.start <= key && key < s.end).map((s) => s.task),
  }), [index, todayKey, team, showTasks])

  const myOpen = useMemo(() => {
    if (!board) return []
    return board.columns
      .flatMap((c) => c.tasks.map((t) => ({ ...t, columnName: c.name })))
      .filter((t) => !t.completedAt && String(t.assigneeId) === String(me.id))
      .sort((a, b) => (a.dueDate ?? '9999').localeCompare(b.dueDate ?? '9999') || a.number - b.number)
  }, [board, me.id])

  /* ── 이동 ─────────────────────────────────────── */
  const showMonthOf = (key) => {
    const { y, m } = parseKey(key)
    setCursor((c) => (c.y === y && c.m === m ? c : { y, m }))
  }
  const selectDay = (key) => {
    setSelected(key)
    showMonthOf(key)
  }
  // 날짜를 누르면 그날을 고르기만 해요 (오른쪽 '그날 일정' 칸이 그날로 바뀌어요)
  const openDay = (key) => setSelected(key)
  // '캘린더' 제목: 이번 달로 돌아와 오늘을 골라요
  const goHome = () => selectDay(todayKey)
  // 달을 넘기면 고른 날도 그 달로 옮겨요 (이번 달이면 오늘, 아니면 1일). 안 옮기면 오른쪽 칸과 '+ 일정' 이 앞 달 날짜로 남아요
  const jumpTo = (y, m) => {
    if (cursor.y === y && cursor.m === m) return
    const today = parseKey(todayKey)
    setCursor({ y, m })
    setSelected(today.y === y && today.m === m ? todayKey : keyOf(y, m, 1))
  }
  const moveMonth = (delta) => {
    const date = new Date(cursor.y, cursor.m + delta, 1)
    jumpTo(date.getFullYear(), date.getMonth())
  }
  const openTask = (taskId) => navigate(`/teams/${teamId}/board?task=${taskId}`)

  // 우클릭 메뉴 (일정 · 할 일 · 날짜 칸). 지우기는 한 번 더 묻고 바로 지워요. 고칠 수 없는 일정에는 없어요
  const menus = {
    event: (ev) => ({
      title: ev.title,
      items: [
        { key: 'open', label: ev.source === 'MEETING' ? '열기' : '열기 · 수정', icon: 'edit', onSelect: () => setDialog({ event: ev }) },
        ev.source !== 'MEETING' && ev.editable && { key: 'delete', label: '삭제', icon: 'trash', danger: true, onSelect: () => askDelete(ev) },
      ],
    }),
    task: (t) => ({
      title: `#${t.number} ${t.title}`,
      items: [
        { key: 'open', label: '할 일 보드에서 열기', icon: 'board', onSelect: () => openTask(t.id) },
        t.dueDate && { key: 'due', label: '마감일로 가기', icon: 'calendar', onSelect: () => selectDay(t.dueDate) },
      ],
    }),
    day: (key) => ({
      title: labelOf(key),
      items: [
        { key: 'see', label: '이날 보기', icon: 'eye', onSelect: () => openDay(key) },
        { key: 'new', label: '이날 일정 추가', icon: 'plus', onSelect: () => { openDay(key); setDialog({ draft: { dayKey: key } }) } },
        key !== todayKey && { key: 'today', label: '오늘로 가기', icon: 'calendar', onSelect: goHome },
      ],
    }),
  }

  /* ── 일정 저장 ─────────────────────────────────── */
  /** 저장·삭제 요청. 그 사이 조회가 끼어들었거나 실패했으면 목록을 다시 받아요 */
  const changeEvents = async (request) => {
    const seq = ++eventsSeq.current
    try {
      const list = await request()
      if (seq === eventsSeq.current) setEvents(list)
      else setEventsTick((n) => n + 1)
    } catch (e) {
      setEventsTick((n) => n + 1)
      throw e
    }
  }
  /** 보던 일정을 그 사이 다른 사람이 고쳤으면(409) 창에 지금 내용을 새로 넣어 줘요. 쓰던 글은 그대로예요 */
  const reopenChanged = async (e, id) => {
    if (e.code !== 'CALENDAR_EVENT_CHANGED') return
    const list = await api(`/api/teams/${teamId}/calendar?${rangeQuery}`).catch(() => [])
    const now = list.find((ev) => ev.id === id && ev.source !== 'MEETING')
    if (now) setDialog((d) => (d?.event?.id === id ? { event: now } : d))
  }
  const saveEvent = async (payload, id) => {
    try {
      await changeEvents(() => api(
        id ? `/api/teams/${teamId}/calendar/events/${id}?${rangeQuery}` : `/api/teams/${teamId}/calendar/events?${rangeQuery}`,
        { method: id ? 'PATCH' : 'POST', body: JSON.stringify(payload) },
      ))
      setDialog(null)
      const startKey = keyOfInstant(payload.startsAt)
      if (!id && startKey !== selected) selectDay(startKey)
      return true
    } catch (e) {
      await reopenChanged(e, id)
      return e.message
    }
  }
  const deleteEvent = async (id, version) => {
    try {
      const seen = version ? `&version=${encodeURIComponent(version)}` : ''
      await changeEvents(() => api(`/api/teams/${teamId}/calendar/events/${id}?${rangeQuery}${seen}`, { method: 'DELETE' }))
      setDialog(null)
      return true
    } catch (e) {
      await reopenChanged(e, id)
      return e.message
    }
  }

  /** 우클릭 → 삭제: 일정 창을 열지 않고 여기서 물어보고 지워요 */
  const askDelete = async (ev) => {
    if (!(await askConfirm({ title: '일정 삭제', description: `'${ev.title}' 일정을 삭제하시겠습니까?`, confirmText: '삭제', danger: true }))) return
    const result = await deleteEvent(ev.id, ev.version)
    if (result !== true) showAlert({ title: '일정을 삭제하지 못했어요', description: result || '잠시 뒤 다시 해 주세요.' })
  }

  /* ── 준비할 일 만들기 (일정 → 할 일 보드) ─────────────── */
  const createPrepTask = async (payload) => {
    try {
      const task = await api(`/api/teams/${teamId}/tasks`, { method: 'POST', body: JSON.stringify(payload) })
      load() // 새 할 일이 캘린더에도 바로 보이게
      return task
    } catch (e) {
      return e.message || '만들지 못했어요.'
    }
  }

  if (error && !board) {
    return (
      <div className="cal-page">
        <p className="error-banner" role="alert">{error}</p>
        <button type="button" className="btn" onClick={load}>새로고침</button>
      </div>
    )
  }
  if (!board || !overview) return <div className="cal-page"><p className="muted">캘린더를 불러오는 중…</p></div>

  return (
    <div className="cal-page">
      <header className="panel-head cal-head">
        <div>
          <p className="muted cal-team">{team.name}</p>
          <h1>
            <button type="button" className="cal-home" onClick={goHome} title="이번 달 캘린더로">캘린더</button>
          </h1>
        </div>
        <div className="cal-head-tools">
        <SyncButton syncing={syncing} syncedAt={syncedAt} onSync={sync} />
        <MemberPicker
          members={board.members.filter((m) => String(m.userId) !== String(me.id))}
          picked={picked}
          onChange={setPicked}
        />
        <label className="cal-mine">
          <input type="checkbox" checked={onlyMine} onChange={() => setOnlyMine((v) => !v)} /> 내 할 일만
        </label>
        </div>
      </header>
      {error && <p className="error-banner" role="alert">{error}</p>}

      <div className="cal-layout">
        <section className="cal-card cal-main is-month" aria-label="달력">
          {eventsError && (
            <p className="hint bad cal-ev-error">
              일정을 불러오지 못했어요: {eventsError} (잠시 뒤 위의 동기화를 눌러 주세요)
            </p>
          )}
          <MonthView
              cursor={cursor}
              weeks={weeks}
              todayKey={todayKey}
              selected={selected}
              days={days}
              spans={index.spans}
              onOpenDay={openDay}
              onOpenEvent={(event) => setDialog({ event })}
              onOpenTask={openTask}
              onNewEventOn={(key) => { openDay(key); setDialog({ draft: { dayKey: key } }) }}
              show={show}
              onShow={setShow}
              onJump={jumpTo}
              onMove={moveMonth}
              onToday={() => {
                showMonthOf(todayKey)
                setSelected(todayKey)
              }}
              onNewEvent={() => setDialog({ draft: { dayKey: selected } })}
              menus={menus}
            />
        </section>

        <aside className="cal-side" aria-label="마감 기한과 내 일">
          <div className={`cal-side-inner${sideResizing ? ' is-resizing' : ''}`} style={sideSplit != null ? { '--cal-split': sideSplit } : undefined}>
            <DeadlineCard team={team} personal={personal} todayKey={todayKey} onJump={selectDay} />
            <MyTasksCard
              tasks={myOpen}
              todayKey={todayKey}
              selected={selected}
              onJump={selectDay}
              onOpenTask={openTask}
              menus={menus}
            />
            <Splitter axis="y" className="cal-split" label="내 일정과 그날 일정 크기 조절" varName="--cal-split" unit="" percent={sidePercent} area={sideArea}
              value={sideSplit} onChange={setSideSplit} resizing={sideResizing} onResizing={setSideResizing} />
            <DayCard
              dayKey={selected}
              todayKey={todayKey}
              info={days(selected)}
              show={show}
              onOpenEvent={(event) => setDialog({ event })}
              onOpenTask={openTask}
              onNewEvent={() => setDialog({ draft: { dayKey: selected } })}
              menus={menus}
            />
          </div>
        </aside>
      </div>

      {dialog && (
        <EventDialog
          draft={dialog.draft}
          event={dialog.event}
          onSave={saveEvent}
          onDelete={deleteEvent}
          onClose={() => setDialog(null)}
          prep={{ teamId, me, members: board.members, canManage: board.me?.canManage, onCreate: createPrepTask }}
        />
      )}
    </div>
  )
}

/** 나누는 범위: 두 칸의 높이에서 안쪽 여백을 뺀 만큼 (flex 비율은 여백을 빼고 남은 높이를 나눠요) */
const sideArea = (bar) => {
  const [top, bottom] = [bar.previousElementSibling, bar.nextElementSibling].map((el) => {
    const css = getComputedStyle(el)
    return { box: el.getBoundingClientRect(), pad: parseFloat(css.paddingTop) + parseFloat(css.paddingBottom) }
  })
  return { start: top.box.top + top.pad, size: top.box.height + bottom.box.height - top.pad - bottom.pad }
}

/** 달 보기: 그 달이 걸친 주만 한 줄씩. 날짜 밑에 일정·마감을 세 줄까지 */
/** 팀원 할 일 골라 보기: 체크한 사람의 할 일만 캘린더에 떠요 */
function MemberPicker({ members, picked, onChange }) {
  const [open, setOpen] = useState(false)
  const ref = useRef(null)
  useEffect(() => {
    if (!open) return undefined
    const onDown = (e) => { if (!ref.current?.contains(e.target)) setOpen(false) }
    const onKey = (e) => { if (e.key === 'Escape') setOpen(false) }
    document.addEventListener('mousedown', onDown)
    document.addEventListener('keydown', onKey)
    return () => {
      document.removeEventListener('mousedown', onDown)
      document.removeEventListener('keydown', onKey)
    }
  }, [open])
  if (!members.length) return null
  const toggle = (id) => onChange(picked.includes(id) ? picked.filter((x) => x !== id) : [...picked, id])
  const names = members.filter((m) => picked.includes(String(m.userId))).map((m) => m.name)
  return (
    <div className="cal-members" ref={ref}>
      <button type="button" className={`btn btn-sm btn-secondary cal-members-btn${picked.length ? ' is-on' : ''}`}
        onClick={() => setOpen((v) => !v)} aria-expanded={open} title={names.join(', ') || '팀원 할 일 보기'}>
        <Icon name="users" size={14} />
        {picked.length === 0 ? '팀원 할 일' : picked.length === 1 ? names[0] : `팀원 ${picked.length}명`}
        <Icon name="chevronDown" size={12} />
      </button>
      {open && (
        <div className="cal-members-pop" role="dialog" aria-label="팀원 할 일 골라 보기">
          <ul>
            {members.map((m) => {
              const id = String(m.userId)
              return (
                <li key={id}>
                  <label>
                    <input type="checkbox" checked={picked.includes(id)} onChange={() => toggle(id)} />
                    <span>{m.name}</span>
                  </label>
                </li>
              )
            })}
          </ul>
          {picked.length > 0 && (
            <button type="button" className="cal-members-clear" onClick={() => onChange([])}>선택 모두 풀기</button>
          )}
        </div>
      )}
    </div>
  )
}

/** 할 일 보드의 최신 할 일·일정을 다시 불러오는 버튼 + 마지막으로 불러온 시각 */
function SyncButton({ syncing, syncedAt, onSync }) {
  const [, tick] = useState(0)
  useEffect(() => {
    const id = window.setInterval(() => tick((n) => n + 1), 30000) // '방금' → 'n분 전' 갱신
    return () => window.clearInterval(id)
  }, [])
  const ago = syncedAt ? Math.floor((Date.now() - syncedAt.getTime()) / 60000) : null
  const when = syncedAt
    ? `${ago < 1 ? '방금' : ago < 60 ? `${ago}분 전` : syncedAt.toLocaleTimeString('ko-KR', { hour: 'numeric', minute: '2-digit' })} 동기화`
    : ''
  return (
    <div className="cal-sync">
      {when && <span className="muted cal-sync-when" title={syncedAt.toLocaleString('ko-KR')}>{syncing ? '불러오는 중…' : when}</span>}
      <button type="button" className={`btn btn-sm btn-secondary cal-sync-btn${syncing ? ' is-busy' : ''}`} onClick={onSync} disabled={syncing}
        title="할 일 보드에서 추가·변경한 할 일과 일정을 다시 불러와요">
        <Icon name="refresh" size={14} /> 동기화
      </button>
    </div>
  )
}

/** 모두 · 할 일 · 일정 골라 보기 */
const SHOWS = [
  { key: 'all', label: '모두' },
  { key: 'tasks', label: '할 일' },
  { key: 'events', label: '일정' },
]
function ShowSwitch({ show, onShow }) {
  return (
    <div className="seg cal-show" role="tablist" aria-label="보기">
      {SHOWS.map((s) => (
        <button key={s.key} type="button" role="tab" aria-selected={show === s.key}
          className={`seg-btn${show === s.key ? ' is-on' : ''}`} onClick={() => onShow(s.key)}>
          {s.label}
        </button>
      ))}
    </div>
  )
}

/** 연도 휠 피커: 올해 앞뒤 50년 */
function YearWheel({ year, onChange, min, max, nowYear }) {
  const items = useMemo(() => Array.from({ length: max - min + 1 }, (_, i) => ({ value: min + i, label: String(min + i) })), [min, max])
  return <Wheel items={items} value={year} onChange={onChange} stepWheel label="연도" itemClass={(y) => (y === nowYear ? 'is-now' : '')} />
}

/** 달 제목을 누르면 나오는 연·월 고르기 */
function MonthPicker({ cursor, todayKey, onJump, onToday, onClose }) {
  const [year, setYear] = useState(cursor.y)
  const ref = useRef(null)
  const today = parseKey(todayKey)
  useEffect(() => {
    const onDown = (e) => { if (!ref.current?.contains(e.target)) onClose() }
    const onKey = (e) => { if (e.key === 'Escape') onClose() }
    document.addEventListener('mousedown', onDown)
    document.addEventListener('keydown', onKey)
    return () => {
      document.removeEventListener('mousedown', onDown)
      document.removeEventListener('keydown', onKey)
    }
  }, [onClose])
  return (
    <div className="cal-picker" ref={ref} role="dialog" aria-label="연도와 월 고르기">
      <div className="cal-picker-body">
      <YearWheel year={year} onChange={setYear} min={today.y - 50} max={today.y + 50} nowYear={today.y} />
      <div className="cal-picker-months">
        {Array.from({ length: 12 }, (_, m) => (
          <button
            key={m}
            type="button"
            className={`cal-picker-m num${year === cursor.y && m === cursor.m ? ' is-on' : ''}${year === today.y && m === today.m ? ' is-now' : ''}`}
            onClick={() => { onJump(year, m); onClose() }}
          >
            {m + 1}월
          </button>
        ))}
      </div>
      </div>
      {(year !== today.y || cursor.y !== today.y || cursor.m !== today.m) && (
        <button type="button" className="cal-picker-today" onClick={() => { onToday(); onClose() }}>
          오늘
        </button>
      )}
    </div>
  )
}

function MonthView({ cursor, weeks, todayKey, selected, days, spans, onOpenDay, onOpenEvent, onOpenTask, onNewEventOn, onMove, onToday, onNewEvent, show, onShow, onJump, menus }) {
  const [picking, setPicking] = useState(false)
  const closePicker = useCallback(() => setPicking(false), [])
  // 마우스를 올린 기간 막대 (다른 주로 이어진 조각까지 같이 진하게, 나머지는 흐리게)
  const [hot, setHot] = useState(null)
  // 누른 자리에 있는 일정·할 일 (기간 막대 또는 칸 안의 줄). 빈 곳이면 null
  const itemAt = (e, bars, lines) => {
    if (window.matchMedia('(max-width: 640px)').matches) return null // 좁은 화면은 글자 없는 얇은 선이라 날짜만 골라요
    const id = spanAt(e, bars)
    const bar = id && bars.find((b) => b.id === id)
    if (bar) return bar
    const lineId = e.target.closest?.('[data-line]')?.dataset.line
    return lines.find((l) => l.id === lineId && (l.event || l.task)) ?? null
  }
  return (
    <div className={`cal-monthview${hot ? ' has-hot' : ''}`}>
      <div className="cal-toolbar">
        <div className="cal-month-wrap">
          <button type="button" className="cal-month" onClick={() => setPicking((v) => !v)} aria-expanded={picking} title="연도·월 고르기">
            <span className="num">{cursor.m + 1}</span>월 <small className="muted num">{cursor.y}</small>
            <Icon name="chevron" size={14} />
          </button>
          {picking && <MonthPicker cursor={cursor} todayKey={todayKey} onJump={onJump} onToday={onToday} onClose={closePicker} />}
        </div>
        <ShowSwitch show={show} onShow={onShow} />
        <div className="cal-nav">
          <button type="button" className="btn cal-nav-btn" onClick={() => onMove(-1)} aria-label="이전 달">
            <Icon name="chevronLeft" size={14} />
          </button>
          <button type="button" className="btn cal-nav-btn" onClick={onToday}>오늘</button>
          <button type="button" className="btn cal-nav-btn" onClick={() => onMove(1)} aria-label="다음 달">
            <Icon name="chevron" size={14} />
          </button>
          <button type="button" className="btn btn-sm btn-primary" onClick={onNewEvent}><Icon name="plus" size={14} /> 일정</button>
        </div>
      </div>

      <div className="cal-weekdays" aria-hidden="true">
        {WEEKDAYS.map((w, i) => <span key={w} className={i === 0 ? 'sun' : i === 6 ? 'sat' : ''}>{w}</span>)}
      </div>

      <div className="cal-weeks">
        {weeks.map((week) => {
          const bars = weekSpans(week, spans)
          const spanned = new Set(bars.list.filter((b) => b.kind === 'task').map((b) => b.task.id))
          const spannedEv = new Set(bars.list.filter((b) => b.kind === 'event').map((b) => b.event))
          return (
          <div
            key={week[0].key}
            className="cal-wrow"
            style={{ '--span-lanes': bars.lanes }}
            onPointerMove={bars.list.length ? (e) => e.pointerType === 'mouse' && setHot(spanAt(e, bars.list)) : undefined}
            onPointerLeave={() => setHot(null)}
          >
            {bars.list.length > 0 && (
              <div className="cal-spans" aria-hidden="true">
                {bars.list.map((b) => {
                  // 일정: 연하게 채운 막대 + 왼쪽 진한 띠 / 할 일: 속이 빈 막대 + 체크 상자
                  if (b.kind === 'event') {
                    return (
                      <span
                        key={b.id}
                        className={`cal-span is-event ${b.tone}${b.id === hot ? ' is-hot' : ''}${b.cutStart ? ' cut-start' : ''}${b.cutEnd ? ' cut-end' : ''}`}
                        style={{ left: `calc(${(b.col / 7) * 100}% + 4px)`, width: `calc(${(b.len / 7) * 100}% - 8px)`, top: `calc(var(--lane-gap) * ${b.lane})` }}
                        title={`일정 · ${b.title} (${labelOf(b.start)} ~ ${labelOf(b.end)})`}
                      >
                        <span className="cal-span-label">{b.title}</span>
                      </span>
                    )
                  }
                  return (
                    <span
                      key={b.id}
                      className={`cal-span is-${b.kind}${b.kind === 'task' ? ` ${taskState(b.task, todayKey)}` : ''}${b.id === hot ? ' is-hot' : ''}${b.cutStart ? ' cut-start' : ''}${b.cutEnd ? ' cut-end' : ''}`}
                      style={{ left: `calc(${(b.col / 7) * 100}% + 4px)`, width: `calc(${(b.len / 7) * 100}% - 8px)`, top: `calc(var(--lane-gap) * ${b.lane})` }}
                      title={`할 일 · ${b.title} (${labelOf(b.start)} 시작 ~ ${labelOf(b.end)} 마감)`}
                    >
                      <span className="cal-span-label">
                        {!b.cutStart && <i className="cal-check" aria-hidden="true" />}
                        {b.title}
                      </span>
                      {!b.cutEnd && <span className="cal-span-end">마감</span>}
                    </span>
                  )
                })}
              </div>
            )}
            {week.map((c) => {
              if (!c.inMonth) return <div key={c.key} className="cal-cell is-out" aria-hidden="true" />
              const info = days(c.key)
              const lines = cellLines({
                ...info,
                todayKey,
                due: info.due.filter((t) => !spanned.has(t.id)),
                allDay: info.allDay.filter((ev) => !spannedEv.has(ev)),
                timed: info.timed.filter((b) => !spannedEv.has(b.event)),
              })
              const total = info.timed.length + info.allDay.length + info.due.length + (info.final ? 1 : 0)
              return (
                <button
                  type="button"
                  key={c.key}
                  className={`cal-cell${c.key === todayKey ? ' is-today' : ''}${c.key === selected ? ' is-selected' : ''}${c.weekday === 0 ? ' sun' : ''}${c.weekday === 6 ? ' sat' : ''}`}
                  onClick={(e) => {
                    onOpenDay(c.key)
                    // 일정은 수정 창, 할 일은 보드 상세를 바로 열어요 (키보드로 누르면 자리가 없어서 날짜만 골라요)
                    const item = e.detail > 0 ? itemAt(e, bars.list, lines) : null
                    if (item?.event) onOpenEvent(item.event)
                    else if (item?.task) onOpenTask(item.task.id)
                  }}
                  onDoubleClick={(e) => { if (!itemAt(e, bars.list, lines)) onNewEventOn(c.key) }}
                  title="빈 곳을 두 번 누르면 이날 일정 추가"
                  ref={menus ? menuScope(() => menus.day(c.key)) : undefined}
                  aria-pressed={c.key === selected}
                  aria-label={`${labelOf(c.key)} ${total ? `일정·마감 ${total}개` : '일정 없음'}`}
                >
                  <span className="cal-cell-num num">{c.day}</span>
                  <span className="cal-cell-lines">
                    {lines.slice(0, 3).map((l) => (
                      <span key={l.id} data-line={l.id} className={`cal-line ${l.tone}`}>
                        {l.time && <span className="cal-line-time num">{l.time}</span>}{l.text}
                      </span>
                    ))}
                    {lines.length > 3 && <span className="cal-line-more num">+{lines.length - 3}</span>}
                  </span>
                </button>
              )
            })}
          </div>
          )
        })}
      </div>
    </div>
  )
}

/** 막대 줄 순서: 일정이 위, 할 일이 아래 (자리만 봐도 구분돼요) */
const ORDER = { event: 0, task: 1 }

/** 한 주에 걸친 기간 막대: 주 안으로 자르고 겹치면 아래 줄로 (세 줄까지, 넘치는 건 칸 안 줄로 보여요) */
const MAX_SPAN_LANES = 3
function weekSpans(week, spans) {
  // 이번 달 날짜 안에서만 그려요 (앞뒤 달의 빈칸까지 막대가 뻗지 않게)
  const inMonth = week.filter((c) => c.inMonth)
  if (!inMonth.length) return { list: [], lanes: 0 }
  const first = inMonth[0].key
  const last = inMonth[inMonth.length - 1].key
  const laneEnds = []
  const list = []
  for (const s of spans) {
    if (s.end < first || s.start > last) continue
    const from = s.start < first ? first : s.start
    const to = s.end > last ? last : s.end
    const col = week.findIndex((c) => c.key === from)
    const len = week.findIndex((c) => c.key === to) - col + 1
    let lane = laneEnds.findIndex((end) => end < col)
    if (lane < 0) lane = laneEnds.length
    if (lane >= MAX_SPAN_LANES) continue
    laneEnds[lane] = col + len - 1
    list.push({ ...s, col, len, lane, cutStart: s.start < first, cutEnd: s.end > last })
  }
  return { list, lanes: laneEnds.length }
}

/**
 * 마우스 아래의 기간 막대 id (없으면 null).
 * 막대는 마우스를 통과시켜서 (아래 날짜 칸이 눌려요) 위치로 직접 찾아요
 */
function spanAt(e, list) {
  const row = e.currentTarget.closest('.cal-wrow')
  const layer = row.querySelector('.cal-spans')
  if (!layer) return null
  const box = layer.getBoundingClientRect()
  const gap = parseFloat(getComputedStyle(row).getPropertyValue('--lane-gap')) || 25
  const y = e.clientY - box.top
  if (y < 0) return null
  const lane = Math.floor(y / gap)
  if (y - lane * gap > (layer.firstElementChild?.offsetHeight ?? 20)) return null // 막대 사이 틈
  const col = Math.floor(((e.clientX - box.left) / box.width) * 7)
  return list.find((b) => b.lane === lane && b.col <= col && col < b.col + b.len)?.id ?? null
}

/**
 * 달 보기 칸 안의 짧은 줄: 최종 마감 → 종일 일정 → 시간 일정 → 할 일 마감.
 * 하루짜리는 채우지 않고 점 + 글자로 보여요 (채운 막대는 여러 날에 걸친 일정만)
 */
function cellLines(info) {
  const lines = []
  if (info.final) lines.push({ id: 'final', tone: 'ev-deadline', text: info.finalText ?? '최종 마감' })
  for (const ev of info.allDay) lines.push({ id: `a-${ev.source}-${ev.id}`, tone: eventTone(ev), text: ev.title, event: ev })
  for (const b of [...info.timed].sort((x, y) => x.start - y.start)) {
    lines.push({ id: `t-${b.event.source}-${b.event.id}`, tone: eventTone(b.event), text: b.event.title, time: shortTime(b.start), event: b.event })
  }
  for (const t of info.due) lines.push({ id: `d-${t.id}`, tone: `is-task ${taskState(t, info.todayKey)}`, text: t.title, task: t })
  return lines
}
const shortTime = (min) => {
  const h = Math.floor(min / 60)
  const m = min % 60
  return m ? `${h}:${String(m).padStart(2, '0')} ` : `${h}시 `
}

/** 여행 팀인지 (/overview 는 템플릿 코드 대신 이름 "여행" 을 줘요) */
const isTravelTeam = (team) => team?.template === 'TRAVEL' || team?.templateName === '여행'

/* ── 오른쪽: 마감 기한 · 내 일정 ───────────────── */

function DeadlineCard({ team, personal, todayKey, onJump }) {
  // 여행 팀: 최종 마감일 = 돌아오는 날
  const travel = isTravelTeam(team)
  if (!team.finalDeadline) {
    if (personal) return null // 개인 공간에는 마감일을 설정하는 곳이 없어요
    return (
      <section className="cal-side-card">
        <h2>{travel ? '여행 날짜' : '마감 기한'}</h2>
        <p className="muted small-text">
          {travel ? '돌아오는 날이 없어요.' : '최종 마감일이 없어요.'}
          {' '}<DeadlineLink team={team} />
        </p>
      </section>
    )
  }
  const left = daysBetween(todayKey, team.finalDeadline)
  const total = team.startDate ? Math.max(1, daysBetween(team.startDate, team.finalDeadline)) : null
  const elapsed = total ? Math.min(100, Math.max(0, Math.round((daysBetween(team.startDate, todayKey) / total) * 100))) : null
  return (
    <section className="cal-side-card">
      <h2>{travel ? '여행 날짜' : '마감 기한'}</h2>
      <button type="button" className="cal-deadline" onClick={() => onJump(team.finalDeadline)}>
        <span className={`cal-dday num ${left < 0 ? 'over' : left <= 7 ? 'soon' : ''}`}>{dday(left)}</span>
        <span>
          <b>{travel ? '돌아오는 날' : '최종 마감'} {labelOf(team.finalDeadline, true)}</b>
          <span className="muted small-text">{left < 0 ? `${-left}일 지났어요` : left === 0 ? (travel ? '오늘 돌아와요' : '오늘이 마감이에요') : `${left}일 남았어요`}</span>
        </span>
      </button>
      {elapsed !== null && (
        <div className="cal-progress">
          <div className="cal-progress-bar"><span style={{ width: `${elapsed}%` }} /></div>
          <div className="cal-progress-labels muted">
            <span>시작 {labelOf(team.startDate)}</span>
            <span className="num">기간 {elapsed}% 지남</span>
          </div>
        </div>
      )}
    </section>
  )
}

/** 오른쪽 칸 머리 */
function SideHead({ title, count, extra }) {
  return (
    <div className="cal-side-head">
      <h2>{title} {count != null && <small className="num">{count}</small>}</h2>
      {extra}
    </div>
  )
}

/** 내 일정 (나에게 맡겨진 할 일). 아래 '그날 일정' 과 높이를 나눠 써요 */
function MyTasksCard({ tasks, todayKey, selected, onJump, onOpenTask, menus }) {
  return (
    <section className="cal-side-card cal-side-part is-mine">
      <SideHead title="내 일정" count={tasks.length} />
      <div className="cal-side-scroll">
        {tasks.length === 0 && <p className="muted small-text">나에게 맡겨진 할 일이 없어요.</p>}
        <ul className="cal-list">
          {tasks.map((t) => {
            const left = t.dueDate ? daysBetween(todayKey, t.dueDate) : null
            return (
              <li key={t.id}>
                <button type="button" className={`cal-row${t.dueDate && t.dueDate === selected ? ' is-picked' : ''}`}
                  onClick={() => (t.dueDate ? onJump(t.dueDate) : onOpenTask(t.id))}
                  ref={menus ? menuScope(() => menus.task(t)) : undefined}
                  title={t.dueDate ? '그날 고르기' : '할 일 보드에서 열기'}>
                  <span className={`cal-chip num ${left === null ? '' : left < 0 ? 'over' : left <= 2 ? 'soon' : ''}`}>
                    {left === null ? '마감 없음' : dday(left)}
                  </span>
                  <span className="cal-row-text">
                    <b>#{t.number} {t.title}</b>
                    <span className="muted">{t.dueDate ? `${labelOf(t.dueDate)} 마감 · ` : ''}{t.columnName}</span>
                  </span>
                </button>
              </li>
            )
          })}
        </ul>
      </div>
    </section>
  )
}

/**
 * 고른 날 일정: 종일(최종 마감·종일 일정·그날 마감인 할 일) 먼저, 그다음 시간 일정을 시각 순서로
 */
function DayCard({ dayKey, todayKey, info, show, onOpenEvent, onOpenTask, onNewEvent, menus }) {
  const { m, d } = parseKey(dayKey)
  const timed = [...info.timed].sort((a, b) => a.start - b.start || a.end - b.end)
  const allDay = [
    ...(info.final ? [{ id: 'final', kind: 'final' }] : []),
    ...info.allDay.map((ev) => ({ id: `a-${ev.source}-${ev.id}`, kind: 'event', ev })),
    ...info.due.map((t) => ({ id: `d-${t.id}`, kind: 'task', t })),
    ...info.overdue.map((t) => ({ id: `o-${t.id}`, kind: 'overdue', t })),
  ]
  const count = allDay.length + timed.length
  const title = (
    <>
      {m + 1}월 {d}일 일정{dayKey === todayKey && <span className="cal-today-tag">오늘</span>}
    </>
  )
  return (
    <section className="cal-side-card cal-side-part" aria-label={`${m + 1}월 ${d}일 일정`}>
      <SideHead
        title={title}
        count={count}
        extra={show !== 'tasks' && (
          <button type="button" className="icon-btn cal-side-add" onClick={onNewEvent} aria-label="이날 일정 추가" title="이날 일정 추가">
            <Icon name="plus" size={15} />
          </button>
        )}
      />
      <div className="cal-side-scroll">
        {count === 0 && <p className="muted small-text">이날은 할 일도 일정도 없어요.</p>}
        {allDay.length > 0 && (
          <ul className="cal-agenda">
            {allDay.map((it) => (
              <li key={it.id}>
                {it.kind === 'final' && (
                  <div className="cal-ag is-final"><span className="cal-ag-time">종일</span><b>{info.finalText === '돌아오는 날' ? '여행에서 돌아오는 날' : '프로젝트 최종 마감'}</b></div>
                )}
                {it.kind === 'event' && (
                  <button type="button" className={`cal-ag ${eventTone(it.ev)}`} onClick={() => onOpenEvent(it.ev)} ref={menus ? menuScope(() => menus.event(it.ev)) : undefined}>
                    <span className="cal-ag-time">종일</span>
                    <span className="cal-ag-text"><b>{it.ev.title}</b>{it.ev.location && <small className="muted">{it.ev.location}</small>}</span>
                  </button>
                )}
                {(it.kind === 'task' || it.kind === 'overdue') && (
                  <button type="button" className={`cal-ag is-task ${taskState(it.t, todayKey)}${it.kind === 'overdue' ? ' is-over' : ''}`} onClick={() => onOpenTask(it.t.id)} ref={menus ? menuScope(() => menus.task(it.t)) : undefined}>
                    <span className="cal-ag-time">{it.kind === 'overdue' ? `D+${daysBetween(it.t.dueDate, todayKey)}` : '마감'}</span>
                    <span className="cal-ag-text"><b>#{it.t.number} {it.t.title}</b><small className="muted">{it.t.columnName}</small></span>
                  </button>
                )}
              </li>
            ))}
          </ul>
        )}
        {timed.length > 0 && (
          <ul className="cal-agenda">
            {timed.map((b) => (
              <li key={`${b.event.source}-${b.event.id}-${b.start}`}>
                <button type="button" className={`cal-ag ${eventTone(b.event)}`} onClick={() => onOpenEvent(b.event)} ref={menus ? menuScope(() => menus.event(b.event)) : undefined}>
                  <span className="cal-ag-time num">
                    {clockLabel(b.start, true)}
                    <small>{(b.realEnd ?? b.end) >= 1440 ? '자정' : clockLabel(b.realEnd ?? b.end, true)}</small>
                  </span>
                  <span className="cal-ag-text">
                    <b>{b.event.title}</b>
                    {(b.event.location || b.event.source === 'MEETING') && (
                      <small className="muted">{b.event.source === 'MEETING' ? '회의실 예약' : ''}{b.event.location && b.event.source === 'MEETING' ? ' · ' : ''}{b.event.location}</small>
                    )}
                  </span>
                </button>
              </li>
            ))}
          </ul>
        )}
      </div>
    </section>
  )
}


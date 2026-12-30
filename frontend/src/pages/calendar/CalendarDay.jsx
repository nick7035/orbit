import { useEffect, useMemo, useRef, useState } from 'react'
import Icon from '../../components/Icon.jsx'
import {
  WEEKDAYS, addDays, clockLabel, daysBetween, dday, labelOf, layoutLanes, minutesOf, parseKey, taskTone, eventTone, weekStartOf, weekdayOf,
} from './calUtil.js'

const HOUR_PX = 52

/**
 * 하루 보기 (아이폰 캘린더의 날짜를 누른 화면).
 *   위: 그 주 한 줄 (다른 날을 누르면 바로 바뀌어요, 양옆 화살표로 주 이동)
 *   가운데: 이날까지 마무리할 일 (과제·프로젝트 마감)
 *   아래: 종일 일정 + 시간표 (여행·모임처럼 시간별 일정)
 */
export default function CalendarDay({
  dayKey, todayKey, days, monthLabel, onBack, show = 'all', showSwitch = null, onSelect, onToday, onNewEvent, onOpenEvent, onOpenTask,
}) {
  const weekStart = weekStartOf(dayKey)
  const week = Array.from({ length: 7 }, (_, i) => addDays(weekStart, i))
  const day = days(dayKey)
  const { y, m, d } = parseKey(dayKey)

  return (
    <div className="cal-dayview">
      <div className="cal-day-top">
        <button type="button" className="cal-back" onClick={onBack}>
          <Icon name="chevronLeft" size={18} /> {monthLabel}
        </button>
        <div className="cal-day-tools">
          {showSwitch}
          <button type="button" className="btn btn-sm btn-secondary" onClick={onToday}>오늘</button>
          <button type="button" className="btn btn-sm btn-primary" onClick={() => onNewEvent({ dayKey })}>
            <Icon name="plus" size={14} /> 일정
          </button>
        </div>
      </div>

      <div className="cal-week">
        <button type="button" className="cal-week-nav" aria-label="지난주" onClick={() => onSelect(addDays(dayKey, -7))}>
          <Icon name="chevronLeft" size={16} />
        </button>
        <div className="cal-week-days" role="tablist" aria-label="이번 주">
          {week.map((key, i) => {
            const info = days(key)
            const has = info.timed.length + info.allDay.length + info.due.length + info.ongoing.length > 0 || info.final
            return (
              <button
                type="button"
                key={key}
                role="tab"
                aria-selected={key === dayKey}
                className={`cal-wd${key === dayKey ? ' is-selected' : ''}${key === todayKey ? ' is-today' : ''}${i === 0 ? ' sun' : ''}${i === 6 ? ' sat' : ''}`}
                onClick={() => onSelect(key)}
              >
                <span className="cal-wd-name">{WEEKDAYS[i]}</span>
                <span className="cal-wd-num num">{parseKey(key).d}</span>
                <i className={`cal-wd-dot${has ? '' : ' is-empty'}`} aria-hidden="true" />
              </button>
            )
          })}
        </div>
        <button type="button" className="cal-week-nav" aria-label="다음 주" onClick={() => onSelect(addDays(dayKey, 7))}>
          <Icon name="chevron" size={16} />
        </button>
      </div>

      <h2 className="cal-day-title">
        {y}년 {m + 1}월 {d}일 {WEEKDAYS[weekdayOf(dayKey)]}요일
        {dayKey === todayKey && <span className="cal-today-tag">오늘</span>}
      </h2>

      <div className="cal-day-body" key={dayKey}>
        {show !== 'events' && <DueSection day={day} dayKey={dayKey} todayKey={todayKey} onOpenTask={onOpenTask} />}
        {show !== 'tasks' && <Timeline
          dayKey={dayKey}
          isToday={dayKey === todayKey}
          allDay={day.allDay}
          timed={day.timed}
          onNewEvent={onNewEvent}
          onOpenEvent={onOpenEvent}
        />}
      </div>
    </div>
  )
}

/** 이날까지 마무리할 일: 이날 마감 + (오늘이면) 마감 지난 일 + 이어서 7일 안에 마감 */
function DueSection({ day, dayKey, todayKey, onOpenTask }) {
  const [more, setMore] = useState(false)
  const notes = [
    day.final && { key: 'final', text: day.finalText === '돌아오는 날' ? '여행에서 돌아오는 날이에요' : '프로젝트 최종 마감일이에요', tone: 'bad' },
    day.start && { key: 'start', text: '프로젝트를 시작한 날이에요', tone: 'accent' },
  ].filter(Boolean)
  const empty = !day.due.length && !day.overdue.length && !notes.length && !day.ongoing.length

  return (
    <section className="cal-due" aria-label="이날까지 마무리할 일">
      <h3 className="cal-sec-title">
        <Icon name="flag" size={14} /> 이날까지 마무리할 일
        {day.due.length > 0 && <span className="cal-count num">{day.due.length}</span>}
      </h3>
      {notes.map((n) => <p key={n.key} className={`cal-note is-${n.tone}`}>{n.text}</p>)}
      {empty && <p className="muted cal-empty">이날 마감인 할 일이 없어요.</p>}
      {day.due.length > 0 && (
        <ul className="cal-tasks">
          {day.due.map((t) => <TaskRow key={t.id} task={t} onOpenTask={onOpenTask} />)}
        </ul>
      )}
      {day.overdue.length > 0 && (
        <>
          <p className="cal-sub is-bad">마감이 지났는데 아직 안 끝난 일 {day.overdue.length}</p>
          <ul className="cal-tasks">
            {day.overdue.map((t) => (
              <TaskRow key={t.id} task={t} onOpenTask={onOpenTask} badge={dday(daysBetween(todayKey, t.dueDate))} bad />
            ))}
          </ul>
        </>
      )}
      {day.ongoing.length > 0 && (
        <>
          <p className="cal-sub">이 기간에 하고 있는 일 {day.ongoing.length}</p>
          <ul className="cal-tasks is-soon">
            {day.ongoing.map((t) => (
              <TaskRow key={t.id} task={t} onOpenTask={onOpenTask} badge={`${labelOf(t.startDate)} ~ ${labelOf(t.dueDate)}`} />
            ))}
          </ul>
        </>
      )}
      {day.soon.length > 0 && (
        <>
          <button type="button" className="cal-more-toggle" onClick={() => setMore((v) => !v)} aria-expanded={more}>
            <Icon name="chevron" size={13} className={more ? 'is-open' : ''} /> 이어서 7일 안에 마감 {day.soon.length}
          </button>
          {more && (
            <ul className="cal-tasks is-soon">
              {day.soon.map((t) => (
                <TaskRow key={t.id} task={t} onOpenTask={onOpenTask} badge={`${labelOf(t.dueDate)} · ${dday(daysBetween(dayKey, t.dueDate))}`} />
              ))}
            </ul>
          )}
        </>
      )}
      {day.done.length > 0 && (
        <p className="cal-sub muted">이날 끝낸 일: {day.done.map((t) => `#${t.number} ${t.title}`).join(', ')}</p>
      )}
    </section>
  )
}

function TaskRow({ task, onOpenTask, badge, bad }) {
  return (
    <li>
      <button type="button" className="cal-task" onClick={() => onOpenTask(task.id)} title="할 일 보드에서 열기">
        <span className={`cal-task-check ${taskTone(task)}`} aria-hidden="true" />
        <span className="cal-task-text">
          <span className="cal-task-title"><span className="muted num">#{task.number}</span> {task.title}</span>
          <span className="cal-task-meta muted">
            {task.columnName}{task.assigneeName ? ` · ${task.assigneeName}` : ' · 담당자 없음'}
          </span>
        </span>
        {badge && <span className={`cal-task-badge num${bad ? ' is-bad' : ''}`}>{badge}</span>}
      </button>
    </li>
  )
}

/** 종일 줄 + 0~24시 시간표. 빈 칸을 누르면 그 시각으로 새 일정, 일정을 누르면 열어요 */
function Timeline({ dayKey, isToday, allDay, timed, onNewEvent, onOpenEvent }) {
  const scrollRef = useRef(null)
  const [now, setNow] = useState(() => minutesOf(new Date()))
  const blocks = useMemo(() => layoutLanes(timed), [timed])

  useEffect(() => {
    if (!isToday) return undefined
    const id = window.setInterval(() => setNow(minutesOf(new Date())), 60000)
    return () => window.clearInterval(id)
  }, [isToday])

  // 날이 바뀌면: 첫 일정 · 지금 시각 · 오전 8시 중 이른 때가 위쪽에 오게
  useEffect(() => {
    const el = scrollRef.current
    if (!el) return
    const first = timed.length ? Math.min(...timed.map((b) => b.start)) : null
    const anchor = Math.min(first ?? 8 * 60, isToday ? minutesOf(new Date()) : 8 * 60, 8 * 60)
    el.scrollTop = Math.max(0, (anchor / 60) * HOUR_PX - HOUR_PX / 2)
    // 날(dayKey)이 바뀔 때만 맞춰요. 일정이 더해질 때마다 튀지 않게
  }, [dayKey])

  const clickEmpty = (e) => {
    if (e.target !== e.currentTarget) return
    const rect = e.currentTarget.getBoundingClientRect()
    const min = Math.floor(((e.clientY - rect.top) / HOUR_PX) * 2) * 30
    onNewEvent({ dayKey, startMin: Math.min(Math.max(min, 0), 23 * 60) })
  }

  return (
    <section className="cal-time" aria-label="시간별 일정">
      <div className="cal-allday">
        <span className="cal-allday-label">종일</span>
        <div className="cal-allday-list">
          {allDay.length === 0 && (
            <button type="button" className="cal-allday-add" onClick={() => onNewEvent({ dayKey, allDay: true })}>
              종일 일정 추가
            </button>
          )}
          {allDay.map((ev) => (
            <button type="button" key={`${ev.source}-${ev.id}`} className={`cal-ev-chip ${eventTone(ev)}`} onClick={() => onOpenEvent(ev)}>
              {ev.title}{ev.location ? <span className="cal-ev-chip-loc"> · {ev.location}</span> : null}
            </button>
          ))}
        </div>
      </div>

      <div className="cal-scroll" ref={scrollRef}>
        <div className="cal-hours" style={{ height: 24 * HOUR_PX }}>
          {Array.from({ length: 24 }, (_, h) => (
            <div key={h} className="cal-hour" style={{ top: h * HOUR_PX }}>
              {h > 0 && <span className="cal-hour-label">{clockLabel(h * 60)}</span>}
            </div>
          ))}
          <div className="cal-lane-area" onClick={clickEmpty} role="presentation" title="눌러서 이 시각에 일정 추가">
            {blocks.map((b) => {
              const ev = b.event
              const height = Math.max(((b.end - b.start) / 60) * HOUR_PX - 2, 20)
              const short = height < 40
              return (
                <button
                  type="button"
                  key={`${ev.source}-${ev.id}`}
                  className={`cal-block ${eventTone(ev)}${short ? ' is-short' : ''}`}
                  style={{
                    top: (b.start / 60) * HOUR_PX + 1,
                    height,
                    left: `calc(${(b.lane / b.lanes) * 100}% + 2px)`,
                    width: `calc(${100 / b.lanes}% - 4px)`,
                  }}
                  onClick={() => onOpenEvent(ev)}
                >
                  <span className="cal-block-title">{ev.title}</span>
                  <span className="cal-block-time">
                    <Icon name="clock" size={11} /> {clockLabel(b.start, true)} ~ {b.end >= 1440 ? '자정' : clockLabel(b.end, true)}
                  </span>
                  {ev.location && !short && <span className="cal-block-loc">{ev.location}</span>}
                </button>
              )
            })}
          </div>
          {isToday && (
            <div className="cal-now" style={{ top: (now / 60) * HOUR_PX }} aria-label={`지금 ${clockLabel(now, true)}`}>
              <span className="cal-now-label num">{`${Math.floor(now / 60) % 12 || 12}:${String(now % 60).padStart(2, '0')}`}</span>
            </div>
          )}
        </div>
      </div>
      {timed.length === 0 && allDay.length === 0 && (
        <p className="muted cal-time-hint">시간표의 빈 칸을 누르면 그 시각으로 일정을 추가할 수 있어요.</p>
      )}
    </section>
  )
}

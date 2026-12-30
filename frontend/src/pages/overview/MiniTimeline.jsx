import { Link } from 'react-router-dom'
import { NumberCard } from './widgets.jsx'
import { ROW_PX, useLimit, useWidgetSize } from './widgetSize.js'
import './mini-timeline.css'
import { daysBetween, shiftKey, weekdayOfKey } from '../../format.js'
import { todayKst, useNow } from './useNow.js'

/**
 * 팀 현황 대시보드의 "이번 2주" 미니 타임라인 (할 일 보드 타임라인의 축소판).
 * 어제부터 14일 안에 걸친 안 끝난 할 일을 시작일 순으로 8개까지, 막대로 보여 줘요.
 * 누르면 보드에서 그 할 일이 열리고, '전체 보기' 는 보드의 타임라인으로 가요.
 */
const DAYS = 14
const LIMIT = 8
const WEEK = ['일', '월', '화', '수', '목', '금', '토']

// 날짜는 한국 날짜 기준 (PC 시간대가 달라도 서버의 마감일과 같은 날)
const shift = shiftKey
const diff = daysBetween

const TL_AXIS = 36 // 날짜 줄 (막대 보기에서만)

export default function MiniTimeline({ teamId, board, title, SectionHead, widget }) {
  const size = useWidgetSize()
  const { tier } = size
  const today = todayKst(useNow())
  const from = shift(today, -1)
  const to = shift(from, DAYS - 1)
  const days = Array.from({ length: DAYS }, (_, i) => {
    const key = shift(from, i)
    const d = Number(key.slice(8, 10))
    const wd = weekdayOfKey(key)
    return { key, d, wd }
  })

  const all = board.tasks
    .filter((t) => !t.done && (t.startDate || t.dueDate))
    .map((t) => {
      const a = t.startDate ?? t.dueDate
      const b = t.dueDate ?? t.startDate
      return { task: t, start: a <= b ? a : b, end: a <= b ? b : a }
    })
    .filter((s) => s.end >= from && s.start <= to)
    .sort((x, y) => x.start.localeCompare(y.start) || x.task.number - y.task.number)
  // 높이를 정했으면 들어가는 만큼, 자동 높이는 8개까지 (정한 개수가 있으면 그 값)
  const fit = useLimit(size, widget?.limit, all, () => (tier === 's' ? ROW_PX.list : ROW_PX.tl), tier === 's' || tier === 'xs' ? 0 : TL_AXIS)
  const limit = !size.fixed && widget?.limit == null ? LIMIT : fit
  const rows = all.slice(0, tier === 's' ? Math.min(3, limit) : limit)
  const boardUrl = `/teams/${teamId}/board`

  if (tier === 'xs') {
    const first = all[0]
    return (
      <section className="sheet mtl-sheet">
        <SectionHead title={title} />
        <NumberCard to={boardUrl} num={all.length} label="2주 안 마감" hint={first ? `#${first.task.number} ${first.task.title}` : '기간이 잡힌 할 일이 없어요'} />
      </section>
    )
  }

  if (tier === 's') {
    return (
      <section className="sheet mtl-sheet">
        <SectionHead title={title} count={all.length} tools={<Link className="link-button small" to={boardUrl}>전체 보기</Link>} />
        {rows.length === 0 ? (
          <p className="muted small mtl-empty">앞으로 2주 안에 기간이 잡힌 할 일이 없어요.</p>
        ) : (
          <ul className="hd-task-list">
            {rows.map(({ task, end }) => (
              <li key={task.id}>
                <Link className="hd-task-row" to={`${boardUrl}?task=${task.id}`}>
                  <span className="hd-task-title"><span className="mono hd-task-num">#{task.number}</span> {task.title}</span>
                  <span className={end < today ? 'hd-due-pill is-overdue num' : 'hd-outline-pill num'}>{end.slice(5).replace('-', '/')}</span>
                </Link>
              </li>
            ))}
          </ul>
        )}
        {all.length > rows.length && <Link className="hd-list-more" to={boardUrl}>{all.length - rows.length}개 더 보기</Link>}
      </section>
    )
  }

  return (
    <section className="sheet mtl-sheet">
      <SectionHead
        title={title}
        count={all.length}
        tools={<Link className="link-button small" to={boardUrl}>전체 보기</Link>}
      />
      {rows.length === 0 ? (
        <p className="muted small mtl-empty">앞으로 2주 안에 기간이 잡힌 할 일이 없어요. 할 일에 시작일·마감일을 넣으면 여기 막대로 보여요.</p>
      ) : (
        <div className={`mtl-grid is-${tier}`} style={{ '--mt-days': DAYS }}>
          <span className="mtl-corner" />
          {days.map((c) => (
            <span key={c.key} className={`mtl-day${c.key === today ? ' is-today' : ''}${c.wd === 0 || c.wd === 6 ? ' is-weekend' : ''}`}>
              {tier === 'l' && <small>{WEEK[c.wd]}</small>}{c.d}
            </span>
          ))}
          {rows.map(({ task, start, end }) => {
            const s = Math.max(0, diff(from, start))
            const e = Math.min(DAYS - 1, diff(from, end))
            const overdue = end < today
            return (
              <Link key={task.id} className="mtl-row" to={`${boardUrl}?task=${task.id}`} title={`#${task.number} ${task.title} · ${start} ~ ${end}`}>
                <span className="mtl-name"><span className="mono muted">#{task.number}</span> {task.title}</span>
                <span className="mtl-track">
                  <span
                    className={`mtl-bar is-${String(task.stage ?? '').toLowerCase()}${overdue ? ' is-overdue' : ''}${start < from ? ' cut-start' : ''}${end > to ? ' cut-end' : ''}`}
                    style={{ gridColumn: `${s + 1} / ${e + 2}` }}
                  >
                    {tier === 'l' ? task.assigneeName ?? '' : ''}
                  </span>
                </span>
              </Link>
            )
          })}
          {all.length > rows.length && (
            <Link className="mtl-more muted small" to={boardUrl}>{all.length - rows.length}개 더 보기</Link>
          )}
        </div>
      )}
    </section>
  )
}

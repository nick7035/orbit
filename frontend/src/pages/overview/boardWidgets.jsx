import { useEffect, useState } from 'react'
import { createPortal } from 'react-dom'
import { Link, useNavigate } from 'react-router-dom'
import { api } from '../../api.js'
import FileTypeIcon from '../../components/FileTypeIcon.jsx'
import Icon from '../../components/Icon.jsx'
import { menuScope } from '../../components/AppContextMenu.jsx'
import { ROLE_LABEL } from '../team/roles.js'
import FilePreview from '../../features/cloud/FilePreview.jsx'
import { visibleMenus } from '../../teamMenus.js'
import MiniTimeline from './MiniTimeline.jsx'
import { CountUp, fillClass } from './gaugeFill.jsx'
import {
  WIDGETS, isKnownType, sortContribution, sortFiles, sortLabel, sortTasks, sortUpcoming, sortWorkload, sortsFor, taskTitle, widgetIcon, widgetLabel,
} from './dashboardLayout.js'
import {
  DdayWidget, DeadlineMetric, LinksWidget, NoticeWidget, NumberCard, SectionHead, SectionIconContext, StickyWidget, UnknownWidget,
} from './widgets.jsx'
import { ChecklistWidget, MiniCalendarWidget, PomodoroWidget } from './extraWidgets.jsx'
import { ROW_PX, atLeast, memoExtra, useLimit, useWidgetSize } from './widgetSize.js'
import { daysBetween, formatTime, kstDayKey, kstParts } from '../../format.js'
import { todayKst, useNow } from './useNow.js'

/**
 * 대시보드 위젯 안쪽 내용.
 * 위젯 크기(useWidgetSize 의 tier: xs·s·m·l)에 따라 "무엇을 그릴지" 정해요. 숨기는 정보는 그리지 않아요(CSS 로 감추기만 하지 않음).
 * 개수는 widget.limit 이 있으면 그 값, 없으면(자동) 높이를 정한 위젯은 들어가는 만큼, 자동 높이는 단계별 개수예요.
 */

const TWO_WEEKS = 14 * 86400000
const UPCOMING_CAP = 5 // 서버가 일정·파일을 5건만 줘요

/** 고른 조건에 맞는 카드 */
function tasksFor(cfg, all) {
  switch (cfg.filter) {
    case 'due': return all.filter((t) => !t.done && t.daysLeft != null && (cfg.overdueOnly ? t.overdue : t.daysLeft <= cfg.days))
    case 'mine': return all.filter((t) => t.mine && (cfg.includeDone || !t.done))
    case 'all': return all
    case 'unassigned': return all.filter((t) => !t.assigneeId && !t.done)
    case 'done': return all.filter((t) => t.done && t.completedAt && Date.now() - new Date(t.completedAt).getTime() <= TWO_WEEKS)
    default: return all.filter((t) => t.columnId === cfg.col)
  }
}

function emptyText(cfg) {
  switch (cfg.filter) {
    case 'due': return cfg.overdueOnly ? '기한이 지난 카드가 없어요' : `${cfg.days}일 안에 마감인 급한 할 일이 없어요`
    case 'mine': return cfg.includeDone ? '나에게 배정된 카드가 아직 없어요' : '나에게 배정된 남은 할 일이 없어요'
    case 'all': return '보드에 카드가 아직 없어요'
    case 'unassigned': return '모든 카드에 담당자가 있어요'
    case 'done': return '최근 2주 동안 완료한 카드가 없어요'
    default: return '이 칸에 카드가 없어요'
  }
}

/** 비어 있으면 좋은 목록 (초록 체크) */
const isPositive = (cfg) => cfg.filter === 'due' || cfg.filter === 'unassigned' || (cfg.filter === 'mine' && !cfg.includeDone)

// ---------------------------------------------------------------- 위젯 내용

function SortSelect({ widget, onSort }) {
  const options = sortsFor(widget)
  if (!options) return null
  const now = options.find((o) => o.key === widget.sort) ?? options[0]
  return (
    <span className="hd-sort">
      {/* 순서를 뒤집어 둔 위젯(오른쪽 클릭 메뉴·위젯 설정)은 뒤집힌 이름을 따로 보여 줘요. 원래 이름을 고르면 되돌아가요 */}
      <select aria-label="정렬" title={now.tie} value={widget.rev ? 'reversed' : now.key} onChange={(e) => onSort({ sort: e.target.value, rev: undefined })}>
        {widget.rev && <option value="reversed">{sortLabel(now, true)}</option>}
        {options.map((o) => <option key={o.key} value={o.key}>{o.label}</option>)}
      </select>
    </span>
  )
}

export function WidgetContent(props) {
  const { widget } = props
  return (
    <SectionIconContext.Provider value={isKnownType(widget.type) ? widgetIcon(widget) : null}>
      <Content {...props} />
    </SectionIconContext.Provider>
  )
}

function Content({
  widget, teamId, activeTeam, overview, board, boardError, editing, notice, onSort, onCfg, onOpenNotice, onComposeNotice,
}) {
  const { tier } = useWidgetSize()
  if (!isKnownType(widget.type)) return <UnknownWidget />
  // 아주 좁으면 정렬 선택은 빼요 (이동 링크만)
  const sort = !editing && tier !== 'xs' && <SortSelect widget={widget} onSort={onSort} />

  switch (widget.type) {
    case 'summary': return <SummaryWidget cfg={widget.cfg} overview={overview} board={board} boardError={boardError} activeTeam={activeTeam} />
    case 'tasks': return <TasksWidget widget={widget} teamId={teamId} overview={overview} board={board} boardError={boardError} sort={sort} />
    case 'upcoming': return <UpcomingWidget teamId={teamId} widget={widget} list={sortUpcoming(overview.upcoming ?? [], widget.sort, widget.rev)} sort={sort} />
    case 'recentFiles': return <FilesWidget teamId={teamId} widget={widget} list={sortFiles(overview.recentFiles ?? [], widget.sort, widget.rev)} sort={sort} />
    case 'contribution': return <ContributionWidget teamId={teamId} widget={widget} sort={sort} />
    case 'dday': return <DdayWidget cfg={widget.cfg} team={overview.team} personal={!!activeTeam?.personal} />
    case 'links': return <LinksWidget cfg={widget.cfg} teamId={teamId} team={activeTeam} onCfg={onCfg} />
    case 'notice': return <NoticeWidget cfg={widget.cfg} notice={notice} onOpen={onOpenNotice} onCompose={onComposeNotice} />
    case 'sticky': return <StickyWidget widget={widget} onCfg={onCfg} />
    case 'pomodoro': return <PomodoroWidget widget={widget} onCfg={onCfg} editing={editing} />
    case 'checklist': return <ChecklistWidget widget={widget} onCfg={onCfg} />
    case 'miniCalendar': return <MiniCalendarWidget cfg={widget.cfg} teamId={teamId} overview={overview} board={board} />
    default: break
  }

  if (!board) return <BoardWaiting title={widgetLabel(widget, null)} error={boardError} />
  if (widget.type === 'timeline') return <MiniTimeline teamId={teamId} board={board} title={WIDGETS.timeline.label} SectionHead={SectionHead} widget={widget} />
  return <WorkloadWidget teamId={teamId} widget={widget} board={board} sort={sort} />
}

const boardWaitingText = (error) => (error ? `할 일 보드를 불러오지 못했어요: ${error}` : '할 일 보드를 불러오는 중…')

function BoardWaiting({ title, error }) {
  return (
    <section className="sheet">
      <SectionHead title={title} />
      <p className="muted small" style={{ margin: 0 }}>{boardWaitingText(error)}</p>
    </section>
  )
}

function TasksWidget({ widget, teamId, overview, board, boardError, sort }) {
  const cfg = widget.cfg
  const boardUrl = `/teams/${teamId}/board`
  if (cfg.summary === 'only' && cfg.filter === 'mine') return <MemoWidget memo={overview.memo} />
  const memo = cfg.summary === 'top' && cfg.filter === 'mine' ? overview.memo : null
  const title = taskTitle(cfg, board?.columns)

  // 보드를 못 받았을 때도 마감 임박 · 내 할 일은 개요 데이터로 보여 줘요
  let source = board?.tasks
  if (!board) {
    if (cfg.filter === 'due' && (cfg.overdueOnly || cfg.days <= 7)) {
      source = (overview.dueSoon ?? []).filter((t) => t.daysLeft != null && (cfg.overdueOnly ? t.overdue : t.daysLeft <= cfg.days))
    } else if (cfg.filter === 'mine' && !cfg.includeDone) {
      source = overview.myTasks ?? []
    } else {
      return <BoardWaiting title={cfg.filter === 'column' ? '보드 칸' : title} error={boardError} />
    }
  }

  const col = cfg.filter === 'column' ? board.columns.find((c) => c.id === cfg.col) : null
  if (cfg.filter === 'column' && !col) {
    return (
      <section className="sheet">
        <SectionHead title="없어진 칸" />
        <p className="muted small" style={{ margin: 0 }}>보드에서 이 칸이 없어졌어요. 설정에서 다른 칸을 고르거나 빼 주세요.</p>
      </section>
    )
  }

  const raw = board ? tasksFor(cfg, source) : source
  const list = sortTasks(raw, widget.sort, widget.rev)
  const urgent = cfg.filter === 'due' && !cfg.overdueOnly ? raw.filter((t) => t.overdue || t.daysLeft === 0).length : 0
  const moreTo = cfg.filter === 'mine' || cfg.filter === 'column' ? boardUrl : `${boardUrl}#team-status`
  const headTitle = col ? <><span className={`hd-col-dot${col.done ? ' is-done' : ''}`} aria-hidden="true" />{col.name}</> : title

  return (
    <TasksBody
      widget={widget} list={list} urgent={urgent} memo={memo} col={col} headTitle={headTitle}
      boardUrl={boardUrl} moreTo={moreTo} sort={sort}
    />
  )
}

function TasksBody({ widget, list, urgent, memo, col, headTitle, boardUrl, moreTo, sort }) {
  const cfg = widget.cfg
  const size = useWidgetSize()
  const { tier, cardCols } = size
  const view = widget.view
  const groupBy = cfg.filter === 'column' ? 'assignee' : 'column'

  // 내 일 요약 상자 (목록 위에): 작으면 줄여요
  const memoLines = memo?.lines ? (tier === 's' ? memo.lines.slice(0, 2) : atLeast(tier, 'm') ? memo.lines : []) : []
  const memoH = memo && tier !== 'xs' ? memoExtra(memoLines.length) : 0

  // 높이를 정한 위젯은 들어가는 만큼 (줄 높이는 CSS 와 맞춰 둔 값)
  const keys = new Set()
  const costs = list.map((t, i) => {
    if (view === 'card') return i % Math.max(1, cardCols) === 0 ? ROW_PX.card : 0
    if (view === 'group') {
      const k = groupBy === 'assignee' ? (t.assigneeName ?? '담당자 없음') : (t.columnName ?? '칸 없음')
      const head = keys.has(k) ? 0 : ROW_PX.group
      keys.add(k)
      return head + ROW_PX.list
    }
    return ROW_PX.list
  })
  const rowCost = view === 'card' ? 0 : ROW_PX.list
  const limit = useLimit(size, widget.limit, list, (_, i) => costs[i] ?? rowCost, memoH)

  if (tier === 'xs') {
    const first = list[0]
    const overdue = list.filter((t) => !t.done && t.overdue).length
    const badge = urgent > 0 ? <span className="pill bad num">급함 {urgent}</span> : overdue > 0 ? <span className="pill bad num">지남 {overdue}</span> : null
    return (
      <section className={`sheet${col ? ' hd-col-sheet' : ''}`}>
        <SectionHead title={headTitle} />
        <NumberCard
          to={moreTo}
          num={list.length}
          label="카드"
          badge={badge}
          hint={first ? `#${first.number} ${first.title}` : emptyText(cfg)}
        />
      </section>
    )
  }

  return (
    <section className={`sheet${col ? ' hd-col-sheet' : ''}`}>
      <SectionHead
        title={headTitle}
        count={list.length}
        badge={urgent > 0 ? <span className="pill bad num">급함 {urgent}</span> : null}
        tools={<>{sort}<Link className="hd-more-link" to={moreTo}>보드 <Icon name="chevron" size={14} /></Link></>}
      />
      {memo && (
        <div className="hd-memo-top">
          <b>{memo.headline}</b>
          {memoLines.length > 0 && <ul className="hd-memo-list">{memoLines.map((line, i) => <li key={`${i}-${line}`}>{line}</li>)}</ul>}
        </div>
      )}
      <TaskView
        tasks={list}
        view={view}
        limit={limit}
        tier={tier}
        cols={cardCols}
        boardUrl={boardUrl}
        empty={emptyText(cfg)}
        positive={isPositive(cfg)}
        groupBy={groupBy}
        hideColumn={cfg.filter === 'column'}
      />
      {list.length > limit && <Link className="hd-list-more" to={moreTo}>{list.length - limit}개 더 보기</Link>}
    </section>
  )
}

/** 지났는지는 보드와 같이 서버가 정한 overdue 로 봐요 (기한 안에 내고 검토를 기다리는 카드는 지난 게 아니에요) */
function urgency({ daysLeft, overdue }) {
  if (daysLeft < 0 && !overdue) return { level: 'week', label: '검토 중' }
  if (daysLeft < 0) return { level: 'overdue', label: `${-daysLeft}일 지남` }
  if (daysLeft === 0) return { level: 'today', label: '오늘 마감' }
  if (daysLeft <= 2) return { level: 'soon', label: `D-${daysLeft}` }
  return { level: 'week', label: `D-${daysLeft}` }
}

function DuePill({ task }) {
  if (task.done) return <span className="pill good">완료</span>
  if (task.daysLeft == null) return null
  const u = urgency(task)
  return <span className={`hd-due-pill is-${u.level} num`}>{u.label}</span>
}

function TaskView({ tasks, view, limit, tier, cols, boardUrl, empty, positive = false, groupBy = 'column', hideColumn = false }) {
  const navigate = useNavigate()
  if (tasks.length === 0) {
    return positive ? (
      <p className="hd-empty-inline"><Icon name="checkCircle" size={16} /> {empty}</p>
    ) : (
      <p className="hd-empty-inline muted">{empty}</p>
    )
  }
  const shown = tasks.slice(0, limit)
  const to = (t) => `${boardUrl}?task=${t.id}`
  const rowMenu = (t) => menuScope(() => ({
    title: `#${t.number} ${t.title}`,
    items: [
      { key: 'open', label: '카드 열기', icon: 'eye', onSelect: () => navigate(to(t)) },
      { key: 'board', label: '할 일 보드로', icon: 'board', onSelect: () => navigate(boardUrl) },
    ],
  }))
  const level = (t) => (!t.done && t.daysLeft != null ? urgency(t).level : '')
  const showAssignee = atLeast(tier, 'm')
  const showColumn = tier === 'l' && !hideColumn

  if (view === 'card') {
    return (
      <ul className="hd-task-cards" style={{ '--cols': Math.max(1, cols) }}>
        {shown.map((t) => {
          const small = [showColumn && t.columnName, showAssignee && (t.assigneeName ?? '담당자 없음')].filter(Boolean).join(' · ')
          return (
            <li key={t.id}>
              <Link className={`hd-task-card${level(t) ? ` is-${level(t)}` : ''}${t.done ? ' is-done' : ''}`} to={to(t)} ref={rowMenu(t)}>
                <span className="hd-task-card-top">
                  <span className="mono hd-task-num">#{t.number}</span>
                  <DuePill task={t} />
                </span>
                <b>{t.title}</b>
                {small && <small className="muted">{small}</small>}
              </Link>
            </li>
          )
        })}
      </ul>
    )
  }

  const row = (t) => (
    <li key={t.id}>
      <Link className={`hd-task-row${level(t) === 'overdue' || level(t) === 'today' ? ` is-${level(t)}` : ''}${t.done ? ' is-done' : ''}`} to={to(t)} ref={rowMenu(t)}>
        <span className="hd-task-title">
          <span className="mono hd-task-num">#{t.number}</span> {t.title}
        </span>
        <DuePill task={t} />
        {showAssignee && t.assigneeName && <span className="hd-task-meta">{t.assigneeName}</span>}
        {showColumn && t.columnName && view !== 'group' && <span className="hd-outline-pill">{t.columnName}</span>}
      </Link>
    </li>
  )

  if (view === 'group') {
    const groups = new Map()
    for (const t of shown) {
      const k = groupBy === 'assignee' ? (t.assigneeName ?? '담당자 없음') : (t.columnName ?? '칸 없음')
      if (!groups.has(k)) groups.set(k, [])
      groups.get(k).push(t)
    }
    return (
      <div className="hd-task-groups">
        {[...groups.entries()].map(([name, list]) => (
          <div key={name} className="hd-task-group">
            <div className="hd-task-group-head"><b>{name}</b><span className="muted num">{list.length}</span></div>
            <ul className="hd-task-list">{list.map(row)}</ul>
          </div>
        ))}
      </div>
    )
  }

  return <ul className="hd-task-list">{shown.map(row)}</ul>
}

const SUMMARY_LINKS = ['board', 'chat', 'cloud']

function SummaryWidget({ cfg, overview, board, boardError, activeTeam }) {
  const { tier } = useWidgetSize()
  const { team, progress } = overview
  const personal = !!activeTeam?.personal // 개인 공간은 나 혼자라 진행률이 하나예요 (할 일 보드와 같게)
  const pct = (a, b) => (b ? Math.round((a / b) * 100) : 0)
  // 보드를 받았으면 보드로 계산해요 (방금 바꾼 카드까지)
  let rates = progress
  if (board) {
    const done = board.tasks.filter((t) => t.done).length
    const mine = board.tasks.filter((t) => t.mine)
    const mineDone = mine.filter((t) => t.done).length
    rates = {
      team: { percent: pct(done, board.tasks.length), total: board.tasks.length, done },
      mine: { percent: pct(mineDone, mine.length), total: mine.length, done: mineDone },
    }
  }

  if (tier === 'xs') {
    return (
      <section className="sheet">
        <SectionHead title="진행률" />
        <NumberCard to={`/teams/${team.id}/board`} num={`${rates.team.percent}%`} label={personal ? '전체' : '팀 전체'}
          hint={personal ? undefined : `내 진행률 ${rates.mine.percent}%`} />
      </section>
    )
  }

  const identity = cfg.identity && atLeast(tier, 'm')
  // 개인 공간에는 마감일을 설정하는 곳이 없어서, 없으면 칸을 숨겨요
  const deadline = cfg.deadline && atLeast(tier, 'm') && !(personal && !team.finalDeadline)
  const links = identity && cfg.links && tier === 'l' ? visibleMenus(activeTeam).filter((m) => SUMMARY_LINKS.includes(m.key)) : []
  const cells = (personal ? 1 : 2) + (deadline ? 1 : 0)
  const template = `${identity ? 'minmax(180px, 1.3fr) ' : ''}repeat(${cells}, minmax(120px, 1fr))`

  return (
    <section className="sheet hd-overview-sheet" style={{ '--ov-columns': template }}>
      {!identity && <div className="hd-ov-wide"><SectionHead title="진행률" /></div>}
      {identity && (
        <div className="hd-ov-identity">
          <div className="hd-ov-title-row">
            <h1>{team.name}</h1>
            {personal ? <span className="pill accent">나만 쓰는 공간</span> : team.templateName && <span className="pill accent">{team.templateName}</span>}
            {!personal && team.myRole && <span className="hd-outline-pill">{ROLE_LABEL[team.myRole] ?? team.myRole}</span>}
          </div>
          {links.length > 0 && (
            <div className="hd-ov-links">
              {links.map((m) => (
                <Link key={m.key} className={`btn btn-sm ${m.key === 'board' ? 'btn-primary' : 'btn-secondary'}`} to={`/teams/${team.id}/${m.key}`}>
                  <Icon name={m.icon} size={14} /> {m.label}
                </Link>
              ))}
            </div>
          )}
        </div>
      )}
      <ProgressMetric label={personal ? '전체 진행률' : '팀 전체 진행률'} rate={rates.team} emptyText="카드가 없어요" />
      {!personal && <ProgressMetric label="내 진행률" rate={rates.mine} accent emptyText="맡은 카드 없음" />}
      {deadline && <DeadlineMetric team={team} />}
      {cfg.columns && (
        <div className="hd-ov-wide">
          {!board ? <p className="muted small" style={{ margin: 0 }}>{boardWaitingText(boardError)}</p> : <ColumnBar board={board} legend={atLeast(tier, 'm')} />}
        </div>
      )}
    </section>
  )
}

function ColumnBar({ board, legend }) {
  if (!board.tasks.length) return <p className="muted small" style={{ margin: 0 }}>아직 카드가 없어요.</p>
  const opacity = (c) => ({ '--o': 0.25 + (0.6 * c.position) / Math.max(1, board.columns.length - 1) })
  return (
    <>
      <div className="hd-stack-bar" role="img" aria-label="칸별 카드 수">
        {board.columns.filter((c) => c.count > 0).map((c) => (
          <span key={c.id} className={c.done ? 'is-done' : ''} style={{ flexGrow: c.count, ...opacity(c) }} title={`${c.name} ${c.count}`} />
        ))}
      </div>
      {legend && (
        <ul className="hd-col-legend">
          {board.columns.map((c) => (
            <li key={c.id}>
              <span className={`hd-col-dot${c.done ? ' is-done' : ''}`} style={opacity(c)} />
              {c.name} <b className="num">{c.count}</b>
            </li>
          ))}
        </ul>
      )}
    </>
  )
}

// 담당자 한 줄의 실제 높이: 글자 줄 20.2 + 줄 사이 최소 5.6 (.hd-load-fill 의 gap). 첫 줄 앞에는 사이가 없어요
const workloadRowPx = (_, i) => (i ? 25.8 : 20.2)
/** 공통 계산(ROW_PX)보다 실제로 더 남는 높이. 낮은 위젯(200px 미만)은 안쪽 여백과 제목 아래가 더 좁아요 */
const workloadSpare = ({ heightTier, tier }) => (heightTier !== 'short' ? 3.5 : tier === 'm' ? 23.5 : 15.5)

function WorkloadWidget({ teamId, widget, board, sort }) {
  const size = useWidgetSize()
  const { tier } = size
  const [open, setOpen] = useState(false) // 더 보기: 보드로 가지 않고 이 자리에서 펼쳐요
  const rows = sortWorkload(board.members.map((m) => {
    const list = board.tasks.filter((t) => String(t.assigneeId) === String(m.userId))
    const done = list.filter((t) => t.done).length
    return {
      ...m,
      total: list.length,
      done,
      open: list.length - done,
      overdue: list.filter((t) => !t.done && t.overdue).length,
    }
  }), widget.sort, widget.rev)
  const max = Math.max(1, ...rows.map((r) => r.total))
  const unassigned = board.tasks.filter((t) => !t.assigneeId && !t.done).length
  const fit = useLimit(size, widget.limit, rows, workloadRowPx, (tier === 'l' && unassigned > 0 ? 30 : 0) - workloadSpare(size))
  // 높이를 정한 위젯은 좁아도 들어가는 만큼 다 보여 줘요 (3명으로 자르면 아래가 비어요)
  const limit = tier === 'xs' && !size.fixed ? Math.min(3, fit) : fit
  const shown = open ? rows : rows.slice(0, limit)
  const more = rows.length - limit
  // 높이를 정한 위젯: 한 줄이 더 못 들어가고 남은 자투리를 줄 사이로 나눠요 (사이는 22px 까지만 벌어져요)
  const fill = size.fixed && widget.limit == null && !open

  return (
    <section className={`sheet${fill ? ' hd-load-fill' : ''}`}>
      <SectionHead title="담당자별 현황" tools={<>{sort}<Link className="hd-more-link" to={`/teams/${teamId}/board#team-status`}>보드 <Icon name="chevron" size={14} /></Link></>} />
      {rows.length === 0 ? <p className="muted small" style={{ margin: 0 }}>팀원이 없어요.</p> : (
        <ul className={`hd-load-list${tier === 'xs' ? ' is-xs' : ''}`} style={fill ? { maxHeight: shown.length * 42.2 - 22 } : undefined}>
          {shown.map((r) => (
            <li key={r.userId}>
              <span className="hd-load-name">{r.name}</span>
              {tier !== 'xs' && (
                <span className="hd-load-bar" aria-hidden="true">
                  <span className="is-done" style={{ width: `${(r.done / max) * 100}%` }} />
                  <span style={{ width: `${(r.open / max) * 100}%` }} />
                </span>
              )}
              <span className="hd-load-num num">
                {tier === 'xs' ? r.open : tier === 's' ? `남은 ${r.open}` : <>남은 {r.open} · 완료 {r.done}</>}
                {tier === 'l' && r.overdue > 0 && <b className="hd-load-bad"> · 지남 {r.overdue}</b>}
              </span>
            </li>
          ))}
        </ul>
      )}
      {more > 0 && (
        <button type="button" className="link-button hd-list-more" aria-expanded={open} onClick={() => setOpen(!open)}>
          {open ? '접기' : `${more}명 더 보기`}
        </button>
      )}
      {tier === 'l' && unassigned > 0 && <p className="muted small num" style={{ margin: '10px 0 0' }}>담당자 없는 남은 카드 {unassigned}개</p>}
    </section>
  )
}

function ContributionWidget({ teamId, widget, sort }) {
  const size = useWidgetSize()
  const { tier } = size
  const [data, setData] = useState(null)
  const [error, setError] = useState('')
  const [again, setAgain] = useState(0)
  useEffect(() => {
    let alive = true
    setError('')
    api(`/api/teams/${teamId}/contribution?days=28`)
      .then((d) => alive && setData(d))
      .catch((e) => alive && setError(e.message))
    return () => {
      alive = false
    }
  }, [teamId, again])

  const byScore = data ? sortContribution(data.members, 'score') : []
  const members = data ? sortContribution(data.members, widget.sort, widget.rev) : []
  const limit = useLimit(size, widget.limit, members, () => ROW_PX.load, tier === 'l' ? 28 : 0)
  const me = members.find((m) => m.me)
  // 내가 잘리면 마지막 줄을 나로 바꿔서 총 limit 줄을 지켜요
  const shown = me && !members.slice(0, limit).includes(me) ? [...members.slice(0, Math.max(0, limit - 1)), me] : members.slice(0, limit)
  const more = members.length - shown.length
  const moreTo = `/teams/${teamId}/contribution`
  const noRecord = data && members.every((m) => !m.score)

  let body = null
  if (data && tier === 'xs') {
    // 1등과 나: 내가 1등이면 "1위 (나)" + 2등
    // 정렬과 상관없이 점수순으로: 1위와 내 순위 (내가 1위면 2위)
    const rows = noRecord ? [] : [byScore[0], byScore[0]?.me ? byScore[1] : me].filter(Boolean)
    body = noRecord ? <p className="muted small" style={{ margin: 0 }}>최근 4주 기록 없음</p> : (
      <ul className="hd-load-list is-xs">
        {rows.map((m) => (
          <li key={m.userId} className={m.me ? 'is-me' : ''}>
            <span className="hd-load-name">{byScore.indexOf(m) + 1}위 {m.name}{m.me && ' (나)'}</span>
            <span className="hd-load-num num">{m.share}%</span>
          </li>
        ))}
      </ul>
    )
  } else if (data) {
    body = (
      <ul className="hd-load-list">
        {shown.map((m) => (
          <li key={m.userId} className={m.me ? 'is-me' : ''}>
            <span className="hd-load-name">{m.name}{m.me && ' (나)'}</span>
            <span className="hd-load-bar" aria-hidden="true"><span className="is-accent" style={{ width: `${m.share}%` }} /></span>
            <span className="hd-load-num num">{atLeast(tier, 'm') ? `${m.share}% · 카드 ${m.tasksDone} · 파일 ${m.files}` : `${m.share}%`}</span>
          </li>
        ))}
      </ul>
    )
  }

  return (
    <section className="sheet">
      <SectionHead title="기여도" tools={<>{sort}<Link className="hd-more-link" to={moreTo}>자세히 <Icon name="chevron" size={14} /></Link></>} />
      {error && <p className="muted small" style={{ margin: 0 }}>기여도를 불러오지 못했어요: {error}{' '}
        <button type="button" className="link-button" onClick={() => setAgain((n) => n + 1)}>다시 시도</button></p>}
      {!data && !error && <p className="muted small" style={{ margin: 0 }}>불러오는 중…</p>}
      {body}
      {more > 0 && tier !== 'xs' && <Link className="hd-list-more" to={moreTo}>{more}명 더 보기</Link>}
      {tier === 'l' && <p className="muted small" style={{ margin: '10px 0 0' }}>최근 4주 · 평가가 아닌 참고용이에요.</p>}
    </section>
  )
}

function MemoWidget({ memo }) {
  const { tier } = useWidgetSize()
  if (!memo) {
    return (
      <section className="sheet hd-memo-sheet" aria-label="내 일 메모">
        <SectionHead icon="note" title="내 일 요약" />
        <p className="muted small" style={{ margin: 0 }}>아직 메모할 내 일이 없어요.</p>
      </section>
    )
  }
  const lines = tier === 'xs' ? [] : tier === 's' ? (memo.lines ?? []).slice(0, 2) : memo.lines ?? []
  return (
    <section className="sheet hd-memo-sheet" aria-label="내 일 메모">
      <SectionHead icon="note" title="내 일 요약" />
      <b className="hd-memo-headline">{memo.headline}</b>
      {lines.length > 0 && <ul className="hd-memo-list">{lines.map((line, i) => <li key={`${i}-${line}`}>{line}</li>)}</ul>}
    </section>
  )
}

const KIND_ICON = { EVENT: 'calendar', MEETING: 'video', FINAL_DEADLINE: 'flag' }

function UpcomingWidget({ teamId, widget, list: received, sort }) {
  // 켜 둔 채 자정을 넘겨도 맞게 남은 날은 여기서 다시 세요. 지나간 일정은 빼요
  const today = todayKst(useNow())
  const list = received.map((e) => ({ ...e, daysLeft: daysBetween(today, kstDayKey(e.startsAt)) })).filter((e) => e.daysLeft >= 0)
  const size = useWidgetSize()
  const { tier } = size
  const rowPx = atLeast(tier, 'm') ? ROW_PX.list2 : ROW_PX.list
  const twoCols = tier === 'l' // 2열이면 두 항목이 한 줄을 써요
  const limit = Math.min(UPCOMING_CAP, useLimit(size, widget.limit, list, (_, i) => (twoCols && i % 2 ? 0 : rowPx), list.length >= UPCOMING_CAP ? ROW_PX.more : 0))
  const calendarTo = `/teams/${teamId}/calendar`
  const when = (e) => (e.daysLeft === 0 ? '오늘' : `D-${e.daysLeft}`)

  if (tier === 'xs') {
    const next = list[0]
    return (
      <section className="sheet">
        <SectionHead title="다가오는 일정" />
        {next ? (
          <NumberCard to={calendarTo} num={when(next)} label="다음 일정" hint={next.title} />
        ) : <p className="muted small" style={{ margin: 0 }}>예정된 일정이 없어요.</p>}
      </section>
    )
  }

  const shown = list.slice(0, limit)
  return (
    <section className="sheet">
      <SectionHead title="다가오는 일정(30일 이내)" tools={sort} />
      {list.length === 0 ? <p className="muted small" style={{ margin: 0 }}>예정된 일정이 없어요.</p> : (
        <ul className={`hd-mini-list${tier === 'l' ? ' is-2col' : ''}`}>
          {shown.map((e, i) => (
            <li key={`${e.kind}-${e.startsAt}-${i}`} className="hd-mini-row">
              <span className={e.daysLeft <= 1 ? 'hd-due-pill is-today num' : 'hd-outline-pill num'}>{when(e)}</span>
              {tier === 'l' && <span className="hd-mini-icon"><Icon name={KIND_ICON[e.kind] ?? 'calendar'} size={14} /></span>}
              <span className="hd-mini-body"><b>{e.title}</b>{atLeast(tier, 'm') && <small>{formatWhen(e)}</small>}</span>
            </li>
          ))}
        </ul>
      )}
      {(list.length > shown.length || list.length >= UPCOMING_CAP) && <Link className="hd-list-more" to={calendarTo}>캘린더에서 모두 보기</Link>}
    </section>
  )
}

function FilesWidget({ teamId, widget, list, sort }) {
  const size = useWidgetSize()
  const { tier } = size
  const rowPx = atLeast(tier, 'm') ? ROW_PX.list2 : ROW_PX.list
  const twoCols = tier === 'l'
  const limit = Math.min(UPCOMING_CAP, useLimit(size, widget.limit, list, (_, i) => (twoCols && i % 2 ? 0 : rowPx), list.length >= UPCOMING_CAP ? ROW_PX.more : 0))
  const cloudTo = `/teams/${teamId}/cloud`
  const navigate = useNavigate()
  // 파일을 누르면 화면을 옮기지 않고 미리보기 창만 띄워요 (닫으면 대시보드 그대로)
  const [previewId, setPreviewId] = useState(null)
  // 위젯 틀(container-type) 안에 두면 창이 위젯 크기에 갇혀서 body 에 붙여요
  const preview = previewId != null && createPortal(
    <FilePreview fileId={previewId} previewOnly onClose={() => setPreviewId(null)} />,
    document.body,
  )
  const fileMenu = (f) => menuScope(() => ({
    title: f.name,
    items: [
      { key: 'rf-preview', label: '미리보기', icon: 'eye', onSelect: () => setPreviewId(f.id) },
      { key: 'rf-cloud', label: '팀 클라우드에서 보기', icon: 'folder', onSelect: () => navigate(`${cloudTo}?file=${f.id}`) },
    ],
  }))

  if (tier === 'xs') {
    return (
      <section className="sheet">
        <SectionHead title="최근 파일" />
        {list.length === 0 ? <p className="muted small" style={{ margin: 0 }}>아직 올라온 파일이 없어요.</p> : (
          <button type="button" className="hd-numcard hd-file-open" aria-label={`${list[0].name} 미리보기`}
            onClick={() => setPreviewId(list[0].id)} ref={fileMenu(list[0])}>
            <span className="hd-numcard-top"><span className="hd-numcard-label muted">최근 파일</span></span>
            <strong className="hd-numcard-num num">{list.length}</strong>
            <small className="hd-numcard-hint muted">{list[0].name}</small>
          </button>
        )}
        {preview}
      </section>
    )
  }

  const shown = list.slice(0, limit)
  return (
    <section className="sheet">
      <SectionHead title="최근 파일" tools={<>{sort}<Link className="hd-more-link" to={cloudTo}>클라우드 <Icon name="chevron" size={14} /></Link></>} />
      {list.length === 0 ? <p className="muted small" style={{ margin: 0 }}>아직 올라온 파일이 없어요.</p> : (
        <ul className={`hd-mini-list${tier === 'l' ? ' is-2col' : ''}`}>
          {shown.map((f) => {
            const sub = [f.uploadedByName, timeAgo(f.updatedAt), tier === 'l' && f.versionNo > 1 ? `v${f.versionNo}` : null].filter(Boolean).join(' · ')
            return (
              <li key={f.id}>
                <button type="button" className="hd-mini-row is-link hd-file-open" onClick={() => setPreviewId(f.id)} ref={fileMenu(f)}>
                  <FileTypeIcon name={f.name} size={atLeast(tier, 'm') ? 28 : 22} />
                  <span className="hd-mini-body">
                    <b>{f.name}</b>
                    {atLeast(tier, 'm') && <small className="num">{sub}</small>}
                  </span>
                </button>
              </li>
            )
          })}
        </ul>
      )}
      {(list.length > shown.length || list.length >= UPCOMING_CAP) && <Link className="hd-list-more" to={cloudTo}>클라우드에서 모두 보기</Link>}
      {preview}
    </section>
  )
}

function ProgressMetric({ label, rate, accent, emptyText }) {
  return (
    <div className="hd-metric">
      <div className="hd-metric-top">
        <span>{label}</span>
        <strong className={`num${accent ? ' is-accent' : ''}`}><CountUp value={rate.percent} />%</strong>
      </div>
      <div className={`hd-bar${fillClass}`} role="progressbar" aria-label={label} aria-valuenow={rate.percent} aria-valuemin={0} aria-valuemax={100}>
        <span className={accent ? 'is-accent' : ''} style={{ width: `${rate.percent}%` }} />
      </div>
      <small className="muted num">{rate.total === 0 ? emptyText : `카드 ${rate.total}개 중 ${rate.done}개 완료`}</small>
    </div>
  )
}

function formatWhen(e) {
  const d = kstParts(e.startsAt) // 한국 시간 기준
  const day = `${d.m}월 ${d.d}일`
  if (e.allDay) return day + (e.location ? ` · ${e.location}` : '')
  const t = formatTime(e.startsAt)
  return `${day} ${t}` + (e.location ? ` · ${e.location}` : '')
}

function timeAgo(value) {
  const minutes = Math.floor((Date.now() - new Date(value).getTime()) / 60000)
  if (minutes < 1) return '방금'
  if (minutes < 60) return `${minutes}분 전`
  if (minutes < 60 * 24) return `${Math.floor(minutes / 60)}시간 전`
  return `${Math.floor(minutes / (60 * 24))}일 전`
}

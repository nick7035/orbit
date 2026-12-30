import { useEffect, useState } from 'react'
import { Link, useLocation, useParams, useSearchParams, useNavigate } from 'react-router-dom'
import { fetchReport, fetchReports } from './reportApi.js'
import { useLoginUser } from '../../auth.js'
import Avatar from '../../components/Avatar.jsx'
import Icon from '../../components/Icon.jsx'
import InsightSection from './InsightSection.jsx'
import './report.css'
import { usePageMenu } from '../../components/AppContextMenu.jsx'
import { kstParts, weekdayOfKey } from '../../format.js'

/**
 * 주간 리포트 (/teams/:teamId/reports). 설계: docs/주간리포트.md
 * 왼쪽은 주 목록, 오른쪽은 고른 주의 리포트.
 * ?week=리포트id 로 들어오면 그 주를 열어요 (채팅의 리포트 카드에서 쓸 주소). ?week=preview 는 이번 주 미리 보기.
 *
 * 리포트 순서: 요약(숫자 4개 · 목표 칸 · AI 요약) → 회의에서 볼 것(위험 · 제안 · 회의 안건) → 목표 → 한 일 → 다음 주에 할 일 → 팀원별
 * 색은 상태를 알려 줄 때만 작은 배지·점에 써요. 칸 전체를 색칠하지 않아요.
 * 데이터는 reportApi.js (서버 API) 에서 와요.
 */
export default function WeeklyReportPage() {
  const location = useLocation()
  const { teamId } = useParams()
  const user = useLoginUser()

  if (!user) {
    return (
      <main className="page">
        <section className="sheet empty-state">
          <h2>주간 리포트</h2>
          <p className="muted">로그인한 팀원만 볼 수 있어요.</p>
          <Link className="btn btn-primary" to={`/login?redirect=${encodeURIComponent(location.pathname + location.search)}`}>
            로그인
          </Link>
        </section>
      </main>
    )
  }
  // 팀을 바꾸면 처음부터 다시 (이전 팀의 목록·고른 리포트로 요청하지 않게)
  return <WeeklyReport key={teamId} teamId={teamId} />
}

function WeeklyReport({ teamId }) {
  const navigate = useNavigate()
  const [searchParams, setSearchParams] = useSearchParams()
  const [list, setList] = useState(null)
  const [listError, setListError] = useState('')
  const [report, setReport] = useState(null)
  const [error, setError] = useState('')
  const [again, setAgain] = useState(0)
  const retry = <button type="button" className="link-button" onClick={() => setAgain((n) => n + 1)}>다시 시도</button>

  useEffect(() => {
    let alive = true
    setListError('')
    fetchReports(teamId)
      .then((l) => alive && setList(l))
      .catch((e) => alive && setListError(e.message))
    return () => {
      alive = false
    }
  }, [teamId, again])

  // 고른 주: 주소에 없으면 가장 최근 리포트, 리포트가 아직 없으면 이번 주 미리 보기
  const selected = searchParams.get('week') ?? (list ? (list[0] ? String(list[0].id) : 'preview') : null)

  useEffect(() => {
    if (!selected) return
    let alive = true
    setReport(null)
    setError('')
    fetchReport(teamId, selected)
      .then((r) => {
        if (!alive) return
        setReport(r)
        setError('')
      })
      .catch((e) => alive && setError(e.message))
    return () => {
      alive = false
    }
  }, [teamId, selected, again])

  const select = (id) => setSearchParams({ week: String(id) }, { replace: true })

  usePageMenu(() => {
    const ids = (list ?? []).map((r) => String(r.id)) // 최신 주가 앞
    const at = selected === 'preview' ? -1 : ids.indexOf(selected)
    return {
      title: '주간 리포트',
      items: [
        { key: 'wr-now', label: '이번 주 미리 보기', icon: 'eye', disabled: selected === 'preview', onSelect: () => select('preview') },
        { key: 'wr-older', label: '이전 주 보기', icon: 'chevronLeft', disabled: at >= ids.length - 1, onSelect: () => select(ids[at + 1]) },
        { key: 'wr-newer', label: '다음 주 보기', icon: 'chevron', disabled: selected === 'preview', onSelect: () => select(at > 0 ? ids[at - 1] : 'preview') },
        { divider: true },
        { key: 'wr-board', label: '할 일 보드', icon: 'board', onSelect: () => navigate(`/teams/${teamId}/board`) },
        { key: 'wr-chat', label: '팀 대화', icon: 'chat', onSelect: () => navigate(`/teams/${teamId}/chat`) },
      ],
    }
  })

  return (
    <main className="wr-page">
      <header className="wr-header">
        <div>
          <h1>주간 리포트</h1>
          <p>매주 월요일 아침, 지난주 목표를 얼마나 이뤘는지와 이번 주에 할 일을 정리해서 팀 대화에도 올려요.</p>
        </div>
        <Link className="btn btn-surface btn-sm" to={`/teams/${teamId}/board`}>
          <Icon name="board" size={14} /> 할 일 보드
        </Link>
      </header>

      <div className="wr-layout">
        <nav className="wr-weeks" aria-label="주 목록">
          <button type="button" className="wr-week" aria-current={selected === 'preview' ? 'page' : undefined}
            onClick={() => select('preview')}>
            <span className="wr-week-main">
              <b>이번 주</b>
              <span>지금까지 · 저장 안 됨</span>
            </span>
            <span className="wr-badge accent">진행 중</span>
          </button>
          <span className="wr-weeks-sep" aria-hidden="true" />
          {listError ? (
            <p className="bad small wr-weeks-note" role="alert">목록을 불러오지 못했어요: {listError} {retry}</p>
          ) : !list ? (
            <p className="muted small wr-weeks-note">불러오는 중…</p>
          ) : list.length === 0 ? (
            <p className="muted small wr-weeks-note">아직 리포트가 없어요. 첫 리포트는 다음 월요일에 만들어져요.</p>
          ) : (
            list.map((r) => {
              const v = verdict(r.goal)
              return (
                <button key={r.id} type="button" className="wr-week"
                  aria-current={selected === String(r.id) ? 'page' : undefined} onClick={() => select(r.id)}>
                  <span className="wr-week-main">
                    <b>{weekLabel(r.period.start)}</b>
                    <span className="num">{rangeLabel(r.period)}</span>
                  </span>
                  <span className="wr-week-goal num" title={v.label}>
                    {r.goal.total === 0 ? '–' : `${r.goal.done}/${r.goal.total}`}
                    <i className={`wr-dot ${v.level}`} aria-hidden="true" />
                  </span>
                </button>
              )
            })
          )}
        </nav>

        <section className="wr-detail" aria-live="polite">
          {error ? (
            <p className="error-banner" role="alert">리포트를 불러오지 못했어요. {error} {retry}</p>
          ) : !selected && listError ? (
            // 목록을 못 받으면 어느 주를 보여 줄지 몰라요. 계속 "불러오는 중" 으로 두지 않아요
            <p className="error-banner" role="alert">리포트 목록을 불러오지 못했어요. {listError} {retry}</p>
          ) : !report ? (
            <p className="muted small">리포트를 불러오는 중…</p>
          ) : (
            <ReportDetail report={report} teamId={teamId} />
          )}
        </section>
      </div>
    </main>
  )
}

/**
 * 목표 달성 판정. 100% 달성, 70% 이상 거의 달성, 그 아래 미달.
 * 아직 마감 전인 목표가 있으면(미리 보기) 진행 중.
 */
function verdict(goal) {
  if (!goal || goal.total === 0) return { level: 'none', short: '목표 없음', label: '이 주에 마감인 카드가 없었어요' }
  if (goal.pending > 0) return { level: 'pending', short: '진행 중', label: '진행 중' }
  if (goal.percent === 100) return { level: 'achieved', short: '달성', label: '목표 달성' }
  if (goal.percent >= 70) return { level: 'almost', short: '거의 달성', label: '거의 달성' }
  return { level: 'missed', short: '미달', label: '목표 미달' }
}

// ── 리포트 하나 ──────────────────────────────────────────

function ReportDetail({ report, teamId }) {
  const { period, summary, goal, completed, nextWeek, members, aiComment, insights } = report.content
  const preview = report.id === 'preview'
  const v = verdict(goal)
  const goalIds = new Set(goal.items.map((g) => g.taskId))
  return (
    <>
      <section className="wr-sheet wr-summary">
        <header className="wr-summary-head">
          <div>
            <h2>
              {weekLabel(period.start)} <span className="num">{rangeLabel(period)}</span>
              {preview && <span className="wr-badge accent">미리 보기</span>}
            </h2>
            <p>
              {preview ? '이번 주 지금까지의 모습이에요. 다음 월요일에 리포트로 저장돼요.' : `${createdLabel(report.createdAt)}에 만들었어요.`}
            </p>
          </div>
        </header>

        <div className="wr-stats">
          <Stat label="목표 달성" value={goal.total === 0 ? '–' : `${goal.done}/${goal.total}`}
            badge={goal.total > 0 && { text: `${goal.percent}%`, tone: TONE[v.level] }} foot={v.label} />
          <Stat label="완료한 일" value={summary.done} foot={`새로 생긴 일 ${summary.created}개`} />
          <Stat label="밀린 일" value={summary.overdue}
            badge={summary.overdue > 0 && { text: '다음 주로', tone: 'bad' }}
            foot={summary.overdue > 0 ? '마감이 지난 카드예요' : '없어요'} />
          <Stat label="진행률" value={`${summary.progress.percent}%`}
            badge={deltaBadge(summary.progressDelta)}
            foot={summary.progressDelta == null ? `${summary.progress.total}개 중 ${summary.progress.done}개` : '지난 리포트 대비'} />
        </div>

        {goal.total > 0 && <GoalTicks goal={goal} />}

        {aiComment && (
          <div className="wr-ai">
            <Icon name="sparkles" size={15} />
            <p><b>AI 요약</b>{aiComment}</p>
          </div>
        )}
      </section>

      {insights?.length > 0 && <InsightSection insights={insights} teamId={teamId} />}
      <GoalSection goal={goal} preview={preview} teamId={teamId} />
      <CompletedSection tasks={completed} goalIds={goalIds} members={members} teamId={teamId} />
      <NextWeekSection nextWeek={nextWeek} preview={preview} teamId={teamId} />
      <MembersSection members={members} goal={goal} />
    </>
  )
}

const TONE = { achieved: 'good', almost: 'warn', missed: 'bad', pending: 'accent', none: 'neutral' }

/** 숫자 한 칸: 이름 → 큰 숫자 + 작은 배지 → 설명 (ReUI 의 KPI 띠) */
function Stat({ label, value, badge, foot }) {
  return (
    <div className="wr-stat">
      <span className="wr-stat-label">{label}</span>
      <span className="wr-stat-value">
        <span className="num">{value}</span>
        {badge && <span className={`wr-badge ${badge.tone}`}>{badge.icon}{badge.text}</span>}
      </span>
      <span className="wr-stat-foot">{foot}</span>
    </div>
  )
}

/** 지난 리포트 대비 진행률 변화 (%p) */
function deltaBadge(value) {
  if (value == null) return null
  if (value === 0) return { text: '변화 없음', tone: 'neutral' }
  const up = value > 0
  return {
    tone: up ? 'good' : 'bad',
    icon: <Icon name={up ? 'trendUp' : 'trendDown'} size={12} filled />,
    text: `${up ? '+' : '−'}${Math.abs(value)}%p`,
  }
}

/** 목표 하나 = 눈금 하나 */
function GoalTicks({ goal }) {
  const missed = goal.items.filter((g) => g.status === 'missed').length
  return (
    <div className="wr-ticks-row">
      <span className="wr-ticks" role="img" aria-label={`목표 ${goal.total}개 중 ${goal.done}개 달성`}>
        {goal.items.map((g) => <span key={g.taskId} className={g.status} />)}
      </span>
      <ul className="wr-legend">
        <li><i className="wr-dot achieved" />달성 <b className="num">{goal.done}</b></li>
        {missed > 0 && <li><i className="wr-dot missed" />못 함 <b className="num">{missed}</b></li>}
        {goal.pending > 0 && <li><i className="wr-dot pending" />마감 전 <b className="num">{goal.pending}</b></li>}
      </ul>
    </div>
  )
}

function SectionHead({ title, count, note, children }) {
  return (
    <header className="wr-sec-head">
      <h3>{title}{count != null && <span className="num">{count}</span>}</h3>
      {note && <span className="wr-sec-note">{note}</span>}
      {children}
    </header>
  )
}

const GOAL_STATUS = {
  done: { icon: 'check', text: '달성' },
  missed: { icon: 'close', text: '못 함' },
  pending: { icon: null, text: '마감 전' },
}

/** 목표: 그 주에 마감인 카드를 마감까지 끝냈는지 (타임라인) */
function GoalSection({ goal, preview, teamId }) {
  return (
    <section className="wr-sheet">
      <SectionHead title={`${preview ? '이번 주' : '이 주'} 목표`} note="그 주에 마감인 카드"
        count={goal.total > 0 ? `${goal.done}/${goal.total}` : null} />
      {goal.total === 0 ? (
        <p className="wr-empty">이 주에 마감인 카드가 없어서 목표가 없었어요.</p>
      ) : (
        <ol className="wr-timeline">
          {goal.items.map((g) => {
            const s = GOAL_STATUS[g.status]
            return (
              <li key={g.taskId} className={g.status}>
                <span className="wr-node" aria-hidden="true">
                  {s.icon && <Icon name={s.icon} size={11} filled />}
                </span>
                <Link className="wr-row" to={`/teams/${teamId}/board?task=${g.taskId}`}>
                  <span className="wr-row-body">
                    <span className="wr-row-title"><span className="wr-no">#{g.number}</span>{g.title}</span>
                    <span className="wr-row-meta">
                      <span className="num">{dayLabel(g.dueDate)}</span> 마감 · {g.assigneeName ?? '담당자 없음'}
                    </span>
                  </span>
                  <span className="wr-row-side">
                    <span className={`wr-status ${g.status}`}>{s.text}</span>
                    {g.status === 'done' && g.completedAt && <span className="num">{dayLabel(g.completedAt)} 완료</span>}
                  </span>
                </Link>
              </li>
            )
          })}
        </ol>
      )}
    </section>
  )
}

/** 한 일: 그 주에 완료한 모든 카드를 팀원별로. 목표가 아니었던 카드는 "목표 외" */
function CompletedSection({ tasks, goalIds, members, teamId }) {
  const groups = new Map()
  for (const t of tasks) {
    const key = t.assigneeId ?? 'none'
    if (!groups.has(key)) groups.set(key, { id: t.assigneeId, name: t.assigneeName ?? '담당자 없음', tasks: [] })
    groups.get(key).tasks.push(t)
  }
  // 팀원 순서대로, 그 뒤에 팀을 나간 사람, 담당자 없는 카드는 맨 뒤
  const order = members.map((m) => m.userId)
  const rank = (key) => (key === 'none' ? order.length + 1 : order.includes(key) ? order.indexOf(key) : order.length)
  const sorted = [...groups.entries()].sort((a, b) => rank(a[0]) - rank(b[0]))

  return (
    <section className="wr-sheet">
      <SectionHead title="한 일" count={tasks.length} />
      {tasks.length === 0 ? (
        <p className="wr-empty">이 주에 완료한 카드가 없어요.</p>
      ) : (
        <div className="wr-groups">
          {sorted.map(([key, g]) => (
            <div key={key} className="wr-group">
              <h4>
                <Avatar user={g.id != null ? { id: g.id, name: g.name } : null} size="sm" />
                {g.name}<span className="num">{g.tasks.length}</span>
              </h4>
              <ul className="list">
                {g.tasks.map((t) => (
                  <li key={t.taskId}>
                    <Link className="wr-done" to={`/teams/${teamId}/board?task=${t.taskId}`}>
                      <span className="wr-no">#{t.number}</span>
                      <span className="grow">{t.title}</span>
                      {!goalIds.has(t.taskId) && <span className="wr-badge outline" title="이 주에 마감이 아니었는데 끝낸 카드">목표 외</span>}
                      <span className="wr-done-date num">{shortDay(t.completedAt)}</span>
                    </Link>
                  </li>
                ))}
              </ul>
            </div>
          ))}
        </div>
      )}
    </section>
  )
}

/** 다음 주에 할 일: 넘어온 카드(이월) 먼저, 그다음 다음 주에 마감인 카드 */
function NextWeekSection({ nextWeek, preview, teamId }) {
  const carried = nextWeek.items.filter((t) => t.carriedOver)
  const due = nextWeek.items.filter((t) => !t.carriedOver)
  const when = preview ? '다음 주' : '이번 주'
  return (
    <section className="wr-sheet">
      <SectionHead title={`${when}에 할 일`} count={nextWeek.items.length} note={rangeLabel(nextWeek.period)} />
      {nextWeek.items.length === 0 ? (
        <p className="wr-empty">정해진 할 일이 없어요. 보드에서 마감을 정해 보세요.</p>
      ) : (
        <>
          {carried.length > 0 && (
            <>
              <p className="wr-sub">넘어온 일 <span className="num">{carried.length}</span> · 마감이 지났어요. 먼저 끝내요</p>
              <TaskList tasks={carried} teamId={teamId}
                badge={(t) => ({ text: `D+${t.daysOverdue}`, tone: 'bad' })}
                meta={(t) => `${dayLabel(t.dueDate)} 마감이었어요`} />
            </>
          )}
          {due.length > 0 && (
            <>
              <p className="wr-sub">{when} 마감 <span className="num">{due.length}</span></p>
              <TaskList tasks={due} teamId={teamId}
                badge={(t) => ({ text: weekdayOf(t.dueDate), tone: 'neutral' })}
                meta={(t) => `${dayLabel(t.dueDate)} 마감`} />
            </>
          )}
        </>
      )}
    </section>
  )
}

function TaskList({ tasks, teamId, badge, meta }) {
  return (
    <ul className="list wr-tasks">
      {tasks.map((t) => {
        const b = badge(t)
        return (
          <li key={t.taskId}>
            <Link className="wr-row" to={`/teams/${teamId}/board?task=${t.taskId}`}>
              <span className={`wr-badge wr-task-badge ${b.tone} num`}>{b.text}</span>
              <span className="wr-row-body">
                <span className="wr-row-title"><span className="wr-no">#{t.number}</span>{t.title}</span>
                <span className="wr-row-meta"><span className="num">{meta(t)}</span> · {t.assigneeName ?? '담당자 없음'}</span>
              </span>
              <Icon name="chevron" size={14} className="wr-row-go" />
            </Link>
          </li>
        )
      })}
    </ul>
  )
}

/** 팀원별: 목표 · 완료 · 업로드 */
function MembersSection({ members, goal }) {
  const maxDone = Math.max(1, ...members.map((m) => m.done))
  const goalOf = (userId) => {
    const mine = goal.items.filter((g) => g.assigneeId === userId)
    return { items: mine, total: mine.length, done: mine.filter((g) => g.status === 'done').length }
  }
  return (
    <section className="wr-sheet">
      <SectionHead title="팀원별" count={members.length} />
      <div className="table-wrap">
        <table className="wr-table">
          <thead>
            <tr>
              <th scope="col">팀원</th>
              <th scope="col">목표</th>
              <th scope="col">완료한 카드</th>
              <th scope="col" className="num">업로드</th>
            </tr>
          </thead>
          <tbody>
            {members.map((m) => {
              const g = goalOf(m.userId)
              return (
                <tr key={m.userId}>
                  <td>
                    <span className="wr-who"><Avatar user={{ id: m.userId, name: m.name }} size="sm" />{m.name}</span>
                  </td>
                  <td>
                    {g.total === 0 ? <span className="muted">–</span> : (
                      <span className="wr-member-goal">
                        <span className="wr-ticks sm" aria-hidden="true">
                          {g.items.map((it) => <span key={it.taskId} className={it.status} />)}
                        </span>
                        <span className="num">{g.done}/{g.total}</span>
                      </span>
                    )}
                  </td>
                  <td>
                    <span className="wr-bar-cell">
                      <span className="wr-bar" aria-hidden="true"><span style={{ width: `${(m.done / maxDone) * 100}%` }} /></span>
                      <span className="num">{m.done}</span>
                    </span>
                  </td>
                  <td className="num">{m.uploads}</td>
                </tr>
              )
            })}
          </tbody>
        </table>
      </div>
    </section>
  )
}

// ── 날짜 표시 ──────────────────────────────────────────

/**
 * 날짜(2026-11-19)는 그대로, 시각(2026-11-19T06:00Z)은 한국 시간으로 바꿔서 [년, 월, 일].
 * 시각을 글자로 잘라 쓰면 UTC 날짜가 나와서, 한국 오전 0~9시에 끝낸 카드가 전날로 보여요.
 * PC 시간대가 한국이 아니어도 서버와 같은 날짜로 보여요
 */
const ymd = (s) => {
  if (s.length <= 10) return s.split('-').map(Number)
  const p = kstParts(s)
  return [p.y, p.m, p.d]
}
const WEEKDAYS = ['일', '월', '화', '수', '목', '금', '토']
const weekdayIndex = (s) => (s.length <= 10 ? weekdayOfKey(s) : kstParts(s).wd)

/** 2026-11-16 → 11월 3주차 (그 주 월요일이 그 달의 몇 번째 주인지) */
function weekLabel(start) {
  const [, m, d] = ymd(start)
  return `${m}월 ${Math.ceil(d / 7)}주차`
}

/** 11/16 ~ 11/22 */
function rangeLabel({ start, end }) {
  const [, sm, sd] = ymd(start)
  const [, em, ed] = ymd(end)
  return `${sm}/${sd} ~ ${em}/${ed}`
}

/** 2026-11-19 → 11/19 (목) */
function dayLabel(s) {
  const [, m, d] = ymd(s)
  return `${m}/${d} (${WEEKDAYS[weekdayIndex(s)]})`
}

/** 2026-11-19 → 11/19 */
function shortDay(s) {
  const [, m, d] = ymd(s)
  return `${m}/${d}`
}

/** 2026-11-24 → 화요일 */
function weekdayOf(s) {
  return `${WEEKDAYS[weekdayIndex(s)]}요일`
}

/** 리포트를 만든 때: 11월 23일 (월) 오전 9시 */
function createdLabel(iso) {
  const [, m, d] = ymd(iso)
  const hour = kstParts(iso).h
  const ampm = hour < 12 ? '오전' : '오후'
  return `${m}월 ${d}일 (${WEEKDAYS[weekdayIndex(iso)]}) ${ampm} ${hour % 12 || 12}시`
}

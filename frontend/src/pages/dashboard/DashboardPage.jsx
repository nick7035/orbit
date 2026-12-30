import { useEffect, useRef, useState } from 'react'
import { Link, Navigate, useParams } from 'react-router-dom'
import { api } from '../../api.js'
import Icon from '../../components/Icon.jsx'
import './dashboard.css'

/**
 * 예전 대시보드 주소 (/teams/:teamId/dashboard) → 보드의 팀 현황으로 연결해요.
 */
export default function DashboardPage() {
  const { teamId } = useParams()
  return <Navigate to={`/teams/${teamId}/board#team-status`} replace />
}

/**
 * 진행률 + 마감 임박 + 내 할 일 요약 (할 일 보드 상단에서 사용)
 */
export function DashboardSummary({ teamId, reloadKey, onOpenTask, onLoaded, compact = false }) {
  const [data, setData] = useState(null)
  const [error, setError] = useState('')
  const shownTeam = useRef(teamId)

  useEffect(() => {
    let alive = true
    // 다른 팀으로 바뀌면 앞 팀 요약을 지우고 새로 받아요 (같은 팀 새로고침은 그대로 두고)
    if (shownTeam.current !== teamId) {
      shownTeam.current = teamId
      setData(null)
      setError('')
    }
    api(`/api/teams/${teamId}/dashboard`)
      .then((d) => {
        if (!alive) return
        setData(d)
        setError('')
        onLoaded?.(d)
      })
      .catch((e) => alive && setError(e.message))
    return () => {
      alive = false
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [teamId, reloadKey])

  if (!data) {
    return error ? (
      <p className="error-banner" role="alert">{error}</p>
    ) : (
      <p className="muted small">대시보드를 불러오는 중…</p>
    )
  }

  const { progress, dueSoon, myTasks } = data
  const open = { teamId, onOpenTask }

  return (
    <>
      {error && <p className="bad small" role="alert">새로 불러오지 못해서 이전 내용을 보여 줘요: {error}</p>}
      <div className={compact ? 'dash-compact' : 'dash-grid'}>
        <ProgressSection progress={progress} />
        <DueSoonSection tasks={dueSoon} {...open} />
        <MyTasksSection tasks={myTasks} {...open} />
      </div>
    </>
  )
}

function TaskLink({ task, teamId, onOpenTask, className, children }) {
  if (onOpenTask) {
    return (
      <button
        type="button"
        className={`dash-task-button ${className ?? ''}`}
        onClick={() => onOpenTask(task.id)}
      >
        {children}
      </button>
    )
  }
  return <Link className={className} to={`/teams/${teamId}/board`}>{children}</Link>
}

function ProgressSection({ progress }) {
  return (
    <section className="dash-card">
      <div className="dash-card-head">
        <h2>진행률</h2>
        <span className="muted small">완료 카드 기준</span>
      </div>

      <div className="dash-summary-bars">
        <div className="dash-kpi">
          <div className="dash-kpi-top">
            <span>팀 전체</span>
            <strong className="num">{progress.team.percent}%</strong>
          </div>
          <Bar percent={progress.team.percent} />
          <small className="muted num">
            {progress.team.total === 0 ? '카드가 없어요' : `${progress.team.total}개 중 ${progress.team.done}개 완료`}
          </small>
        </div>

        <div className="dash-kpi">
          <div className="dash-kpi-top">
            <span>나</span>
            <strong className="num is-accent">{progress.mine.percent}%</strong>
          </div>
          <Bar percent={progress.mine.percent} accent />
          <small className="muted num">
            {progress.mine.total === 0 ? '맡은 카드 없음' : `${progress.mine.total}개 중 ${progress.mine.done}개 완료`}
          </small>
        </div>
      </div>

      <h3 className="dash-sub">팀원별 현황</h3>
      {progress.members.length === 0 ? (
        <p className="muted small">팀원이 없어요.</p>
      ) : (
        <ul className="list dash-members">
          {progress.members.map((m) => (
            <li key={m.userId} className={m.me ? 'me' : undefined}>
              <span className="dash-member-name">
                {m.name}
                {m.me && <span className="dash-me">나</span>}
              </span>
              <Bar percent={m.percent} accent={m.me} />
              <span className="dash-member-count num">
                {m.total === 0 ? '없음' : `${m.done}/${m.total} · ${m.percent}%`}
              </span>
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}

function Bar({ percent, accent }) {
  return (
    <span className={`dash-bar${accent ? ' accent' : ''}`} aria-hidden="true">
      <span style={{ width: `${percent}%` }} />
    </span>
  )
}

function urgency({ daysLeft, overdue }) {
  if (daysLeft < 0 && !overdue) return { level: 'week', label: '검토 중' } // 기한 안에 내고 검토를 기다려요
  if (daysLeft < 0) return { level: 'overdue', label: `${-daysLeft}일 지남` }
  if (daysLeft === 0) return { level: 'today', label: '오늘 마감' }
  if (daysLeft <= 2) return { level: 'soon', label: `D-${daysLeft}` }
  return { level: 'week', label: `D-${daysLeft}` }
}

function formatDue(date) {
  const [y, m, d] = date.split('-').map(Number)
  return y === new Date().getFullYear() ? `${m}월 ${d}일` : `${y}년 ${m}월 ${d}일`
}

function DueSoonSection({ tasks, teamId, onOpenTask }) {
  const urgent = tasks.filter((t) => t.overdue || t.daysLeft === 0).length
  return (
    <section className="dash-card">
      <div className="dash-card-head">
        <h2>
          마감 임박
          {urgent > 0 && <span className="pill bad num">급함 {urgent}</span>}
        </h2>
        <span className="muted small">7일 이내</span>
      </div>

      {tasks.length === 0 ? (
        <p className="dash-empty-good">
          <Icon name="checkCircle" size={15} /> 급한 할 일이 없어요
        </p>
      ) : (
        <ul className="dash-due-list">
          {tasks.map((t) => {
            const u = urgency(t)
            return (
              <li key={t.id}>
                <TaskLink task={t} teamId={teamId} onOpenTask={onOpenTask} className={`dash-due-item ${u.level}`}>
                  <span className={`dash-due-badge num ${u.level}`}>{u.label}</span>
                  <span className="dash-due-body">
                    <strong>
                      <span className="mono dash-num">#{t.number}</span> {t.title}
                    </strong>
                    <span className="muted small">
                      {formatDue(t.dueDate)} · {t.assigneeName ?? '담당자 없음'} · {t.columnName}
                    </span>
                  </span>
                </TaskLink>
              </li>
            )
          })}
        </ul>
      )}
    </section>
  )
}

function MyTasksSection({ tasks, teamId, onOpenTask }) {
  return (
    <section className="dash-card">
      <div className="dash-card-head">
        <h2>
          내 할 일 <span className="muted num" style={{ fontSize: 13 }}>{tasks.length}</span>
        </h2>
      </div>
      {tasks.length === 0 ? (
        <p className="dash-empty">나에게 맡겨진 할 일이 없어요.</p>
      ) : (
        <ul className="list dash-mine">
          {tasks.map((t) => (
            <li key={t.id}>
              <TaskLink task={t} teamId={teamId} onOpenTask={onOpenTask} className="dash-mine-link">
                <span className="mono dash-num">#{t.number}</span>
                <span className="grow">{t.title}</span>
              </TaskLink>
              <span className="dash-due-badge">{t.columnName}</span>
              {t.dueDate && (
                <span className={`dash-due-badge num${t.overdue || t.daysLeft === 0 ? ' overdue' : ''}`}>
                  {t.overdue ? '지남' : formatDue(t.dueDate)}
                </span>
              )}
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}

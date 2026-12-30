import { useState } from 'react'
import { api } from '../../api.js'
import Icon from '../../components/Icon.jsx'
import Modal from '../../components/Modal.jsx'
import { formatDue } from './taskCommon.js'
import { askConfirm } from '../../components/AskDialog.jsx'
import { josa } from '../../josa.js'

/**
 * 마일스톤 관리 창 (팀장·관리자): 큰 단계 이름과 기간. 예) 자료조사 12/1~12/7 → 기획안 12/8~12/14
 * 바뀐 타임라인은 onTimeline 으로 넘겨요
 */
export function MilestoneDialog({ teamId, timeline, onTimeline, onClose }) {
  const [error, setError] = useState('')
  const base = `/api/teams/${teamId}/timeline/milestones`

  const run = async (request) => {
    setError('')
    try {
      onTimeline(await request())
      return true
    } catch (e) {
      setError(e.message)
      return false
    }
  }

  const milestones = timeline?.milestones ?? []
  const last = milestones[milestones.length - 1]
  const today = new Date()
  const todayKey = `${today.getFullYear()}-${String(today.getMonth() + 1).padStart(2, '0')}-${String(today.getDate()).padStart(2, '0')}`
  const nextStart = last ? shift(last.endDate, 1) : todayKey

  return (
    <Modal title="마일스톤 관리" onClose={onClose} wide>
      <p className="muted small tl-ms-intro">
        프로젝트를 큰 단계로 나눠 보세요. 예) 자료조사 → 기획안 → 발표자료 → 리허설.
        할 일은 상세 창의 <b>마일스톤</b> 줄에서 넣을 수 있어요.
      </p>
      <ul className="tl-ms-list">
        {milestones.map((m) => (
          <MilestoneRow
            key={`${m.id}-${m.title}-${m.startDate}-${m.endDate}`}
            milestone={m}
            onSave={(body) => run(() => api(`${base}/${m.id}`, { method: 'PATCH', body: JSON.stringify(body) }))}
            onDelete={async () => {
              if (await askConfirm({ title: '마일스톤 삭제', description: `'${m.title}' 마일스톤을 삭제할까요?\n속한 할 일은 '마일스톤 없음' 이 돼요.`, confirmText: '삭제', danger: true })) run(() => api(`${base}/${m.id}`, { method: 'DELETE' }))
            }}
          />
        ))}
        {milestones.length === 0 && <li className="muted small">아직 마일스톤이 없어요.</li>}
      </ul>
      <h3 className="tl-ms-add-title">새 마일스톤</h3>
      <MilestoneRow
        key={`new-${milestones.length}`}
        milestone={{ title: '', startDate: nextStart, endDate: shift(nextStart, 6) }}
        isNew
        onSave={(body) => run(() => api(base, { method: 'POST', body: JSON.stringify(body) }))}
      />
      {error && <p className="hint bad" role="alert">{error}</p>}
    </Modal>
  )
}

function shift(key, n) {
  const [y, m, d] = key.split('-').map(Number)
  const date = new Date(y, m - 1, d + n)
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`
}

function MilestoneRow({ milestone, isNew, onSave, onDelete }) {
  const [title, setTitle] = useState(milestone.title)
  const [startDate, setStart] = useState(milestone.startDate)
  const [endDate, setEnd] = useState(milestone.endDate)
  const [busy, setBusy] = useState(false)
  const changed = isNew ? title.trim() !== '' : title !== milestone.title || startDate !== milestone.startDate || endDate !== milestone.endDate

  const submit = async (e) => {
    e.preventDefault()
    if (!title.trim()) return
    setBusy(true)
    const ok = await onSave({ title: title.trim(), startDate, endDate })
    setBusy(false)
    if (ok && isNew) setTitle('')
  }

  return (
    <li className="tl-ms-row">
      <form onSubmit={submit} className="tl-ms-form">
        <Icon name="flag" size={14} className="tl-ms-ic" />
        <input value={title} onChange={(e) => setTitle(e.target.value)} maxLength={100}
          placeholder="마일스톤 이름" aria-label="마일스톤 이름" />
        <input type="date" value={startDate} onChange={(e) => {
          setStart(e.target.value)
          if (e.target.value > endDate) setEnd(e.target.value)
        }} aria-label="시작일" required />
        <span className="muted">~</span>
        <input type="date" value={endDate} min={startDate} onChange={(e) => setEnd(e.target.value)} aria-label="끝나는 날" required />
        <button type="submit" className={`btn btn-sm ${isNew ? 'btn-primary' : 'btn-secondary'}`} disabled={busy || !changed}>
          {isNew ? '추가' : '저장'}
        </button>
        {!isNew && (
          <button type="button" className="icon-btn" aria-label={`${milestone.title} 삭제`} title="삭제" onClick={onDelete} disabled={busy}>
            <Icon name="trash" size={14} />
          </button>
        )}
      </form>
    </li>
  )
}

/**
 * 상세 창의 타임라인 줄: 마일스톤 · 선행 작업 · 다음 작업.
 * 팀장·관리자는 바꿀 수 있고, 다른 사람은 보기만 해요
 */
export function TimelineRows({ PropRow, teamId, task, allTasks, timeline, onTimeline }) {
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  if (!timeline) return null
  const canManage = timeline.canManage
  const milestoneId = timeline.taskMilestones.find((m) => m.taskId === task.id)?.milestoneId ?? null
  const milestone = timeline.milestones.find((m) => m.id === milestoneId)
  const before = timeline.links.filter((l) => l.taskId === task.id).map((l) => allTasks.find((t) => t.id === l.dependsOnId)).filter(Boolean)
  const after = timeline.links.filter((l) => l.dependsOnId === task.id).map((l) => allTasks.find((t) => t.id === l.taskId)).filter(Boolean)
  const waiting = before.filter((t) => t.stage !== 'DONE')
  const candidates = allTasks.filter((t) => t.id !== task.id && !before.some((b) => b.id === t.id))

  const run = async (request) => {
    setBusy(true)
    setError('')
    try {
      onTimeline(await request())
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy(false)
    }
  }
  const base = `/api/teams/${teamId}/tasks/${task.id}`

  return (
    <>
      <PropRow icon="flag" label="마일스톤" htmlFor={canManage ? 'prop-milestone' : undefined}>
        {canManage && timeline.milestones.length > 0 ? (
          <select
            id="prop-milestone"
            className="tdp-ghost"
            value={milestoneId ?? ''}
            disabled={busy}
            onChange={(e) => run(() => api(`${base}/milestone`, {
              method: 'PUT',
              body: JSON.stringify({ milestoneId: e.target.value ? Number(e.target.value) : null }),
            }))}
          >
            <option value="">없음</option>
            {timeline.milestones.map((m) => (
              <option key={m.id} value={m.id}>{m.title} ({formatDue(m.startDate)} ~ {formatDue(m.endDate)})</option>
            ))}
          </select>
        ) : (
          <span className="tdp-value">
            {milestone ? `${milestone.title} · ${formatDue(milestone.startDate)} ~ ${formatDue(milestone.endDate)}` : (
              <span className="muted">없음</span>
            )}
          </span>
        )}
      </PropRow>

      <PropRow icon="link" label="선행 작업" htmlFor={canManage ? 'prop-depends' : undefined}>
        <div className="tdp-links">
          {before.map((t) => (
            <span key={t.id} className={`tb-chip${t.stage === 'DONE' ? '' : ' is-wait'}`} title={t.stage === 'DONE' ? '끝났어요' : '아직 안 끝났어요'}>
              <Icon name={t.stage === 'DONE' ? 'check' : 'clock'} size={11} />
              <span className="mono">#{t.number}</span> {t.title}
              {canManage && (
                <button type="button" className="tb-chip-x" aria-label={`#${t.number} 선행 작업 빼기`} disabled={busy}
                  onClick={() => run(() => api(`${base}/dependencies/${t.id}`, { method: 'DELETE' }))}>
                  <Icon name="close" size={10} />
                </button>
              )}
            </span>
          ))}
          {!before.length && !canManage && <span className="muted">없음</span>}
          {canManage && candidates.length > 0 && (
            <select
              id="prop-depends"
              className="tdp-ghost"
              value=""
              disabled={busy}
              onChange={(e) => e.target.value && run(() => api(`${base}/dependencies`, {
                method: 'POST',
                body: JSON.stringify({ dependsOnId: Number(e.target.value) }),
              }))}
            >
              <option value="">{before.length ? '+ 선행 작업 추가' : '+ 먼저 끝나야 할 일 고르기'}</option>
              {candidates.map((t) => <option key={t.id} value={t.id}>#{t.number} {t.title}</option>)}
            </select>
          )}
        </div>
        {waiting.length > 0 && task.stage !== 'DONE' && (
          <p className="hint tdp-wait">
            <Icon name="alert" size={12} /> 선행 작업 {josa(waiting.map((t) => `#${t.number}`).join(', '), '이', '가')} 아직 안 끝났어요
          </p>
        )}
        {error && <p className="hint bad" role="alert">{error}</p>}
      </PropRow>

      {after.length > 0 && (
        <PropRow icon="chevron" label="다음 작업">
          <span className="tdp-value tdp-after">
            {after.map((t) => <span key={t.id}><span className="mono">#{t.number}</span> {t.title}</span>)}
          </span>
        </PropRow>
      )}
    </>
  )
}

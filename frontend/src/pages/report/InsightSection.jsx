import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../../api.js'
import Icon from '../../components/Icon.jsx'
import Modal from '../../components/Modal.jsx'

const KINDS = [
  { key: 'RISK', label: '위험', icon: 'alert', tone: 'bad' },
  { key: 'SUGGEST', label: '제안', icon: 'sparkles', tone: 'accent' },
  { key: 'AGENDA', label: '회의 안건', icon: 'chat', tone: 'neutral' },
]

/**
 * 회의에서 볼 것: AI 가 짚은 위험 · 제안 · 회의 안건.
 * 사실과 숫자는 서버가 찾은 것이고 AI 는 설명만 해요. 그래서 줄마다 근거 카드나 회의로 가는 링크가 있어요.
 * 담당자 바꾸기는 사람이 눌러야 바뀌어요 (팀장·관리자만 보여요).
 */
export default function InsightSection({ insights, teamId }) {
  const [board, setBoard] = useState(null)
  const [assigning, setAssigning] = useState(null) // 담당자를 정할 카드 목록
  const needsBoard = insights.some((i) => i.action === 'ASSIGN')

  // 리포트는 만든 때의 모습이라, 지금 담당자와 내 권한은 보드에서 읽어요. 못 읽으면 버튼만 안 보여요
  useEffect(() => {
    if (!needsBoard) return undefined
    let alive = true
    api(`/api/teams/${teamId}/board`).then((b) => alive && setBoard(b)).catch(() => {})
    return () => { alive = false }
  }, [teamId, needsBoard])

  const now = new Map((board?.columns ?? []).flatMap((c) => c.tasks.map((t) => [t.id, t])))
  // 검토 중인 카드는 담당자를 바꾸면 제출한 것이 지워져서 여기서는 바꾸지 않아요 (보드에서만)
  const openCards = (cards) => cards.map((c) => now.get(c.taskId)).filter((t) => t && t.stage !== 'DONE' && t.stage !== 'REVIEW')

  return (
    <section className="wr-sheet wr-wide">
      <header className="wr-sec-head">
        <h3>회의에서 볼 것<span className="num">{insights.length}</span></h3>
        <span className="wr-sec-note">AI 가 정리했어요 · 근거를 눌러 확인해 보세요</span>
      </header>
      <ul className="wr-insights">
        {KINDS.flatMap((k) => insights.filter((i) => i.kind === k.key).map((i, n) => (
          <li key={`${k.key}-${n}`}>
            <span className={`wr-badge ${k.tone}`}><Icon name={k.icon} size={12} /> {k.label}</span>
            <div className="wr-insight-body">
              <p>{i.text}</p>
              <div className="wr-insight-refs">
                {i.cards.map((c) => (
                  <Link key={c.taskId} to={`/teams/${teamId}/board?task=${c.taskId}`}><span className="num">#{c.number}</span> {c.title}</Link>
                ))}
                {i.meetingId != null && (
                  <Link to={`/teams/${teamId}/meeting`}><Icon name="video" size={12} /> {i.meetingTitle}</Link>
                )}
              </div>
            </div>
            {i.action === 'ASSIGN' && board?.me?.canManage && openCards(i.cards).length > 0 && (
              <button type="button" className="btn btn-surface btn-sm" onClick={() => setAssigning(i.cards)}>담당자 바꾸기</button>
            )}
          </li>
        )))}
      </ul>
      {assigning && (
        <AssignDialog teamId={teamId} tasks={openCards(assigning)} members={board.members}
          onSaved={(task) => setBoard((b) => ({
            ...b, columns: b.columns.map((c) => ({ ...c, tasks: c.tasks.map((t) => (t.id === task.id ? task : t)) })),
          }))}
          onClose={() => setAssigning(null)} />
      )}
    </section>
  )
}

/** 근거 카드의 담당자를 여기서 바로 바꿔요. 고르는 즉시 카드 하나씩 저장돼요 */
function AssignDialog({ teamId, tasks, members, onSaved, onClose }) {
  const [busy, setBusy] = useState(null)
  const [error, setError] = useState('')
  const load = (userId) => tasks.filter((t) => t.assigneeId === userId).length

  const change = async (task, value) => {
    setBusy(task.id)
    setError('')
    try {
      onSaved(await api(`/api/teams/${teamId}/tasks/${task.id}/assignee`, {
        method: 'PATCH', body: JSON.stringify({ assigneeId: value ? Number(value) : null }),
      }))
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy(null)
    }
  }

  return (
    <Modal title="담당자 바꾸기" onClose={onClose} width={520}
      footer={<button type="button" className="btn btn-primary" onClick={onClose}>닫기</button>}>
      <p className="muted small" style={{ marginTop: 0 }}>고르면 바로 저장되고 새 담당자에게 알림이 가요. 담당자를 정한 카드는 진행 중으로, 담당자를 뺀 카드는 할 일로 옮겨져요.</p>
      {error && <p className="error-banner" role="alert">{error}</p>}
      <ul className="wr-assign">
        {tasks.map((t) => (
          <li key={t.id}>
            <span className="grow"><span className="wr-no">#{t.number}</span>{t.title}</span>
            <select aria-label={`${t.title} 담당자`} value={t.assigneeId ?? ''} disabled={busy != null} onChange={(e) => change(t, e.target.value)}>
              <option value="">담당자 없음</option>
              {members.map((m) => <option key={m.userId} value={m.userId}>{m.name}{load(m.userId) > 0 ? ` (${load(m.userId)}개)` : ''}</option>)}
            </select>
          </li>
        ))}
      </ul>
    </Modal>
  )
}

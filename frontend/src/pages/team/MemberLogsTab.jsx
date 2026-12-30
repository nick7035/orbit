import { useEffect, useState } from 'react'
import { api } from '../../api.js'
import { leaderText, roleLabel } from './roles.js'
import { josa } from '../../josa.js'

/** 팀원 변동 기록 (팀장·관리자): 누가 언제 누구를 내보냈는지 등 */
export default function MemberLogsTab({ teamId, travel = false }) {
  const [logs, setLogs] = useState(null)
  const [error, setError] = useState('')

  useEffect(() => {
    api(`/api/teams/${teamId}/member-logs`).then(setLogs).catch((e) => setError(e.message))
  }, [teamId])

  return (
    <section className="card">
      <h2>팀원 변동 기록</h2>
      <p className="muted small">최근 100개까지 보여 줘요.</p>
      {error && <p className="bad small">{error}</p>}
      {!logs && !error && <p className="muted">불러오는 중…</p>}
      {logs?.length === 0 && <p className="muted">아직 기록이 없어요.</p>}
      {logs?.length > 0 && (
        <ul className="list">
          {logs.map((l) => (
            <li key={l.id} className="list-row">
              <span className="muted small log-time">{formatDateTime(l.createdAt)}</span>
              <span className="grow">{describe(l, travel)}</span>
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}

function describe(l, travel) {
  const target = l.targetName || '(알 수 없음)'
  const actor = l.actorName || '(알 수 없음)'
  switch (l.action) {
    case 'JOINED':
      // 가입 신청 수락과 팀 가입 QR 이 같은 기록이에요
      return `${target}님이 팀에 들어왔어요 (${actor}님의 수락 또는 QR)`
    case 'KICKED':
      return `${actor}님이 ${target}님을 내보냈어요`
    case 'LEFT':
      return `${target}님이 팀을 나갔어요`
    case 'ROLE_CHANGED':
      return `${actor}님이 ${target}님의 역할을 ${roleLabel(l.fromRole, travel)} → ${josa(roleLabel(l.toRole, travel), '으로', '로')} 바꿨어요`
    case 'LEADER_TRANSFERRED':
      return `${actor}님이 ${target}님에게 ${leaderText('팀장을', travel)} 넘겼어요`
    default:
      return l.action
  }
}

function formatDateTime(iso) {
  return new Date(iso).toLocaleString('ko-KR', {
    month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit',
  })
}

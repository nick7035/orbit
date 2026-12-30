import { useCallback, useEffect, useRef, useState } from 'react'
import { api } from '../../api.js'
import { menuScope } from '../../components/AppContextMenu.jsx'
import { notifyTeamsChanged } from '../../components/AppShell.jsx'

/** 대기 중인 가입 신청 수락·거절 (팀장·관리자) */
export default function JoinRequestsTab({ teamId }) {
  const [requests, setRequests] = useState(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(() => new Set()) // 처리 중인 신청 번호 (여러 개를 이어서 눌러도 따로 잠가요)
  const seq = useRef(0)

  const load = useCallback(() => {
    const mine = ++seq.current // 늦게 온 앞 목록이 새 목록을 덮지 않게
    return api(`/api/teams/${teamId}/join-requests`)
      .then((list) => mine === seq.current && setRequests(list))
      .catch((e) => mine === seq.current && setError(e.message))
  }, [teamId])

  useEffect(() => { load() }, [load])

  const review = async (request, action) => {
    if (busy.has(request.id)) return
    setBusy((cur) => new Set(cur).add(request.id))
    setError('')
    try {
      await api(`/api/teams/${teamId}/join-requests/${request.id}/${action}`, { method: 'POST' })
      notifyTeamsChanged() // 받아들이면 팀 인원이 바뀌어요
    } catch (e) {
      setError(e.message)
    } finally {
      await load() // 새 목록이 올 때까지 잠가 둬서, 이미 처리한 신청을 또 누르지 않게 해요
      setBusy((cur) => { const next = new Set(cur); next.delete(request.id); return next })
    }
  }

  return (
    <section className="card">
      <h2>가입 신청</h2>
      {error && <p className="bad small">{error}</p>}
      {!requests && !error && <p className="muted">불러오는 중…</p>}
      {requests?.length === 0 && <p className="muted">대기 중인 가입 신청이 없어요.</p>}
      {requests?.length > 0 && (
        <ul className="list">
          {requests.map((r) => (
            <li key={r.id} className="list-row" ref={menuScope(() => ({
              title: `${r.userName}의 가입 신청`,
              items: [
                { key: 'jr-ok', label: '수락', icon: 'check', disabled: busy.has(r.id), onSelect: () => review(r, 'approve') },
                { key: 'jr-no', label: '거절', icon: 'close', danger: true, disabled: busy.has(r.id), onSelect: () => review(r, 'reject') },
              ],
            }))}>
              <div className="grow">
                <strong>{r.userName}</strong> <span className="muted small">{r.userEmail}</span>
                <div className="muted small">
                  {r.inviterName ? `${r.inviterName}님의 초대` : '팀 주소로 신청'} ·{' '}
                  {new Date(r.createdAt).toLocaleString('ko-KR', { month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit' })}
                </div>
              </div>
              <button type="button" className="secondary small" disabled={busy.has(r.id)} onClick={() => review(r, 'reject')}>거절</button>
              <button type="button" className="small" disabled={busy.has(r.id)} onClick={() => review(r, 'approve')}>수락</button>
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}

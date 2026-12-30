import { useCallback, useEffect, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { api } from '../../api.js'
import { notifyTeamsChanged } from '../../components/AppShell.jsx'
import Avatar from '../../components/Avatar.jsx'
import Modal from '../../components/Modal.jsx'
import { usePresence } from '../../features/presence/presence.js'
import { menuScope } from '../../components/AppContextMenu.jsx'
import { canKick, leaderText, roleLabel } from './roles.js'
import AccessNotice from '../../features/github/AccessNotice.jsx'
import { josa, particle } from '../../josa.js'

/**
 * 팀원 탭
 * - 팀장: 역할 바꾸기(관리자 ↔ 팀원), 팀장 넘기기(이름을 입력해 확인), 내보내기
 * - 관리자: 일반 팀원 내보내기
 * - 모두: 팀 나가기 (팀장은 관리자 중 한 명에게 팀장을 넘겨야 나갈 수 있어요)
 */
export default function MembersTab({ teamId, myUserId, onChanged, travel = false, personal = false }) {
  const statusOf = usePresence(teamId)
  const navigate = useNavigate()
  const [members, setMembers] = useState(null)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [busyId, setBusyId] = useState(null)
  const [dialog, setDialog] = useState(null) // { type: 'transfer' | 'kick' | 'leave', target? }

  const load = useCallback(() => {
    api(`/api/teams/${teamId}/members`).then(setMembers).catch((e) => setError(e.message))
  }, [teamId])

  useEffect(load, [load])

  const me = members?.find((m) => m.userId === myUserId)
  const isLeader = me?.role === 'LEADER'
  const closeDialog = useCallback(() => setDialog(null), [])

  const afterChange = (message) => {
    setDialog(null)
    setNotice(message)
    load()
    onChanged?.()
    notifyTeamsChanged() // 왼쪽 팀 목록(내 역할·인원)도 맞춰요
  }

  const changeRole = async (member, role) => {
    setBusyId(member.userId)
    setError('')
    setNotice('')
    try {
      await api(`/api/teams/${teamId}/members/${member.userId}/role`, {
        method: 'PATCH',
        body: JSON.stringify({ role }),
      })
      afterChange(`${member.name}님의 역할을 ${josa(roleLabel(role, travel), '으로', '로')} 바꿨어요.`)
    } catch (e) {
      setError(e.message)
    } finally {
      setBusyId(null)
    }
  }

  return (
    <>
      <section className="card">
        <h2>{travel ? '함께 가는 사람' : '팀원'} {members && <span className="muted small">{members.length}명</span>}</h2>
        <p className="muted small">
          관리자는 가입 신청을 수락하고 팀원을 내보낼 수 있어요.
        </p>
        {error && <p className="bad small">{error}</p>}
        {notice && <p className="good small" aria-live="polite">{notice}</p>}
        {!members && !error && <p className="muted">불러오는 중…</p>}
        {members && me && (
          <ul className="list">
            {members.map((m) => (
              <li key={m.userId} className="list-row wrap member-row" data-user-name={m.name} data-user-id={m.userId}
                ref={menuScope(() => ({
                  title: `${m.name} · ${roleLabel(m.role, travel)}`,
                  items: [
                    isLeader && m.role === 'MEMBER' && { key: 'mgr', label: '관리자로 바꾸기', icon: 'users', disabled: busyId === m.userId, onSelect: () => changeRole(m, 'MANAGER') },
                    isLeader && m.role === 'MANAGER' && { key: 'mem', label: '팀원으로 바꾸기', icon: 'user', disabled: busyId === m.userId, onSelect: () => changeRole(m, 'MEMBER') },
                    isLeader && m.role !== 'LEADER' && { key: 'transfer', label: leaderText('팀장 넘기기', travel), icon: 'flag', onSelect: () => setDialog({ type: 'transfer', target: m }) },
                    canKick(me, m) && { key: 'kick', label: '내보내기', icon: 'leave', danger: true, onSelect: () => setDialog({ type: 'kick', target: m }) },
                  ],
                }))}>
                <Avatar user={{ id: m.userId, name: m.name }} size="sm" status={statusOf(m.userId)} />
                <div className="grow">
                  <strong>{m.name}</strong>
                  {m.userId === myUserId && <span className="muted small"> (나)</span>}
                  <div className="muted small">
                    {new Date(m.joinedAt).toLocaleDateString('ko-KR')} 참여
                  </div>
                </div>
                <span className={`badge role-${m.role.toLowerCase()}`}>{roleLabel(m.role, travel)}</span>

                {isLeader && m.role !== 'LEADER' && (
                  <>
                    <label className="sr-only" htmlFor={`role-${m.userId}`}>{m.name} 역할</label>
                    <select
                      id={`role-${m.userId}`}
                      className="small-select"
                      value={m.role}
                      disabled={busyId === m.userId}
                      onChange={(e) => changeRole(m, e.target.value)}
                    >
                      <option value="MANAGER">관리자</option>
                      <option value="MEMBER">팀원</option>
                    </select>
                    <button type="button" className="secondary small" onClick={() => setDialog({ type: 'transfer', target: m })}>
                      {leaderText('팀장 넘기기', travel)}
                    </button>
                  </>
                )}
                {canKick(me, m) && (
                  <button type="button" className="danger small" onClick={() => setDialog({ type: 'kick', target: m })}>
                    내보내기
                  </button>
                )}
              </li>
            ))}
          </ul>
        )}
      </section>

      {/* 개인 공간은 나 혼자라 나갈 수 없어요 */}
      {me && !personal && (
        <section className="card">
          <h2>팀 나가기</h2>
          <p className="muted small">
            {isLeader
              ? leaderText('팀장은 관리자 중 한 명에게 팀장을 넘겨야 나갈 수 있어요.', travel)
              : '나가도 내가 쓴 채팅·파일은 남고, 끝나지 않은 내 할 일은 담당자 없음이 돼요.'}
          </p>
          <button type="button" className="danger" onClick={() => setDialog({ type: 'leave' })}>팀 나가기</button>
        </section>
      )}

      {dialog?.type === 'transfer' && (
        <TransferDialog teamId={teamId} travel={travel} target={dialog.target} onClose={closeDialog}
          onDone={() => afterChange(`${dialog.target.name}님에게 ${leaderText('팀장을', travel)} 넘겼어요. 이제 나는 관리자예요.`)} />
      )}
      {dialog?.type === 'kick' && (
        <KickDialog teamId={teamId} target={dialog.target} onClose={closeDialog}
          onDone={(n) => afterChange(`${dialog.target.name}님을 내보냈어요.${n ? ` 할 일 ${n}개가 담당자 없음이 됐어요.` : ''}`)} />
      )}
      {dialog?.type === 'leave' && (
        <LeaveDialog teamId={teamId} travel={travel} isLeader={isLeader} members={members} onClose={closeDialog}
          onDone={() => { notifyTeamsChanged(); navigate('/teams', { replace: true }) }} />
      )}
    </>
  )
}

/** 팀장 넘기기: 넘겨받을 사람 이름을 그대로 입력해야 넘어가요 */
function TransferDialog({ teamId, travel, target, onClose, onDone }) {
  const [name, setName] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const matched = name.trim() === target.name

  const submit = async (e) => {
    e.preventDefault()
    setBusy(true)
    setError('')
    try {
      await api(`/api/teams/${teamId}/leader`, {
        method: 'POST',
        body: JSON.stringify({ newLeaderUserId: target.userId, confirmName: name.trim() }),
      })
      onDone()
    } catch (e) {
      setError(e.message)
      setBusy(false)
    }
  }

  return (
    <Modal title={leaderText('팀장 넘기기', travel)} onClose={onClose}>
      <form onSubmit={submit}>
        <p><strong>{target.name}</strong>님에게 {leaderText('팀장을', travel)} 넘길까요?</p>
        <p className="muted small">{leaderText('넘기면 나는 관리자가 되고, 다시 팀장이 되려면 새 팀장이 넘겨줘야 해요.', travel)}</p>
        <label className="field">
          <span>확인을 위해 <strong>{target.name}</strong>{particle(target.name, '을', '를')} 그대로 입력해 주세요</span>
          <input value={name} onChange={(e) => setName(e.target.value)} autoComplete="off" />
        </label>
        {error && <p className="bad small">{error}</p>}
        <div className="row end">
          <button type="button" className="secondary" onClick={onClose}>취소</button>
          <button type="submit" disabled={!matched || busy}>{busy ? '넘기는 중…' : leaderText('팀장 넘기기', travel)}</button>
        </div>
      </form>
    </Modal>
  )
}

function KickDialog({ teamId, target, onClose, onDone }) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  const submit = async () => {
    setBusy(true)
    setError('')
    try {
      const result = await api(`/api/teams/${teamId}/members/${target.userId}`, { method: 'DELETE' })
      onDone(result?.unassignedTaskCount ?? 0)
    } catch (e) {
      setError(e.message)
      setBusy(false)
    }
  }

  return (
    <Modal title="팀원 내보내기" onClose={onClose}>
      <p><strong>{target.name}</strong>님을 팀에서 내보낼까요?</p>
      <p className="muted small">
        채팅·파일은 그대로 남고, 끝나지 않은 할 일은 담당자 없음이 돼서 다시 나눌 수 있어요.
        다시 들어오려면 팀 주소로 가입 신청을 하고 수락을 받아야 해요.
      </p>
      <AccessNotice teamId={teamId} />
      {error && <p className="bad small">{error}</p>}
      <div className="row end">
        <button type="button" className="secondary" onClick={onClose}>취소</button>
        <button type="button" className="danger-solid" onClick={submit} disabled={busy}>{busy ? '내보내는 중…' : '내보내기'}</button>
      </div>
    </Modal>
  )
}

/** 팀 나가기. 팀장이면 관리자 중 한 명을 고르고 이름을 입력해 확인해요 */
function LeaveDialog({ teamId, travel, isLeader, members, onClose, onDone }) {
  const managers = (members || []).filter((m) => m.role === 'MANAGER')
  const [nextId, setNextId] = useState(managers[0]?.userId ?? '')
  const [name, setName] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const next = managers.find((m) => m.userId === Number(nextId))
  const ready = !isLeader || (next && name.trim() === next.name)

  const submit = async (e) => {
    e.preventDefault()
    setBusy(true)
    setError('')
    try {
      await api(`/api/teams/${teamId}/leave`, {
        method: 'POST',
        body: JSON.stringify(isLeader ? { newLeaderUserId: next.userId, confirmName: name.trim() } : {}),
      })
      onDone()
    } catch (e) {
      setError(e.message)
      setBusy(false)
    }
  }

  if (isLeader && managers.length === 0) {
    return (
      <Modal title="팀 나가기" onClose={onClose}>
        <p>{leaderText('팀장을 넘길 관리자가 없어요.', travel)}</p>
        <p className="muted small">위 팀원 목록에서 한 명을 관리자로 바꾼 뒤 다시 시도해 주세요.</p>
        <div className="row end"><button type="button" onClick={onClose}>확인</button></div>
      </Modal>
    )
  }

  return (
    <Modal title="팀 나가기" onClose={onClose}>
      <form onSubmit={submit}>
        {isLeader ? (
          <>
            <p>{leaderText('나가기 전에 팀장을 넘겨받을 관리자를 골라 주세요.', travel)}</p>
            <label className="field">
              <span>{leaderText('새 팀장', travel)}</span>
              <select value={nextId} onChange={(e) => { setNextId(e.target.value); setName('') }}>
                {managers.map((m) => <option key={m.userId} value={m.userId}>{m.name}</option>)}
              </select>
            </label>
            <label className="field">
              <span>확인을 위해 <strong>{next?.name}</strong>{particle(next?.name, '을', '를')} 그대로 입력해 주세요</span>
              <input value={name} onChange={(e) => setName(e.target.value)} autoComplete="off" />
            </label>
          </>
        ) : (
          <p>정말 이 팀에서 나갈까요?</p>
        )}
        <p className="muted small">내가 쓴 채팅·파일은 남고, 끝나지 않은 내 할 일은 담당자 없음이 돼요. 다시 들어오려면 팀 주소로 가입 신청을 해야 해요.</p>
        <AccessNotice teamId={teamId} leaving />
        {error && <p className="bad small">{error}</p>}
        <div className="row end">
          <button type="button" className="secondary" onClick={onClose}>취소</button>
          <button type="submit" className="danger-solid" disabled={!ready || busy}>{busy ? '나가는 중…' : '팀 나가기'}</button>
        </div>
      </form>
    </Modal>
  )
}

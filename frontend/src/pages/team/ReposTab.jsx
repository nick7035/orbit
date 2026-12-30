import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { api } from '../../api.js'
import Icon from '../../components/Icon.jsx'
import { useAsk } from '../../components/AskDialog.jsx'
import { menuScope } from '../../components/AppContextMenu.jsx'

const STATE_LABEL = {
  OK: '올릴 수 있음',
  INVITED: '초대 보냄',
  NONE: '협업자 아님',
  NOT_CONNECTED: 'GitHub 미연결',
  NEED_INVITER: '초대할 계정 없음',
  FAILED: '실패',
}

/**
 * 팀 설정 → GitHub 저장소 탭.
 * 저장소 연결·끊기는 팀장·관리자만, 협업자 상태는 모두 볼 수 있어요.
 */
export default function ReposTab({ teamId, canManage, myUserId }) {
  const [repos, setRepos] = useState(null)
  const [account, setAccount] = useState(null)
  const [mine, setMine] = useState([])
  const [input, setInput] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [loadFailed, setLoadFailed] = useState(false)
  const [offBusy, setOffBusy] = useState(false) // 연결 끊는 중 (겹쳐 누르지 않게)
  const dialog = useAsk()

  const load = useCallback(() => {
    api(`/api/teams/${teamId}/repos`)
      .then((list) => { setRepos(list); setLoadFailed(false) })
      .catch((e) => { setLoadFailed(true); setError(e.message) }) // 못 불러와도 "불러오는 중…" 에 멈추지 않게
  }, [teamId])
  useEffect(load, [load])
  useEffect(() => {
    api('/api/github/account').then((a) => {
      setAccount(a)
      if (a.connected && canManage) api('/api/github/repos').then(setMine).catch(() => {})
    }).catch(() => {})
  }, [canManage])

  const connect = async (e) => {
    e.preventDefault()
    setBusy(true)
    setError('')
    try {
      await api(`/api/teams/${teamId}/repos`, { method: 'POST', body: JSON.stringify({ repo: input }) })
      setInput('')
      load()
    } catch (err) {
      setError(err.message)
    } finally {
      setBusy(false)
    }
  }

  const disconnect = async (r) => {
    if (offBusy) return
    const ok = await dialog.confirm({
      title: `${r.fullName} 연결을 끊을까요?`,
      description: '이 저장소의 실시간 코딩 파일(커밋 안 한 변경 포함)도 지워져요. GitHub에는 그대로 있고, 팀원의 GitHub 올리기 권한도 남아요. 권한은 GitHub 저장소 설정(Collaborators)에서 직접 빼 주세요.',
      confirmText: '연결 끊기',
      danger: true,
    })
    if (!ok) return
    setOffBusy(true)
    setError('')
    try {
      await api(`/api/teams/${teamId}/repos/${r.id}`, { method: 'DELETE' })
      load()
    } catch (err) {
      setError(err.message)
    } finally {
      setOffBusy(false)
    }
  }

  return (
    <section className="card">
      <h2>GitHub 저장소</h2>
      <p className="muted small">
        <Link to={`/teams/${teamId}/code`}>실시간 코딩</Link>에서 불러오고 커밋할 수 있어요.
      </p>
      {error && <p className="bad small" role="alert">{error}</p>}
      {account && !account.connected && (
        <p className="muted small">내 GitHub 계정이 아직 연결되지 않았어요. <Link to="/me">내 정보</Link>에서 연결해 주세요.</p>
      )}

      {canManage && account?.connected && (
        <form className="row wrap" onSubmit={connect} style={{ marginTop: 12 }}>
          <label className="field grow">
            저장소 (소유자/이름 또는 GitHub 주소)
            <input list="my-repos" value={input} onChange={(e) => setInput(e.target.value)} placeholder="저장소 (owner/repo)" />
            <datalist id="my-repos">
              {mine.filter((r) => r.push).map((r) => <option key={r.fullName} value={r.fullName} />)}
            </datalist>
          </label>
          <button type="submit" disabled={!input.trim() || busy}>{busy ? '연결 중…' : '연결'}</button>
        </form>
      )}

      {repos === null ? (
        loadFailed
          ? <button type="button" className="secondary small" onClick={() => { setError(''); load() }}>새로고침</button>
          : <p className="muted">불러오는 중…</p>
      ) : repos.length === 0 ? (
        <p className="muted" style={{ marginTop: 16 }}>아직 연결한 저장소가 없어요.</p>
      ) : (
        <ul className="list" style={{ marginTop: 16 }}>
          {repos.map((r) => (
            <RepoRow key={r.id} teamId={teamId} repo={r} canManage={canManage} myUserId={myUserId} disconnecting={offBusy}
              onDisconnect={() => disconnect(r)} onChanged={load} />
          ))}
        </ul>
      )}
      {dialog.node}
    </section>
  )
}

function RepoRow({ teamId, repo, canManage, myUserId, disconnecting, onDisconnect, onChanged }) {
  const navigate = useNavigate()
  const [open, setOpen] = useState(false)
  const [members, setMembers] = useState(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [loadFailed, setLoadFailed] = useState(false)

  const loadSeq = useRef(0) // 늦게 온 옛 상태가 방금 맞춘 결과를 덮지 않게
  const load = useCallback(() => {
    const mine = ++loadSeq.current
    const fresh = () => mine === loadSeq.current
    setError('')
    api(`/api/teams/${teamId}/repos/${repo.id}/collaborators`)
      .then((list) => { if (fresh()) { setMembers(list); setLoadFailed(false) } })
      .catch((e) => { if (fresh()) { setLoadFailed(true); setError(e.message) } })
  }, [teamId, repo.id])
  useEffect(() => { if (open) load() }, [open, load])

  const sync = async (target) => {
    setBusy(true)
    setError('')
    try {
      const q = target ? `?target=${target}` : ''
      // 맞춘 결과(실패 사유 포함)를 그대로 써요. 다시 불러오면 방금 실패한 사유가 사라져요
      const res = await api(`/api/teams/${teamId}/repos/${repo.id}/collaborators/sync${q}`, { method: 'POST' })
      const got = Array.isArray(res) ? res : []
      loadSeq.current++
      setMembers((prev) => {
        if (!prev) return got
        const byId = new Map(got.map((m) => [m.userId, m]))
        return prev.map((m) => byId.get(m.userId) ?? m)
      })
      const failed = got.filter((m) => m.state === 'FAILED' || m.state === 'NEED_INVITER')
      if (failed.length) setError(failed.map((m) => `${m.name}: ${m.message || STATE_LABEL[m.state] || m.state}`).join(' · '))
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <li className="list-row wrap" ref={menuScope(() => ({
      title: repo.fullName,
      items: [
        { key: 'rp-code', label: '실시간 코딩에서 열기', icon: 'code', onSelect: () => navigate(`/teams/${teamId}/code?repo=${repo.id}`) },
        { key: 'rp-members', label: open ? '협업자 접기' : '협업자 보기', icon: 'users', onSelect: () => setOpen((v) => !v) },
        canManage && { key: 'rp-sync', label: '협업자 모두 다시 맞추기', icon: 'refresh', disabled: busy, onSelect: () => { setOpen(true); sync(null) } },
        { divider: true },
        canManage && { key: 'rp-off', label: '연결 끊기', icon: 'leave', danger: true, onSelect: onDisconnect },
      ],
    }))}>
      <div className="grow">
        <a href={repo.url} target="_blank" rel="noreferrer"><b>{repo.fullName}</b></a>
        <div className="muted small">
          기본 브랜치 {repo.defaultBranch}
          {repo.syncedAt ? ` · 마지막 동기화 ${new Date(repo.syncedAt).toLocaleString('ko-KR')}` : ' · 아직 불러오지 않음'}
        </div>
        <ProtectedBranches teamId={teamId} repo={repo} canManage={canManage} onSaved={onChanged} />
      </div>
      <button type="button" className="secondary small" onClick={() => setOpen((v) => !v)} aria-expanded={open}>
        협업자 {open ? '접기' : '보기'}
      </button>
      {canManage && <button type="button" className="danger small" disabled={disconnecting} onClick={onDisconnect}>연결 끊기</button>}
      {open && (
        <div style={{ width: '100%' }}>
          {error && <p className="bad small">{error}</p>}
          {!members ? (
            loadFailed
              ? <button type="button" className="secondary small" onClick={load}>다시 확인하기</button>
              : <p className="muted small">확인하는 중…</p>
          ) : (
            <div className="table-wrap">
              <table className="table">
                <thead><tr><th>팀원</th><th>GitHub</th><th>상태</th><th /></tr></thead>
                <tbody>
                  {members.map((m) => (
                    <tr key={m.userId}>
                      <td>{m.name}</td>
                      <td>{m.login ? '@' + m.login : '-'}</td>
                      <td title={m.message}>
                        <span className={`badge ${m.state === 'OK' ? 'active' : m.state === 'FAILED' ? 'expired' : ''}`}>{STATE_LABEL[m.state] || m.state}</span>
                      </td>
                      <td>
                        {m.state !== 'OK' && m.state !== 'NOT_CONNECTED' && (canManage || m.userId === myUserId) && (
                          <button type="button" className="secondary small" disabled={busy} onClick={() => sync(m.userId)}>다시 초대</button>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          {canManage && members && <button type="button" className="secondary small" disabled={busy} onClick={() => sync(null)} style={{ marginTop: 8 }}>모두 다시 맞추기</button>}
          <p className="muted small">GitHub 을 연결한 팀원은 저장소를 연결한 사람 계정으로 초대하고 바로 수락해요. 조직 저장소는 조직 설정에 따라 GitHub 에서 직접 초대해야 할 수 있어요.</p>
        </div>
      )}
    </li>
  )
}

/** 보호 브랜치: Orbit 에서 편집·커밋 못 하고 PR 로만 합쳐요 (팀장·관리자가 바꿔요) */
function ProtectedBranches({ teamId, repo, canManage, onSaved }) {
  const [editing, setEditing] = useState(false)
  const [value, setValue] = useState(repo.protectedBranches.join(', '))
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)
  const save = async (e) => {
    e.preventDefault()
    if (saving) return
    setSaving(true)
    setError('')
    try {
      await api(`/api/teams/${teamId}/repos/${repo.id}/protected`, {
        method: 'PUT',
        body: JSON.stringify({ branches: value.split(',').map((x) => x.trim()).filter(Boolean) }),
      })
      setEditing(false)
      onSaved?.()
    } catch (err) {
      setError(err.message)
    } finally {
      setSaving(false)
    }
  }
  if (editing) {
    return (
      <form className="row wrap" onSubmit={save} style={{ marginTop: 6 }}>
        <label className="field grow">
          보호 브랜치 (쉼표로 구분, 비우면 보호 안 함)
          <input value={value} onChange={(e) => setValue(e.target.value)} placeholder="main, develop" />
        </label>
        <button type="submit" className="small" disabled={saving}>{saving ? '저장 중…' : '저장'}</button>
        <button type="button" className="secondary small" onClick={() => { setEditing(false); setError('') }}>취소</button>
        {error && <p className="bad small" style={{ width: '100%' }}>{error}</p>}
      </form>
    )
  }
  return (
    <div className="muted small" style={{ marginTop: 4 }}>
      <Icon name="lock" size={13} className="icon-inline" />보호 브랜치: {repo.protectedBranches.length ? repo.protectedBranches.join(', ') : '없음'}
      <span> · 실시간 코딩에서 직접 편집·커밋하지 못하고 PR로만 합쳐요</span>
      {canManage && <button type="button" className="secondary small" style={{ marginLeft: 8 }} onClick={() => { setValue(repo.protectedBranches.join(', ')); setEditing(true) }}>바꾸기</button>}
    </div>
  )
}

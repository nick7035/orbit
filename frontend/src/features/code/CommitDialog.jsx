import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../../api.js'
import Modal from '../../components/Modal.jsx'
import { STATUS_LABEL } from './FileTree.jsx'
import Icon from '../../components/Icon.jsx'
import { useWorkspace } from '../../components/AppShell.jsx'

/**
 * 커밋 창: 바뀐 파일 고르기 + 메시지 → 내 GitHub 계정으로 커밋.
 * 같이 고친 팀원은 Co-authored-by 로 들어가요. "완료 #3" 은 할 일 #3 을 완료 칸으로 옮겨요.
 */
export default function CommitDialog({ teamId, repo, branch, beforeCommit, onPull, onClose, onDone, onCreatePr }) {
  const { teams } = useWorkspace()
  const personal = teams?.find((t) => String(t.id) === String(teamId))?.personal
  const [info, setInfo] = useState(null)
  const [picked, setPicked] = useState(() => new Set())
  const [message, setMessage] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [result, setResult] = useState(null)
  const [drafting, setDrafting] = useState(false)

  // AI 가 바뀐 줄을 보고 메시지 초안을 써요 (그대로 커밋되지 않아요, 고쳐서 쓰세요)
  const draftWithAi = async () => {
    setDrafting(true)
    setError('')
    try {
      await beforeCommit?.()
      const r = await api(`/api/teams/${teamId}/repos/${repo.id}/ai/commit-message`, {
        method: 'POST', body: JSON.stringify({ branch, docIds: [...picked] }),
      })
      setMessage(r.message)
    } catch (err) {
      setError(err.message)
    } finally {
      setDrafting(false)
    }
  }

  /** keep: 목록을 다시 받아도 내가 뺀 파일은 뺀 채로 둬요 */
  const load = async (keep = false) => {
    setError('')
    // 바뀐 파일 목록을 받기 전에 열어 둔 파일부터 저장해요 (방금 친 내용·충돌 표시 정리가 목록에 반영되게)
    let saveError = ''
    try {
      await beforeCommit?.()
    } catch (e) {
      saveError = e.message
    }
    try {
      const d = await api(`/api/teams/${teamId}/repos/${repo.id}/changes?branch=${encodeURIComponent(branch)}`)
      setInfo(d)
      const seen = new Set(keep ? info?.changes.map((c) => c.id) : [])
      setPicked((s) => new Set(d.changes.filter((c) => !c.conflict && (!seen.has(c.id) || s.has(c.id))).map((c) => c.id)))
      if (saveError) setError(saveError)
    } catch (e) {
      setError(e.message)
    }
  }
  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(() => { load() }, [teamId, repo.id, branch])

  const toggle = (id) => setPicked((s) => {
    const n = new Set(s)
    if (n.has(id)) n.delete(id)
    else n.add(id)
    return n
  })

  const submit = async (e) => {
    e.preventDefault()
    setBusy(true)
    setError('')
    try {
      await beforeCommit?.() // 열어 둔 파일을 먼저 저장해요
      const r = await api(`/api/teams/${teamId}/repos/${repo.id}/commit`, {
        method: 'POST', body: JSON.stringify({
          branch, message, docIds: [...picked],
          // 고른 뒤에 팀원이 지우거나 이름을 바꿨으면 서버가 멈추고 알려 줘요
          picked: info.changes.filter((c) => picked.has(c.id)).map(({ id, path, status }) => ({ id, path, status })),
        }),
      })
      setResult(r)
      onDone?.(r)
    } catch (err) {
      if (err.code === 'GITHUB_AHEAD' || err.code === 'CODE_CHANGES_MOVED') await load(true)
      setError(err.message)
    } finally {
      setBusy(false)
    }
  }

  if (result) {
    return (
      <Modal title="커밋했어요" onClose={onClose} footer={(
        <>
          <button type="button" className="btn" onClick={onClose}>닫기</button>
          {onCreatePr && <button type="button" className="btn btn-primary" onClick={onCreatePr}>PR 만들기</button>}
        </>
      )}>
        <p>파일 {result.files}개를 <b>{repo.fullName}</b> 의 <b>{branch}</b> 에 올렸어요.</p>
        <p><a href={result.url} target="_blank" rel="noreferrer">GitHub 에서 커밋 보기 ({result.sha.slice(0, 7)})</a></p>
        {result.coAuthors.length > 0 && <p className="muted">공동 작성자: {result.coAuthors.join(', ')}</p>}
        {result.closedTasks.length > 0 && <p className="good">{personal ? '완료한 할 일' : '검토 요청한 할 일'}: {result.closedTasks.map((n) => '#' + n).join(', ')}</p>}
        {result.linkedTasks.length > 0 && <p className="muted">연결한 할 일: {result.linkedTasks.map((n) => '#' + n).join(', ')}</p>}
        {onCreatePr && <p className="muted small">작업이 끝났으면 PR 을 만들어 팀장·관리자에게 합쳐 달라고 해요.</p>}
      </Modal>
    )
  }

  const changes = info?.changes || []
  const canSubmit = info && info.connected && info.canPush && !info.behind && !info.protectedBranch && picked.size > 0 && message.trim() && !busy

  return (
    <Modal title={`커밋 — ${repo.fullName} (${branch})`} onClose={onClose} wide
      footer={(
        <>
          <button type="button" className="btn" onClick={onClose}>취소</button>
          <button type="submit" form="commit-form" className="btn btn-primary" disabled={!canSubmit}>
            {busy ? '올리는 중…' : `${picked.size}개 파일 커밋`}
          </button>
        </>
      )}>
      {!info && !error && <p className="muted">변경 목록을 불러오는 중…</p>}
      {error && <p className="error-banner" role="alert">{error}</p>}
      {info && !info.connected && (
        <p className="error-banner">커밋하려면 먼저 <Link to="/me">내 정보</Link>에서 GitHub 계정을 연결해 주세요.</p>
      )}
      {info && info.connected && !info.canPush && (
        <p className="error-banner">내 GitHub 계정에 이 저장소 올리기(push) 권한이 없어요. 팀 설정 → GitHub 저장소에서 협업자 초대를 확인해 주세요.</p>
      )}
      {info?.protectedBranch && (
        <p className="error-banner">보호 브랜치라 여기서 바로 커밋할 수 없어요. 다른 브랜치에서 커밋한 뒤 PR 로 합쳐 주세요.</p>
      )}
      {info?.behind && (
        <div className="error-banner row" style={{ justifyContent: 'space-between' }}>
          <span>GitHub 에 새 커밋이 있어요. 먼저 불러온 뒤 커밋해 주세요.</span>
          <button type="button" className="btn" onClick={async () => { await onPull(); load() }}>불러오기</button>
        </div>
      )}
      {info && changes.length === 0 && <p className="muted">커밋할 변경이 없어요.</p>}
      {changes.length > 0 && (
        <form id="commit-form" onSubmit={submit} className="commit-form">
          <ul className="commit-list">
            {changes.map((c) => (
              <li key={c.id}>
                <label className="commit-row">
                  <input type="checkbox" checked={picked.has(c.id)} disabled={c.conflict} onChange={() => toggle(c.id)} />
                  <span className={`tree-badge st-${c.status}`} title={STATUS_LABEL[c.status]}>{c.status}</span>
                  <span className="commit-path">{c.path}</span>
                  {c.conflict && <span className="bad small">충돌 표시를 정리해야 해요</span>}
                  {c.editing && <span className="muted small">편집 중 (저장된 내용으로 올려요)</span>}
                  {c.authors.length > 0 && <span className="muted small commit-authors">{c.authors.map((a) => a.name).join(', ')}</span>}
                </label>
              </li>
            ))}
          </ul>
          <div className="row between">
            <b className="small">커밋 메시지</b>
            <button type="button" className="btn btn-ghost btn-sm ai-btn" onClick={draftWithAi} disabled={drafting || picked.size === 0}>
              {drafting ? 'AI가 작성하는 중…' : 'AI 초안'}
            </button>
          </div>
          <label className="field">
            <span className="sr-only">커밋 메시지</span>
            <textarea className="textarea" rows={3} value={message} maxLength={2000} required
              onChange={(e) => setMessage(e.target.value)} placeholder="커밋 메시지" />
          </label>
          <p className="muted small">"완료 #3", "fix #3" 처럼 쓰면 할 일 #3 을 완료 칸으로 옮겨요. 같이 고친 팀원은 공동 작성자로 들어가요.
            <Icon name="sparkles" size={14} className="icon-inline" />AI 초안은 바뀐 줄을 AI 서버로 보내 만들어요 (비밀 값은 가려서 보내요). 꼭 읽어 보고 고쳐 주세요.</p>
        </form>
      )}
    </Modal>
  )
}

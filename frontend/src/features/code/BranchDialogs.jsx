import { useEffect, useRef, useState } from 'react'
import { api } from '../../api.js'
import Modal from '../../components/Modal.jsx'
import Icon from '../../components/Icon.jsx'

const PREFIXES = [
  { value: 'feature/', label: 'feature/ — 새 기능' },
  { value: 'fix/', label: 'fix/ — 버그 수정' },
  { value: 'chore/', label: 'chore/ — 설정·문서' },
]

/** 브랜치 목록이 없으면 고를 것이 없어서 빈 창 대신 다시 받게 해요 */
function NoBranches({ onReload }) {
  return (
    <div className="row between" role="status">
      <span className="muted">브랜치 목록을 아직 받지 못했어요.</span>
      <button type="button" className="btn btn-sm" onClick={onReload}>다시 불러오기</button>
    </div>
  )
}

/** 새 브랜치: develop(없으면 기본 브랜치)에서 따서 GitHub 에도 만들고 바로 불러와요 */
export function NewBranchDialog({ teamId, repo, branches, onReload, onClose, onCreated }) {
  const [prefix, setPrefix] = useState('feature/')
  const [name, setName] = useState('')
  const [chosen, setFrom] = useState(null) // 안 골랐으면 추천 브랜치 (목록이 창보다 늦게 와도 맞게)
  const from = chosen ?? (branches?.prBase || repo.defaultBranch)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const full = prefix + name.trim().toLowerCase().replace(/\s+/g, '-')

  const submit = async (e) => {
    e.preventDefault()
    setBusy(true)
    setError('')
    try {
      const r = await api(`/api/teams/${teamId}/repos/${repo.id}/branches`, {
        method: 'POST', body: JSON.stringify({ name: full, from }),
      })
      onCreated(r)
    } catch (err) {
      setError(err.message)
      setBusy(false)
    }
  }

  return (
    <Modal title="새 브랜치" onClose={onClose}
      footer={(
        <>
          <button type="button" className="btn" onClick={onClose}>취소</button>
          <button type="submit" form="new-branch" className="btn btn-primary" disabled={!branches || !name.trim() || busy}>
            {busy ? '만들고 불러오는 중…' : '만들기'}
          </button>
        </>
      )}>
      {!branches ? <NoBranches onReload={onReload} /> : <form id="new-branch" onSubmit={submit} className="commit-form">
        <div className="row" style={{ gap: 8, alignItems: 'flex-end', flexWrap: 'wrap' }}>
          <label className="field" style={{ flex: '0 0 190px' }}>
            <span>종류</span>
            <select className="select" value={prefix} onChange={(e) => setPrefix(e.target.value)}>
              {PREFIXES.map((p) => <option key={p.value} value={p.value}>{p.label}</option>)}
            </select>
          </label>
          <label className="field" style={{ flex: '1 1 200px' }}>
            <span>이름 (영어 소문자·숫자·-)</span>
            <input className="input" value={name} onChange={(e) => setName(e.target.value)} placeholder="브랜치 이름" maxLength={80} />
          </label>
        </div>
        <label className="field">
          <span>어디서 딸까요</span>
          <select className="select" value={from} onChange={(e) => setFrom(e.target.value)}>
            {branches.branches.map((b) => (
              <option key={b.name} value={b.name}>{b.name}{b.name === branches.prBase ? ' (추천)' : ''}</option>
            ))}
          </select>
        </label>
        <p className="muted small">
          만들 브랜치: <code>{full}</code> — GitHub 에도 바로 만들어지고, 지금 GitHub 내용으로 작업 공간을 만들어요.
          다 만들면 PR 로 <b>{branches.prBase || repo.defaultBranch}</b> 에 합쳐요.
        </p>
        {error && <p className="bad small" role="alert">{error}</p>}
      </form>}
    </Modal>
  )
}

/**
 * PR: 목록 · 만들기 · 보기(바뀐 파일) · 합치기.
 * @param startCreate true 면 "PR 만들기" 화면부터 (head = 지금 브랜치)
 */
export function PullsDialog({ teamId, repo, branches, currentBranch, startCreate, onReload, onClose, onMerged }) {
  const [view, setView] = useState(startCreate ? 'create' : 'list') // list | create | detail
  const [state, setState] = useState('open')
  const [list, setList] = useState(null)
  const [detail, setDetail] = useState(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [merged, setMerged] = useState(null)

  const seq = useRef(0) // 빠르게 바꿀 때 늦게 온 응답은 버려요
  const load = () => {
    const mine = ++seq.current
    setError('')
    setList(null)
    api(`/api/teams/${teamId}/repos/${repo.id}/pulls?state=${state}`)
      .then((d) => { if (mine === seq.current) setList(d) })
      .catch((e) => { if (mine === seq.current) setError(e.message) })
  }
  useEffect(() => { if (view === 'list') load() }, [view, state]) // eslint-disable-line react-hooks/exhaustive-deps

  const open = async (number) => {
    const mine = ++seq.current
    setError('')
    setDetail(null)
    setMerged(null)
    setView('detail')
    try {
      const d = await api(`/api/teams/${teamId}/repos/${repo.id}/pulls/${number}`)
      if (mine === seq.current) setDetail(d)
    } catch (e) {
      if (mine === seq.current) setError(e.message)
    }
  }

  const merge = async () => {
    setBusy(true)
    setError('')
    try {
      const r = await api(`/api/teams/${teamId}/repos/${repo.id}/pulls/${detail.pull.number}/merge`, {
        method: 'POST', body: JSON.stringify({ deleteBranch: true, headSha: detail.headSha }),
      })
      setMerged(r)
      onMerged?.(r)
    } catch (e) {
      if (e.code === 'PR_CHANGED') await open(detail.pull.number) // 새 커밋까지 다시 보고 정하게
      setError(e.message)
    } finally {
      setBusy(false)
    }
  }

  let title = 'PR (합치기 요청)'
  let body
  let footer = <button type="button" className="btn" onClick={onClose}>닫기</button>

  if (view === 'create') {
    title = 'PR 만들기'
    body = !branches ? <NoBranches onReload={onReload} /> : (
      <CreatePull teamId={teamId} repo={repo} branches={branches} head={currentBranch} onError={setError}
        onCreated={(p) => open(p.number)} onCancel={() => (startCreate ? onClose() : setView('list'))} />
    )
    if (branches) footer = null
  } else if (view === 'detail') {
    title = detail ? `#${detail.pull.number} ${detail.pull.title}` : 'PR'
    body = !detail ? (!error && <p className="muted">불러오는 중…</p>) : merged ? (
      <div>
        <p className="good"><b>{merged.base}</b> 에 합쳤어요.</p>
        {merged.branchDeleted && <p className="muted small">합친 브랜치 <code>{detail.pull.head}</code> 는 삭제했어요 (GitHub · Orbit 둘 다).</p>}
        {merged.branchNote && <p className="small">{merged.branchNote}</p>}
        {merged.basePull && <p className="muted small">{merged.base} 작업 공간도 최신으로 불러왔어요.</p>}
      </div>
    ) : (
      <PullDetail detail={detail} teamId={teamId} repo={repo} />
    )
    footer = (
      <>
        <button type="button" className="btn" onClick={() => { setMerged(null); setView('list') }}>
          <Icon name="arrowLeft" size={14} /> 목록
        </button>
        {detail && !merged && detail.pull.state === 'open' && (
          detail.canMerge ? (
            <button type="button" className="btn btn-primary" onClick={merge} disabled={busy || detail.mergeable === false}>
              {busy ? '합치는 중…' : `${detail.pull.base} 에 합치기 (${detail.mergeMethod === 'merge' ? '머지 커밋' : '하나로 합치기'})`}
            </button>
          ) : (
            <span className="muted small">{detail.mergeMethod === 'merge' ? '최종 브랜치라 팀장만' : '팀장·관리자가'} 합칠 수 있어요</span>
          )
        )}
      </>
    )
  } else {
    body = (
      <>
        <div className="row between" style={{ marginBottom: 10 }}>
          <div className="seg" role="tablist">
            {['open', 'closed'].map((s) => (
              <button key={s} type="button" role="tab" aria-selected={state === s}
                className={`seg-btn${state === s ? ' is-on' : ''}`} onClick={() => setState(s)}>
                {s === 'open' ? '열린 PR' : '닫힌 PR'}
              </button>
            ))}
          </div>
          <button type="button" className="btn btn-primary" onClick={() => setView('create')}>PR 만들기</button>
        </div>
        {!list && !error && <p className="muted">불러오는 중…</p>}
        {list && list.length === 0 && <p className="muted">{state === 'open' ? '열린 PR 이 없어요.' : '닫힌 PR 이 없어요.'}</p>}
        {list && list.length > 0 && (
          <ul className="commit-list">
            {list.map((p) => (
              <li key={p.number}>
                <button type="button" className="pr-row" onClick={() => open(p.number)}>
                  <span className={`pr-state ${p.merged ? 'merged' : p.state}`}>{p.merged ? '합침' : p.state === 'open' ? '열림' : '닫힘'}</span>
                  <span className="grow"><b>#{p.number}</b> {p.title}</span>
                  <span className="muted small"><code>{p.head}</code> → <code>{p.base}</code> · @{p.author}</span>
                </button>
              </li>
            ))}
          </ul>
        )}
      </>
    )
  }

  return (
    <Modal title={title} onClose={onClose} wide footer={footer}>
      {error && <p className="error-banner" role="alert">{error}</p>}
      {body}
    </Modal>
  )
}

function CreatePull({ teamId, repo, branches, head: initialHead, onCreated, onCancel, onError }) {
  const names = (branches?.branches || []).map((b) => b.name)
  const [head, setHead] = useState(initialHead || '')
  const finalBranch = branches?.finalBranch || repo.defaultBranch
  // 기본 대상이 합칠 브랜치와 같으면(예: develop 에서 develop 으로) 목록에 없는 값이 돼요. 그때는 다른 첫 브랜치로
  const defaultBase = (h) => {
    const want = h === 'develop' ? finalBranch : branches?.prBase || finalBranch
    return want && want !== h ? want : names.find((n) => n !== h) ?? ''
  }
  const [base, setBase] = useState(defaultBase(initialHead))
  const [title, setTitle] = useState(initialHead ? initialHead.replace(/^(feature|fix|chore)\//, '').replace(/[-_]/g, ' ') : '')
  const [body, setBody] = useState('')
  const [busy, setBusy] = useState(false)
  const pending = (branches?.branches || []).find((b) => b.name === head)?.changes || 0
  const [drafting, setDrafting] = useState(false)

  const draftWithAi = async () => {
    setDrafting(true)
    onError('')
    try {
      const r = await api(`/api/teams/${teamId}/repos/${repo.id}/ai/pr-draft`, {
        method: 'POST', body: JSON.stringify({ head, base }),
      })
      setTitle(r.title)
      setBody(r.body)
    } catch (err) {
      onError(err.message)
    } finally {
      setDrafting(false)
    }
  }

  const submit = async (e) => {
    e.preventDefault()
    setBusy(true)
    onError('')
    try {
      onCreated(await api(`/api/teams/${teamId}/repos/${repo.id}/pulls`, {
        method: 'POST', body: JSON.stringify({ head, base, title, body }),
      }))
    } catch (err) {
      onError(err.message)
      setBusy(false)
    }
  }

  return (
    <form onSubmit={submit} className="commit-form">
      <div className="row" style={{ gap: 8, flexWrap: 'wrap', alignItems: 'flex-end' }}>
        <label className="field" style={{ flex: '1 1 200px' }}>
          <span>합칠 브랜치</span>
          <select className="select" value={head} onChange={(e) => { setHead(e.target.value); setBase(defaultBase(e.target.value)) }}>
            <option value="" disabled>골라 주세요</option>
            {names.map((n) => <option key={n} value={n}>{n}</option>)}
          </select>
        </label>
        <span style={{ paddingBottom: 10 }}>→</span>
        <label className="field" style={{ flex: '1 1 200px' }}>
          <span>어디로</span>
          <select className="select" value={base} onChange={(e) => setBase(e.target.value)}>
            {names.filter((n) => n !== head).map((n) => <option key={n} value={n}>{n}</option>)}
          </select>
        </label>
      </div>
      {pending > 0 && <p className="error-banner">이 브랜치에 커밋 안 한 변경이 {pending}개 있어요. 먼저 커밋해 주세요.</p>}
      {base === finalBranch && head !== 'develop' && names.includes('develop') && (
        <p className="muted small"><Icon name="alert" size={14} className="icon-inline" />팀 규칙상 기능 브랜치는 develop 으로 합치고, {finalBranch} 에는 develop 만 합쳐요.</p>
      )}
      <div className="row end">
        <button type="button" className="btn btn-ghost ai-btn" onClick={draftWithAi} disabled={!head || !base || drafting || pending > 0}>
          {drafting ? 'AI가 작성하는 중…' : 'AI로 제목·설명 채우기'}
        </button>
      </div>
      <label className="field">
        <span>제목</span>
        <input className="input" value={title} onChange={(e) => setTitle(e.target.value)} maxLength={200} required />
      </label>
      <label className="field">
        <span>설명 (무엇을 했고, 어떻게 확인하나요)</span>
        <textarea className="textarea" rows={4} value={body} onChange={(e) => setBody(e.target.value)} maxLength={10000} />
      </label>
      <div className="row" style={{ justifyContent: 'flex-end', gap: 8 }}>
        <button type="button" className="btn" onClick={onCancel}>취소</button>
        <button type="submit" className="btn btn-primary" disabled={!head || !base || !title.trim() || busy || pending > 0}>
          {busy ? '만드는 중…' : 'PR 만들기'}
        </button>
      </div>
    </form>
  )
}

const SEVERITY = { SECURITY: '보안', BUG: '버그', SUGGESTION: '제안', QUESTION: '질문' }
const RISK = { LOW: '낮음', MEDIUM: '보통', HIGH: '높음' }

/** AI 리뷰: 버그·보안 먼저. 제안일 뿐이라 합칠지는 사람이 정해요 */
function AiReview({ teamId, repo, number }) {
  const [review, setReview] = useState(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const run = async () => {
    setBusy(true)
    setError('')
    try {
      setReview(await api(`/api/teams/${teamId}/repos/${repo.id}/pulls/${number}/ai-review`, { method: 'POST' }))
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy(false)
    }
  }
  if (!review) {
    return (
      <div className="ai-review">
        <div className="row between">
          <span className="muted small">변경된 코드에서 버그·보안 문제를 먼저 확인해 드려요.</span>
          <button type="button" className="btn btn-secondary btn-sm ai-btn" onClick={run} disabled={busy}>
            {busy ? 'AI가 읽는 중…' : 'AI 리뷰 받기'}
          </button>
        </div>
        {error && <p className="bad small" role="alert">{error}</p>}
      </div>
    )
  }
  return (
    <div className="ai-review">
      <div className="row between">
        <b>AI 리뷰</b>
        <span className={`risk risk-${review.risk}`}>위험도 {RISK[review.risk] || review.risk}</span>
      </div>
      <p style={{ margin: '6px 0' }}>{review.summary}</p>
      {review.comments.length === 0 ? <p className="good small">짚을 곳을 찾지 못했어요.</p> : (
        <ul className="ai-comments">
          {review.comments.map((c, i) => (
            <li key={i}>
              <span className={`sev sev-${c.severity}`}>{SEVERITY[c.severity] || c.severity}</span>
              <code>{c.file}{c.line ? `:${c.line}` : ''}</code>
              <span>{c.comment}</span>
            </li>
          ))}
        </ul>
      )}
      {review.good.length > 0 && <p className="muted small"><Icon name="check" size={14} className="icon-inline" />{review.good.join(' · ')}</p>}
      <p className="muted small">AI의 제안이에요. 틀릴 수 있으니 직접 확인하고 합칠지 정해 주세요.</p>
    </div>
  )
}

function PullDetail({ detail, teamId, repo }) {
  const p = detail.pull
  return (
    <div className="commit-form">
      <p className="muted small num" style={{ margin: 0 }}>
        <code>{p.head}</code> → <code>{p.base}</code> · @{p.author} · 파일 {detail.changedFiles}개
        (+{detail.additions} −{detail.deletions}) · <a href={p.url} target="_blank" rel="noreferrer">GitHub 에서 보기</a>
      </p>
      {p.state === 'open' && detail.mergeable === false && (
        <p className="error-banner">충돌이 있어서 합칠 수 없어요. <code>{p.head}</code> 브랜치에서 <code>{p.base}</code> 의 변경을 받아 정리해 주세요.</p>
      )}
      {detail.body && <p style={{ whiteSpace: 'pre-wrap', margin: 0 }}>{detail.body}</p>}
      {p.state === 'open' && <AiReview key={p.number} teamId={teamId} repo={repo} number={p.number} />}
      <ul className="pr-files">
        {detail.files.map((f) => (
          <li key={f.filename}>
            <details>
              <summary>
                <span className={`tree-badge st-${f.status === 'added' ? 'A' : f.status === 'removed' ? 'D' : 'M'}`}>
                  {f.status === 'added' ? 'A' : f.status === 'removed' ? 'D' : 'M'}
                </span>
                <code>{f.filename}</code> <span className="muted small num">+{f.additions} −{f.deletions}</span>
              </summary>
              {f.patch ? (
                <pre className="pr-patch">{f.patch.split('\n').map((l, i) => (
                  <span key={i} className={l.startsWith('+') ? 'add' : l.startsWith('-') ? 'del' : l.startsWith('@@') ? 'hunk' : ''}>{l}{'\n'}</span>
                ))}</pre>
              ) : <p className="muted small">바뀐 내용을 보여 줄 수 없는 파일이에요 (너무 크거나 글자가 아니에요).</p>}
            </details>
          </li>
        ))}
      </ul>
    </div>
  )
}

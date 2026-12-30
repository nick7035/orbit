import { useEffect, useMemo, useState } from 'react'
import { api } from '../../api.js'
import { formatFull, kstParts } from '../../format.js'
import Modal from '../../components/Modal.jsx'
import Icon from '../../components/Icon.jsx'
import { ROW, laneX, layout, reachable, rowY } from './branchGraph.js'

/** "3분 전" 처럼 */
function ago(iso) {
  if (!iso) return ''
  const s = Math.max(0, (Date.now() - Date.parse(iso)) / 1000)
  if (s < 60) return '방금'
  if (s < 3600) return `${Math.floor(s / 60)}분 전`
  if (s < 86400) return `${Math.floor(s / 3600)}시간 전`
  if (s < 86400 * 30) return `${Math.floor(s / 86400)}일 전`
  const d = kstParts(iso) // 한 달이 넘으면 날짜로 (2026.11.5)
  return `${d.y}.${d.m}.${d.d}`
}

/**
 * 브랜치 지도: 브랜치마다 최근 커밋이 어떻게 갈라지고 합쳐졌는지 그림으로 보여 줘요.
 * - 브랜치 이름표를 누르면 그 브랜치로 옮겨 가요
 * - 커밋을 누르면 아래에 자세한 내용과 GitHub 링크가 나와요
 */
export default function BranchGraphDialog({ teamId, repo, currentBranch, onClose, onPickBranch }) {
  const [graph, setGraph] = useState(null)
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(false)
  const [onlyCurrent, setOnlyCurrent] = useState(false)
  const [picked, setPicked] = useState(null) // sha

  const load = async (refresh) => {
    setLoading(true)
    setError('')
    try {
      setGraph(await api(`/api/teams/${teamId}/repos/${repo.id}/graph${refresh ? '?refresh=true' : ''}`))
    } catch (e) {
      setError(e.message)
    } finally {
      setLoading(false)
    }
  }
  useEffect(() => { load(false) }, [teamId, repo.id]) // eslint-disable-line react-hooks/exhaustive-deps

  const headsBySha = useMemo(() => {
    const m = new Map()
    for (const h of graph?.heads || []) m.set(h.sha, [...(m.get(h.sha) || []), h])
    return m
  }, [graph])
  const currentHead = graph?.heads.find((h) => h.branch === currentBranch)
  const commits = useMemo(() => {
    if (!graph) return []
    return onlyCurrent && currentHead ? reachable(graph.commits, currentHead.sha) : graph.commits
  }, [graph, onlyCurrent, currentHead])
  const { nodes, edges, lanes } = useMemo(() => layout(commits), [commits])
  const pickedCommit = commits.find((c) => c.sha === picked)
  const graphW = laneX(lanes - 1) + 12

  return (
    <Modal title="브랜치 지도" onClose={onClose} wide>
      <div className="bg-tools">
        <div className="seg" role="tablist" aria-label="보기">
          <button type="button" role="tab" aria-selected={!onlyCurrent} className={`seg-btn${!onlyCurrent ? ' is-on' : ''}`}
            onClick={() => setOnlyCurrent(false)}>전체 브랜치</button>
          <button type="button" role="tab" aria-selected={onlyCurrent} className={`seg-btn${onlyCurrent ? ' is-on' : ''}`}
            onClick={() => setOnlyCurrent(true)} disabled={!currentHead}>지금 브랜치만 ({currentBranch})</button>
        </div>
        <span className="muted small bg-meta num">
          {graph && <>브랜치 {graph.heads.length}개 · 커밋 {commits.length}개 · {ago(graph.fetchedAt)} 기준</>}
        </span>
        <button type="button" className="icon-btn" data-tip="GitHub 에서 새로 받기" aria-label="새로고침"
          onClick={() => load(true)} disabled={loading}>
          <Icon name="restore" />
        </button>
      </div>

      {graph?.truncated && <p className="muted small bg-note">브랜치가 많아서 main·develop·PR 이 열린 브랜치부터 {graph.heads.length}개만 그렸어요.</p>}
      {error && <p className="error-banner" role="alert">{error}</p>}
      {!graph && !error && <p className="muted bg-note">GitHub 에서 커밋을 받아 오고 있어요…</p>}

      {graph && commits.length === 0 && !error && <p className="muted bg-note">그릴 커밋이 없어요.</p>}
      {commits.length > 0 && (
        <div className="bg-scroll">
          <div className="bg-list" style={{ height: nodes.length * ROW + (edges.some((e) => e.open) ? ROW / 2 : 0) }}>
            <svg className="bg-svg" width={graphW} height={nodes.length * ROW + ROW / 2} aria-hidden="true">
              {edges.map((e, i) => (
                <path key={i} d={e.d} stroke={e.color} strokeWidth="2" fill="none"
                  strokeDasharray={e.open ? '3 3' : undefined} strokeLinecap="round" />
              ))}
              {nodes.map((n) => {
                const isHead = headsBySha.has(n.commit.sha)
                const merge = n.commit.parents.length > 1
                return (
                  <circle key={n.commit.sha} cx={laneX(n.col)} cy={rowY(n.row)} r={isHead ? 5.5 : merge ? 3.5 : 4.5}
                    fill={merge ? 'var(--surface)' : n.color} stroke={n.color} strokeWidth={merge ? 2 : isHead ? 2.5 : 0}
                    className={picked === n.commit.sha ? 'bg-dot picked' : 'bg-dot'} />
                )
              })}
            </svg>
            <ul className="bg-rows" aria-label="커밋 목록">
              {nodes.map((n) => {
                const c = n.commit
                const heads = headsBySha.get(c.sha) || []
                return (
                  <li key={c.sha} style={{ height: ROW, paddingLeft: graphW + 6 }}
                    className={`bg-row${picked === c.sha ? ' picked' : ''}`}>
                    {heads.map((h) => (
                      <button key={h.branch} type="button"
                        className={`bg-head${h.branch === currentBranch ? ' current' : ''}`}
                        style={{ '--lane': n.color }}
                        data-tip={h.branch === currentBranch ? '지금 보고 있는 브랜치' : `'${h.branch}' 로 옮겨 가기`}
                        onClick={() => onPickBranch(h.branch)}>
                        {h.isProtected && <Icon name="lock" size={11} />}
                        <span className="bg-name" title={h.branch}>{h.branch}</span>
                        {h.pull && <span className="bg-tag">PR #{h.pull.number}</span>}
                        {h.changes > 0 && <span className="bg-tag work">작업 중 {h.changes}</span>}
                      </button>
                    ))}
                    <button type="button" className="bg-msg" onClick={() => setPicked(picked === c.sha ? null : c.sha)}
                      aria-pressed={picked === c.sha}>
                      <span className="bg-text">{c.message || '(메시지 없음)'}</span>
                      <span className="bg-by muted">{c.login || c.author}</span>
                      <span className="bg-when muted num">{ago(c.date)}</span>
                    </button>
                  </li>
                )
              })}
            </ul>
          </div>
        </div>
      )}

      {pickedCommit && (
        <div className="bg-detail" aria-live="polite">
          <div className="bg-detail-head">
            <code>{pickedCommit.sha.slice(0, 7)}</code>
            <b>{pickedCommit.message}</b>
          </div>
          <p className="muted small">
            {pickedCommit.author}{pickedCommit.login && ` (@${pickedCommit.login})`} · {formatFull(pickedCommit.date)}
            {pickedCommit.parents.length > 1 && ' · 합치기(머지) 커밋'}
          </p>
          <a href={`https://github.com/${graph.fullName}/commit/${pickedCommit.sha}`} target="_blank" rel="noreferrer">
            GitHub 에서 보기 <Icon name="link" size={13} />
          </a>
        </div>
      )}
      <p className="muted small bg-legend">
        <span className="bg-key"><svg width="12" height="12" aria-hidden="true"><circle cx="6" cy="6" r="4.5" fill="var(--muted)" /></svg> 커밋</span>
        <span className="bg-key"><svg width="12" height="12" aria-hidden="true"><circle cx="6" cy="6" r="3.5" fill="var(--surface)" stroke="var(--muted)" strokeWidth="2" /></svg> 합치기(머지)</span>
        <span className="bg-key"><svg width="18" height="12" aria-hidden="true"><path d="M1 6 H17" stroke="var(--muted)" strokeWidth="2" strokeDasharray="3 3" /></svg> 더 옛날 커밋으로 이어짐</span>
        <span>브랜치마다 최근 커밋 40개까지 보여요</span>
      </p>
    </Modal>
  )
}

import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { api } from '../../api.js'
import { safeNotice } from '../../format.js'
import { onStatus, subscribe } from '../../realtime.js'
import Icon from '../../components/Icon.jsx'
import Modal from '../../components/Modal.jsx'
import CodeEditor, { peerColor } from './CodeEditor.jsx'
import { settleClosingDocs } from './live.js'
import CommitDialog from './CommitDialog.jsx'
import { NewBranchDialog, PullsDialog } from './BranchDialogs.jsx'
import BranchGraphDialog from './BranchGraph.jsx'
import FileTree from './FileTree.jsx'
import LocalOpenDialog from './LocalOpenDialog.jsx'
import TerminalPanel from './TerminalPanel.jsx'
import './code.css'
import { usePageMenu } from '../../components/AppContextMenu.jsx'

const TERMINAL_OPEN_KEY = 'orbit.code.terminal.open'

/** 팀원 위치는 이 시간 동안 소식이 없으면 지워요 */
const PRESENCE_TTL = 45_000
const PRESENCE_EVERY = 20_000

const SPACE = 'space' // 작업 공간 고르기에서 팀 코드 공간을 뜻하는 값

/**
 * 실시간 코딩 (/teams/:teamId/code?repo=저장소id&branch=브랜치&file=파일id)
 * - 왼쪽: 작업 공간(GitHub 저장소 또는 팀 코드 공간) + 브랜치 + 파일 트리
 * - 보호 브랜치(기본 main·develop)는 보기만. 새 브랜치에서 작업하고 PR 로 합쳐요
 * - 가운데: 여러 사람이 동시에 고치는 편집기
 * - 위: 같이 있는 팀원, GitHub 불러오기·커밋
 */
export default function CodePage({ teamId, me, canManage }) {
  const [params, setParams] = useSearchParams()
  const [repos, setRepos] = useState(null)
  const [account, setAccount] = useState(null)
  const [files, setFiles] = useState([])
  const [presence, setPresence] = useState(() => new Map()) // userId → {name, docId, path, line, column, at}
  const [error, setError] = useState('')
  const [flash, setFlash] = useState(null) // { kind: 'good'|'bad', text }
  const [pulling, setPulling] = useState(false)
  const [committing, setCommitting] = useState(false)
  const [creating, setCreating] = useState(null) // null | { dir } 새 파일
  const [openingLocal, setOpeningLocal] = useState(null) // null | { dir } 내 컴퓨터에서 열기
  const [makingFolder, setMakingFolder] = useState(null) // null | { dir } 새 폴더
  const [renaming, setRenaming] = useState(null)
  const [deleting, setDeleting] = useState(null)
  const [deleteBusy, setDeleteBusy] = useState(false)
  const deletedByMe = useRef(new Set()) // 내가 지운 파일 (그 파일의 "지워졌어요" 알림은 띄우지 않아요)
  const [pullResult, setPullResult] = useState(null)
  const [branchInfo, setBranchInfo] = useState(null)
  const [branchQuery, setBranchQuery] = useState('') // 브랜치 찾기
  const [reconnecting, setReconnecting] = useState(false) // GitHub 다시 연결 (GitHub 로 가는 중)
  const [newBranch, setNewBranch] = useState(false)
  const [graphOpen, setGraphOpen] = useState(false)
  const [pulls, setPulls] = useState(null) // null | 'list' | 'create'
  const flushRef = useRef(null)
  // 커밋·Pull 앞에서: 방금 닫은 파일과 지금 연 파일을 모두 저장해요. 저장하지 못하면 예외를 던져 멈춰요
  const flushAll = useCallback(async () => {
    await settleClosingDocs()
    await flushRef.current?.()
  }, [])
  const [terminalOpen, setTerminalOpen] = useState(() => safeGet(TERMINAL_OPEN_KEY) === '1')
  const toggleTerminal = (open) => {
    setTerminalOpen(open)
    safeSet(TERMINAL_OPEN_KEY, open ? '1' : '0')
  }

  // 팀 코드 공간(GitHub 없음)은 주소에 repo=space 로 적어요. 비워 두면 아래에서 첫 저장소로 보내서 고를 수 없었어요
  const repoParam = params.get('repo')
  const repo = repos?.find((r) => String(r.id) === repoParam) ?? null
  const repoId = repo?.id ?? null
  const storedKey = repo ? `orbit.code.branch.${teamId}.${repo.id}` : null
  const branch = repo
    ? params.get('branch') || (storedKey && safeGet(storedKey)) || repo.defaultBranch
    : 'main'
  const branchItem = branchInfo?.branches.find((b) => b.name === branch)
  // 빈 폴더: git 은 빈 폴더를 저장하지 않아서 내 화면(이 브라우저)에만 둬요. 안에 파일을 만들면 그 파일과 함께 커밋돼요
  const foldersKey = `orbit.code.folders.${teamId}.${repoId ?? 'none'}.${branch}`
  const [folderStore, setFolderStore] = useState({ key: null, list: [] })
  const savedFolders = folderStore.key === foldersKey ? folderStore.list : readFolders(foldersKey)
  const folders = useMemo(
    () => savedFolders.filter((d) => !files.some((f) => f.status !== 'D' && f.path.startsWith(d + '/'))),
    [savedFolders, files],
  )
  const setFolders = useCallback((list) => {
    setFolderStore({ key: foldersKey, list })
    safeSet(foldersKey, JSON.stringify(list))
  }, [foldersKey])
  // 브랜치 목록을 받기 전·못 받았을 때는 저장소 목록에 온 보호 브랜치로 판단해요 (그 사이 커밋 버튼이 켜지지 않게)
  const isProtected = !!repo && (branchInfo?.protectedBranches ?? repo.protectedBranches ?? []).includes(branch)
  // 파일 트리에서 펴 둔 폴더 (저장소·브랜치마다 기억)
  const treeOpenKey = `orbit.code.open.${teamId}.${repoId ?? 'none'}.${branch}`
  const fileSearchRef = useRef(null)

  // Ctrl+P (맥은 Cmd+P): 브라우저 인쇄 대신 파일 이름 찾기 칸으로 가요. 코드 편집기 안에서 눌러도 돼요
  useEffect(() => {
    const onKey = (e) => {
      if ((e.ctrlKey || e.metaKey) && !e.shiftKey && !e.altKey && e.key.toLowerCase() === 'p') {
        if (!fileSearchRef.current) return
        e.preventDefault()
        e.stopPropagation()
        fileSearchRef.current.focus()
        fileSearchRef.current.select()
      }
    }
    window.addEventListener('keydown', onKey, true)
    return () => window.removeEventListener('keydown', onKey, true)
  }, [])

  const docId = Number(params.get('file')) || null
  const current = files.find((f) => f.id === docId && f.status !== 'D') ?? null

  const go = useCallback((next) => {
    const p = new URLSearchParams(params)
    Object.entries(next).forEach(([k, v]) => (v == null ? p.delete(k) : p.set(k, String(v))))
    setParams(p, { replace: true })
  }, [params, setParams])

  // 저장소 목록·내 GitHub 상태
  const loadRepos = useCallback(() => {
    api(`/api/teams/${teamId}/repos`).then(setRepos).catch((e) => setError(e.message))
  }, [teamId])
  useEffect(loadRepos, [loadRepos])
  const loadAccount = useCallback(() => {
    api('/api/github/account').then(setAccount).catch(() => setAccount(null))
  }, [])
  useEffect(loadAccount, [loadAccount])

  // 처음 열 때(repo 가 주소에 없을 때) 저장소가 하나라도 있으면 첫 저장소로
  useEffect(() => {
    if (repos && repoParam == null && repos.length > 0) go({ repo: repos[0].id })
  }, [repos, repoParam, go])

  // 브랜치 목록 (보호 여부·PR 기본 대상)
  // 지금 보고 있는 작업 공간. 늦게 온 이전 저장소·브랜치의 응답은 버려요
  const wsRef = useRef({ repo: '', files: '' })
  wsRef.current = { repo: `${teamId}|${repoId}`, files: `${teamId}|${repoId}|${branch}` }
  const branchSeq = useRef(0)
  const fileSeq = useRef(0)
  const loadBranches = useCallback(() => {
    if (!repoId) { setBranchInfo(null); return }
    const key = `${teamId}|${repoId}`
    if (key !== wsRef.current.repo) return
    const seq = ++branchSeq.current
    const fresh = () => seq === branchSeq.current && key === wsRef.current.repo
    api(`/api/teams/${teamId}/repos/${repoId}/branches`)
      .then((d) => { if (fresh()) setBranchInfo(d) })
      .catch(() => {}) // 받아 둔 목록은 그대로 둬요 (저장소가 바뀌면 아래에서 비워요)
  }, [teamId, repoId])
  useEffect(() => { setBranchInfo(null); setBranchQuery('') }, [repoId]) // 이전 저장소의 브랜치 목록·검색어는 바로 버려요
  useEffect(loadBranches, [loadBranches])

  // 브랜치 찾기: 이름에 검색어가 들어간 것만 보여요. 지금 고른 브랜치는 늘 남겨요 (select 가 비지 않게)
  const allBranches = branchInfo?.branches || [{ name: branch }]
  const query = branchQuery.trim().toLowerCase()
  const matchedBranches = query ? allBranches.filter((b) => b.name.toLowerCase().includes(query)) : allBranches
  const shownBranches = query && !matchedBranches.some((b) => b.name === branch)
    ? [...allBranches.filter((b) => b.name === branch), ...matchedBranches] : matchedBranches
  useEffect(() => { if (storedKey) safeSet(storedKey, branch) }, [storedKey, branch])
  // 고른 브랜치가 GitHub 에 없으면(합친 뒤 지워짐) 기본 브랜치로. 방금 만든 브랜치일 수 있어서 한 번 더 확인한 뒤에요
  const recheck = useRef(new Set())
  useEffect(() => {
    if (!branchInfo?.fromGitHub || !repo) return
    if (branchInfo.branches.some((b) => b.name === branch)) {
      recheck.current.delete(branch)
      return
    }
    if (!recheck.current.has(branch)) {
      recheck.current.add(branch)
      const t = setTimeout(loadBranches, 800)
      return () => clearTimeout(t)
    }
    recheck.current.delete(branch)
    if (storedKey) safeSet(storedKey, repo.defaultBranch)
    go({ branch: null, file: null })
  }, [branchInfo, branch]) // eslint-disable-line react-hooks/exhaustive-deps

  const loadFiles = useCallback(() => {
    if (!repos) return
    const key = `${teamId}|${repoId}|${branch}`
    if (key !== wsRef.current.files) return
    const seq = ++fileSeq.current
    const fresh = () => seq === fileSeq.current && key === wsRef.current.files
    const q = repoId ? `?repoId=${repoId}&branch=${encodeURIComponent(branch)}` : ''
    api(`/api/teams/${teamId}/code/files${q}`)
      .then((list) => { if (fresh()) setFiles(list) })
      .catch((e) => { if (fresh()) setError(e.message) })
  }, [teamId, repoId, branch, repos])
  useEffect(() => { setFiles([]); setError('') }, [teamId, repoId, branch]) // 이전 작업 공간의 목록은 바로 버려요
  useEffect(loadFiles, [loadFiles])

  // 파일 목록 바뀜·팀원 위치 (웹소켓). 다시 연결되면 목록을 새로 받아요
  useEffect(() => {
    const off = subscribe(`/topic/teams/${teamId}/code`, (m) => {
      if (m.type === 'files') {
        if ((m.repoId ?? null) === repoId && (!m.branch || m.branch === branch)) loadFiles()
        if (m.repoId) loadBranches()
      } else if (m.type === 'repos') {
        loadRepos()
        loadBranches()
      } else if (m.type === 'branches') {
        loadBranches()
      } else if (m.type === 'presence' && m.userId !== me.id) {
        setPresence((prev) => {
          const n = new Map(prev)
          if (m.docId == null) n.delete(m.userId)
          else n.set(m.userId, { ...m, at: Date.now() })
          return n
        })
      }
    })
    let first = true
    const offStatus = onStatus((s) => {
      if (s !== 'connected') return
      if (first) { first = false; return }
      loadFiles()
    })
    return () => { off(); offStatus() }
  }, [teamId, repoId, branch, me.id, loadFiles, loadRepos, loadBranches])

  // 오래된 위치는 지워요
  useEffect(() => {
    const t = setInterval(() => setPresence((prev) => {
      const now = Date.now()
      const n = new Map([...prev].filter(([, p]) => now - p.at < PRESENCE_TTL))
      return n.size === prev.size ? prev : n
    }), 10_000)
    return () => clearInterval(t)
  }, [])

  // 내 위치 알리기 (파일을 바꾸면 바로, 커서는 1초에 한 번, 가만히 있어도 20초마다)
  const cursorRef = useRef({ line: 1, column: 1 })
  const lastSent = useRef(0)
  const trailing = useRef(null)
  const sendPresence = useCallback((force) => {
    const now = Date.now()
    clearTimeout(trailing.current)
    if (!force && now - lastSent.current < 1000) {
      // 너무 자주 보내지 않되, 마지막 위치는 꼭 보내요
      trailing.current = setTimeout(() => presenceRef.current(true), 1000 - (now - lastSent.current))
      return
    }
    lastSent.current = now
    api(`/api/teams/${teamId}/code/presence`, {
      method: 'POST',
      body: JSON.stringify({ repoId, branch, docId, path: current?.path, ...cursorRef.current }),
    }).catch(() => {})
  }, [teamId, repoId, branch, docId, current?.path])
  // 되풀이해서 보내는 쪽은 늘 지금 위치(브랜치·파일)를 써요
  const presenceRef = useRef(sendPresence)
  presenceRef.current = sendPresence
  useEffect(() => { cursorRef.current = { line: 1, column: 1 } }, [docId])
  useEffect(() => {
    presenceRef.current(true)
    const t = setInterval(() => presenceRef.current(true), PRESENCE_EVERY)
    return () => clearInterval(t)
  }, [docId, repoId, branch, current?.path])
  useEffect(() => () => {
    // 화면을 떠나면 내 위치를 지워요. 미뤄 둔 전송이 남아 있으면 지운 뒤에 다시 올라가서 먼저 취소해요
    clearTimeout(trailing.current)
    api(`/api/teams/${teamId}/code/presence`, { method: 'POST', body: JSON.stringify({ docId: null }) }).catch(() => {})
  }, [teamId])
  const onCursor = useCallback((line, column) => {
    cursorRef.current = { line, column }
    sendPresence(false)
  }, [sendPresence])

  // 같은 작업 공간에 있는 팀원
  const here = useMemo(() => [...presence.values()].filter((p) => (p.repoId ?? null) === repoId && (!repoId || p.branch === branch)), [presence, repoId, branch])
  const viewers = useMemo(() => {
    const m = new Map()
    here.forEach((p) => m.set(p.docId, [...(m.get(p.docId) || []), p]))
    return m
  }, [here])
  const peersHere = useMemo(() => (docId ? viewers.get(docId) || [] : []), [viewers, docId])

  const changedCount = files.filter((f) => f.status).length

  const flashTimer = useRef(null)
  const showFlash = (kind, text) => {
    setFlash({ kind, text })
    clearTimeout(flashTimer.current)
    flashTimer.current = setTimeout(() => setFlash(null), 6000)
  }
  // GitHub 다시 연결: 연결이 끊겼을 때 내 정보로 가지 않고 여기서 다시 연결하고, 끝나면 이 화면으로 돌아와요
  const reconnectGitHub = async () => {
    if (reconnecting) return
    setReconnecting(true)
    try {
      const back = new URLSearchParams(params)
      back.delete('github')
      back.delete('reason')
      const query = back.toString()
      const { url } = await api('/api/github/oauth/start', {
        method: 'POST',
        body: JSON.stringify({ origin: window.location.origin, returnTo: window.location.pathname + (query ? `?${query}` : '') }),
      })
      window.location.assign(url)
    } catch (e) {
      setError(e.message)
      setReconnecting(false)
    }
  }
  // GitHub 에서 돌아왔을 때 (?github=connected | cancelled | error&reason=...)
  useEffect(() => {
    const r = params.get('github')
    if (!r) return
    if (r === 'connected') {
      setError('')
      showFlash('good', 'GitHub 을 다시 연결했어요.')
      loadAccount()
      loadRepos()
      loadBranches()
    } else if (r === 'cancelled') setError('GitHub 연결을 취소했어요.')
    else setError(safeNotice(params.get('reason'), 'GitHub 연결에 실패했어요.'))
    const p = new URLSearchParams(params)
    p.delete('github')
    p.delete('reason')
    setParams(p, { replace: true })
  }, []) // eslint-disable-line react-hooks/exhaustive-deps
  // GitHub 화면에서 뒤로 가기로 돌아오면(저장돼 있던 화면) 버튼이 "가는 중…" 에 멈춰 있어서 풀어요
  useEffect(() => {
    const onShow = (e) => { if (e.persisted) setReconnecting(false) }
    window.addEventListener('pageshow', onShow)
    return () => window.removeEventListener('pageshow', onShow)
  }, [])

  const pullLock = useRef(false) // "불러오기" 를 여러 곳(위 버튼·커밋 창)에서 겹쳐 누르면 한 번만
  const pull = async () => {
    if (!repo || pullLock.current) return
    pullLock.current = true
    setPulling(true)
    setError('')
    try {
      await flushAll()
      const r = await api(`/api/teams/${teamId}/repos/${repo.id}/pull?branch=${encodeURIComponent(branch)}`, { method: 'POST' })
      if (r.upToDate) showFlash('good', '이미 최신이에요.')
      else setPullResult(r)
      loadFiles()
      loadRepos()
      loadBranches()
    } catch (e) {
      setError(e.message)
    } finally {
      pullLock.current = false
      setPulling(false)
    }
  }

  const needGitHub = repo && account && !account.connected

  usePageMenu(() => ({
    title: '실시간 코딩',
    items: [
      { key: 'cd-file', label: '새 파일', icon: 'file-plus', disabled: isProtected, onSelect: () => setCreating({ dir: '' }) },
      { key: 'cd-folder', label: '새 폴더', icon: 'folder-plus', disabled: isProtected, onSelect: () => setMakingFolder({ dir: '' }) },
      { key: 'cd-local', label: '내 컴퓨터에서 열기', icon: 'upload', disabled: isProtected, onSelect: () => setOpeningLocal({ dir: '' }) },
      { key: 'cd-find', label: '파일 이름 찾기', icon: 'search', hint: 'Ctrl+P', onSelect: () => { fileSearchRef.current?.focus(); fileSearchRef.current?.select() } },
      current && !isProtected && { key: 'cd-rename', label: '열린 파일 이름 바꾸기', icon: 'edit', onSelect: () => setRenaming(current) },
      current && !isProtected && { key: 'cd-delete', label: '열린 파일 삭제', icon: 'trash', danger: true, onSelect: () => setDeleting(current) },
      { divider: true },
      repo && { key: 'cd-pull', label: 'GitHub 에서 불러오기', icon: 'download', disabled: pulling || needGitHub, onSelect: pull },
      repo && !isProtected && { key: 'cd-commit', label: '커밋', icon: 'commit', disabled: needGitHub, onSelect: () => setCommitting(true) },
      repo && { key: 'cd-branch', label: '새 브랜치', icon: 'plus', disabled: needGitHub, onSelect: () => setNewBranch(true) },
      repo && { key: 'cd-graph', label: '브랜치 지도', icon: 'timeline', disabled: needGitHub, onSelect: () => setGraphOpen(true) },
      repo && { key: 'cd-pr', label: 'PR 목록', icon: 'users', disabled: needGitHub, onSelect: () => setPulls('list') },
      { divider: true },
      { key: 'cd-term', label: terminalOpen ? '터미널 닫기' : '터미널 열기', icon: 'code', onSelect: () => toggleTerminal(!terminalOpen) },
    ],
  }))

  return (
    <div className="code-page">
      <header className="panel-head">
        <div style={{ flex: '1 1 260px', minWidth: 0 }}>
          <h1>실시간 코딩</h1>
          <p className="muted small" style={{ margin: 0 }}>
            여러 명이 같은 파일을 동시에 고쳐도 서로의 입력이 모두 남아요. 자동으로 저장돼요.
          </p>
        </div>
        <div className="code-peers" aria-label="같이 있는 팀원">
          {here.map((p) => (
            <span key={p.userId} className="peer-chip" style={{ borderColor: peerColor(p.userId) }}
              title={`${p.name} — ${p.path || '파일 목록'}${p.line ? ' ' + p.line + '줄' : ''}`}>
              <span className="peer-dot" style={{ background: peerColor(p.userId) }} />{p.name}
            </span>
          ))}
        </div>
        <button type="button" className="btn" aria-pressed={terminalOpen} onClick={() => toggleTerminal(!terminalOpen)}>
          <Icon name="code" /> 터미널
        </button>
        {repo && (
          <div className="row" style={{ gap: 8 }}>
            <button type="button" className="btn" onClick={pull} disabled={pulling || needGitHub}>
              <Icon name="download" /> {pulling ? '불러오는 중…' : '불러오기'}
            </button>
            {!isProtected && (
              <button type="button" className="btn btn-primary" onClick={() => setCommitting(true)} disabled={needGitHub}>
                <Icon name="commit" /> 커밋{changedCount > 0 && <span className="code-count num">{changedCount}</span>}
              </button>
            )}
            <button type="button" className="btn" disabled={needGitHub} onClick={() => setPulls('list')}>
              <Icon name="users" /> PR
            </button>
          </div>
        )}
      </header>

      {error && (
        <p className="error-banner code-banner" role="alert">
          {error}
          {(error.startsWith('GitHub 연결이 끊겼어요') || error.startsWith('먼저 내 정보에서 GitHub')) && (
            <button type="button" className="btn btn-primary" onClick={reconnectGitHub} disabled={reconnecting}>
              {reconnecting ? 'GitHub 로 가는 중…' : '여기서 다시 연결'}
            </button>
          )}
          <button type="button" className="btn btn-ghost" onClick={() => setError('')}>닫기</button>
        </p>
      )}
      {flash && <p className={`code-banner ${flash.kind === 'good' ? 'ok-banner' : 'error-banner'}`} role="status">{flash.text}</p>}
      {isProtected && (
        <p className="code-banner protected-banner">
          <Icon name="lock" size={14} /><b>{branch}</b> 는 보호 브랜치라 보기만 할 수 있어요. 새 브랜치를 만들어 작업한 뒤 PR 로 합쳐 주세요.
          <button type="button" className="btn btn-primary" onClick={() => setNewBranch(true)} disabled={needGitHub}>새 브랜치 만들기</button>
        </p>
      )}
      {needGitHub && (
        <p className="error-banner code-banner">
          GitHub 에서 불러오거나 커밋하려면 GitHub 계정을 연결해 주세요. 편집은 지금도 할 수 있어요.
          <button type="button" className="btn btn-primary" onClick={reconnectGitHub} disabled={reconnecting}>
            {reconnecting ? 'GitHub 로 가는 중…' : '여기서 연결'}
          </button>
        </p>
      )}

      {/* 머리글 바로 아래에 둬요 (파일이 많아도 버튼을 누르면 바로 보이게). 저장소 목록을 받기 전에는 어느 작업 공간인지 몰라서 기다려요 */}
      {terminalOpen && repos && (
        <TerminalPanel teamId={teamId} repoId={repoId} branch={branch}
          onClose={() => toggleTerminal(false)} />
      )}

      <div className="code-body">
        <aside className="code-side">
          <label className="field code-ws">
            <span>작업 공간</span>
            <select className="select" value={repo ? repoParam : SPACE} onChange={(e) => go({ repo: e.target.value, branch: null, file: null })}>
              {(repos || []).map((r) => <option key={r.id} value={r.id}>{r.fullName}</option>)}
              <option value={SPACE}>팀 코드 공간 (GitHub 없음)</option>
            </select>
          </label>
          {repo && (
            <div className="code-ws code-branch">
              <label className="field">
                <span>브랜치</span>
                <select className="select" value={branch} onChange={(e) => go({ branch: e.target.value, file: null })}>
                  {shownBranches.map((b) => (
                    <option key={b.name} value={b.name}>
                      {b.name}{b.isProtected ? ' (보호)' : ''}{b.changes ? ` (변경 ${b.changes})` : ''}
                    </option>
                  ))}
                </select>
              </label>
              <input type="search" className="input code-branch-search" value={branchQuery}
                onChange={(e) => setBranchQuery(e.target.value)} placeholder="브랜치 찾기"
                aria-label="브랜치 찾기 (위 목록에 이름이 맞는 브랜치만 남아요)" />
              {query && matchedBranches.length === 0 && (
                <span className="muted small">맞는 브랜치가 없어요</span>
              )}
              <span className="row code-branch-actions">
                <button type="button" className="btn btn-ghost" onClick={() => setNewBranch(true)} disabled={needGitHub}>
                  <Icon name="plus" /> 새 브랜치
                </button>
                <button type="button" className="btn btn-ghost" onClick={() => setGraphOpen(true)} disabled={needGitHub}
                  data-tip="브랜치가 갈라지고 합쳐진 모습을 그림으로 봐요">
                  <Icon name="commit" /> 브랜치 지도
                </button>
                <button type="button" className="btn btn-ghost" onClick={reconnectGitHub} disabled={reconnecting}
                  data-tip="GitHub 연결이 끊겼을 때 여기서 다시 연결해요 (끝나면 이 화면으로 돌아와요)">
                  <Icon name="refresh" /> {reconnecting ? 'GitHub 로 가는 중…' : 'GitHub 다시 연결'}
                </button>
              </span>
            </div>
          )}
          {repos && repos.length === 0 && (
            <p className="muted small code-hint">
              GitHub 저장소를 연결하면 불러오기·커밋을 할 수 있어요.{' '}
              {canManage ? <Link to={`/teams/${teamId}/settings?tab=repos`}>저장소 연결하기</Link> : '팀장·관리자가 팀 설정에서 연결해요.'}
            </p>
          )}
          {repo && branchInfo && branchItem && !branchItem.imported && !needGitHub && (
            <p className="muted small code-hint">아직 GitHub 에서 불러오지 않았어요. 위의 <b>불러오기</b>를 눌러 주세요.</p>
          )}
          <div className="row code-side-head">
            <b className="small">파일</b>
            <span className="row" style={{ gap: 2 }}>
              <button type="button" className="icon-btn" title={isProtected ? '보호 브랜치에서는 파일을 만들 수 없어요' : '새 파일'} aria-label="새 파일"
                onClick={() => setCreating({ dir: '' })} disabled={isProtected}>
                <Icon name="file-plus" />
              </button>
              <button type="button" className="icon-btn" title={isProtected ? '보호 브랜치에서는 파일을 열 수 없어요' : '내 컴퓨터에서 열기'} aria-label="내 컴퓨터에서 열기"
                onClick={() => setOpeningLocal({ dir: '' })} disabled={isProtected}>
                <Icon name="upload" />
              </button>
              <button type="button" className="icon-btn" title={isProtected ? '보호 브랜치에서는 폴더를 만들 수 없어요' : '새 폴더'} aria-label="새 폴더"
                onClick={() => setMakingFolder({ dir: '' })} disabled={isProtected}>
                <Icon name="folder-plus" />
              </button>
            </span>
          </div>
          <FileTree files={files} folders={isProtected ? [] : folders} selectedId={docId} onSelect={(f) => go({ file: f.id })} viewers={viewers}
            stateKey={treeOpenKey} searchRef={fileSearchRef}
            onNewFile={isProtected ? null : (dir) => setCreating({ dir })}
            onNewFolder={isProtected ? null : (dir) => setMakingFolder({ dir })}
            onRename={isProtected ? null : (f) => setRenaming(f)}
            onDelete={isProtected ? null : (f) => setDeleting(f)}
            onDeleteFolder={isProtected ? null : (path, inside) => setDeleting({ folder: path, files: inside })} />
        </aside>

        <section className="code-main">
          {current ? (
            <>
              {!isProtected && <div className="code-file-actions">
                <button type="button" className="btn btn-ghost btn-sm" onClick={() => setRenaming(current)}><Icon name="edit" size={14} /> 이름 바꾸기</button>
                <button type="button" className="btn btn-danger btn-sm" onClick={() => setDeleting(current)}><Icon name="trash" size={14} /> 삭제</button>
              </div>}
              <CodeEditor key={current.id} docId={current.id} path={current.path} peers={peersHere}
                onCursor={onCursor}
                onGone={() => {
                  go({ file: null })
                  if (!deletedByMe.current.has(current.id)) showFlash('bad', '다른 팀원이 이 파일을 삭제했어요.')
                }}
                onError={(msg) => setError(msg)}
                onLeft={(how, path) => {
                  if (how === 'sent') {
                    setError('')
                    showFlash('good', `'${path}' 에 못 보냈던 코드를 보냈어요.`)
                  } else if (how === 'kept') showFlash('bad', `'${path}' 의 코드를 아직 보내지 못했어요. 이 PC 에 뒀다가 연결되면 다시 보내요.`)
                  else if (how === 'stuck') showFlash('bad', `'${path}' 의 코드를 저장하지 못해서 이 PC 에 남겨 뒀어요. 그 파일을 다시 열면 볼 수 있어요.`)
                  else setError(`'${path}' 의 코드를 보내지 못했고 이 PC 에 둘 자리도 없어요. 이 창을 닫지 말고 연결을 확인해 주세요.`)
                }}
                onStateChange={(s) => { if (s === 'saved') setError('') }}
                flushRef={flushRef} readOnly={isProtected} />
            </>
          ) : (
            <div className="code-empty">
              <Icon name="file" size={28} />
              <p>왼쪽에서 파일을 고르거나 새 파일을 만들어 주세요.</p>
            </div>
          )}
        </section>
      </div>

      {creating && (
        <NewFileDialog teamId={teamId} repoId={repoId} branch={branch} dir={creating.dir}
          onClose={() => setCreating(null)}
          onCreated={(f) => { setCreating(null); loadFiles(); go({ file: f.id }) }} />
      )}
      {openingLocal && (
        <LocalOpenDialog teamId={teamId} repoId={repoId} branch={branch} dir={openingLocal.dir}
          existing={new Set(files.filter((f) => f.status !== 'D').map((f) => f.path))}
          onClose={() => setOpeningLocal(null)}
          onDone={(created, partial) => {
            loadFiles()
            if (created[0]) go({ file: created[0].id })
            if (!partial) {
              setOpeningLocal(null)
              showFlash('good', `내 컴퓨터의 파일 ${created.length}개를 열었어요.`)
            }
          }} />
      )}
      {makingFolder && (
        <NewFolderDialog dir={makingFolder.dir} files={files} folders={folders}
          onClose={() => setMakingFolder(null)}
          onCreated={(path) => {
            setFolders([...folders.filter((d) => d !== path), path])
            setMakingFolder(null)
            setCreating({ dir: path }) // 폴더를 만들면 바로 그 안에 파일을 만들어요
          }} />
      )}
      {renaming && (
        <RenameDialog file={renaming} onClose={() => setRenaming(null)}
          onDone={(f) => { setRenaming(null); loadFiles(); go({ file: f.id }) }} />
      )}
      {deleting && (deleting.folder != null ? (
        <DeleteFolderDialog folder={deleting.folder} files={deleting.files}
          onClose={() => setDeleting(null)}
          onDone={(removedIds, err) => {
            setDeleting(null)
            // 내 화면에만 있던 빈 폴더(하위 포함)도 지워요
            setFolders(savedFolders.filter((d) => d !== deleting.folder && !d.startsWith(deleting.folder + '/')))
            if (removedIds.includes(docId)) go({ file: null })
            loadFiles()
            if (err) setError(err)
            else showFlash('good', removedIds.length ? `${deleting.folder}/ 폴더와 파일 ${removedIds.length}개를 삭제했어요.` : `${deleting.folder}/ 폴더를 삭제했어요.`)
          }} />
      ) : (
        <Modal title="파일을 지울까요?" onClose={() => setDeleting(null)}
          footer={(
            <>
              <button type="button" className="btn" onClick={() => setDeleting(null)}>취소</button>
              <button type="button" className="btn btn-danger-solid" disabled={deleteBusy} onClick={async () => {
                if (deleteBusy) return
                setDeleteBusy(true)
                deletedByMe.current.add(deleting.id)
                try {
                  await api(`/api/code/docs/${deleting.id}`, { method: 'DELETE' })
                  setDeleting(null)
                  if (deleting.id === docId) go({ file: null })
                  loadFiles()
                } catch (e) {
                  deletedByMe.current.delete(deleting.id)
                  setError(e.message)
                  setDeleting(null)
                } finally {
                  setDeleteBusy(false)
                }
              }}>{deleteBusy ? '삭제하는 중…' : '삭제'}</button>
            </>
          )}>
          <p><b>{deleting.path}</b></p>
          <p className="muted small">
            {deleting.status === 'A' ? 'GitHub 에 아직 없는 새 파일이라 바로 지워져요.' : '커밋하면 GitHub 에서도 지워져요. 커밋 전까지는 같은 이름으로 다시 만들면 되살릴 수 있어요.'}
          </p>
        </Modal>
      ))}
      {committing && repo && (
        <CommitDialog teamId={teamId} repo={repo} branch={branch}
          beforeCommit={flushAll}
          onPull={pull}
          onClose={() => setCommitting(false)}
          onDone={() => { loadFiles(); loadRepos(); loadBranches() }}
          onCreatePr={branchInfo && branch !== branchInfo.prBase && branch !== branchInfo.finalBranch
            ? () => { setCommitting(false); setPulls('create') } : null} />
      )}
      {graphOpen && repo && (
        <BranchGraphDialog teamId={teamId} repo={repo} currentBranch={branch} onClose={() => setGraphOpen(false)}
          onPickBranch={(b) => {
            setGraphOpen(false)
            if (b !== branch) go({ branch: b, file: null })
          }} />
      )}
      {newBranch && repo && (
        <NewBranchDialog teamId={teamId} repo={repo} branches={branchInfo} onReload={loadBranches} onClose={() => setNewBranch(false)}
          onCreated={(r) => {
            setNewBranch(false)
            loadBranches()
            go({ branch: r.name, file: null })
            showFlash('good', `${r.name} 브랜치를 ${r.from} 에서 만들고 불러왔어요. 여기서 같이 작업한 뒤 PR 로 합쳐요.`)
          }} />
      )}
      {pulls && repo && (
        <PullsDialog teamId={teamId} repo={repo} branches={branchInfo} currentBranch={branch}
          startCreate={pulls === 'create'} onReload={loadBranches} onClose={() => setPulls(null)}
          onMerged={() => { loadBranches(); loadFiles(); loadRepos() }} />
      )}
      {pullResult && (
        <Modal title="GitHub 에서 불러왔어요" onClose={() => setPullResult(null)}
          footer={<button type="button" className="btn btn-primary" onClick={() => setPullResult(null)}>확인</button>}>
          <ul className="pull-summary">
            <li>새 파일 {pullResult.added}개 · 바뀐 파일 {pullResult.updated}개 · 자동으로 합친 파일 {pullResult.merged}개 · 지워진 파일 {pullResult.removed}개</li>
            {pullResult.skipped > 0 && <li className="muted">그림·압축 파일처럼 글자가 아니거나 1MB 가 넘는 파일 {pullResult.skipped}개는 건너뛰었어요 (GitHub 에는 그대로 있어요).</li>}
          </ul>
          {pullResult.conflicts.length > 0 && (
            <>
              <p className="bad"><b>충돌 {pullResult.conflicts.length}개</b> — 같은 곳을 양쪽에서 고쳤어요. 파일의 &lt;&lt;&lt;&lt;&lt;&lt;&lt; ~ &gt;&gt;&gt;&gt;&gt;&gt;&gt; 부분을 정리하면 커밋할 수 있어요.</p>
              <ul>{pullResult.conflicts.map((c) => <li key={c.path}><button type="button" className="btn btn-ghost" onClick={() => { const f = files.find((x) => x.path === c.path); if (f) go({ file: f.id }); setPullResult(null); setCommitting(false) }}>{c.path}</button></li>)}</ul>
            </>
          )}
          {pullResult.notes.length > 0 && <ul className="muted small">{pullResult.notes.map((n) => <li key={n.path}>{n.path}: {n.message}</li>)}</ul>}
        </Modal>
      )}
    </div>
  )
}

function NewFileDialog({ teamId, repoId, branch, dir = '', onClose, onCreated }) {
  const [path, setPath] = useState(dir ? dir + '/' : '')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const submit = async (e) => {
    e.preventDefault()
    setBusy(true)
    try {
      const f = await api(`/api/teams/${teamId}/code/files`, {
        method: 'POST', body: JSON.stringify({ repoId, branch, path, content: '' }),
      })
      onCreated(f)
    } catch (err) {
      setError(err.message)
    } finally {
      setBusy(false)
    }
  }
  return (
    <Modal title="새 파일" onClose={onClose}
      footer={(
        <>
          <button type="button" className="btn" onClick={onClose}>취소</button>
          <button type="submit" form="new-file" className="btn btn-primary" disabled={!path.trim() || busy}>만들기</button>
        </>
      )}>
      <form id="new-file" onSubmit={submit}>
        <label className="field">
          <span>경로 (폴더는 / 로 나눠요)</span>
          <input className="input" value={path} onChange={(e) => setPath(e.target.value)} placeholder="파일 경로" maxLength={400}
            ref={caretAtEnd} />
        </label>
        {error && <p className="bad small" role="alert">{error}</p>}
      </form>
    </Modal>
  )
}

/** 폴더 경로 검사: 빈 칸·점(.)만 있는 칸·\ 는 안 돼요 */
function folderPathError(path, files, folders) {
  const p = path.trim().replace(/^\/+|\/+$/g, '')
  if (!p) return '폴더 이름을 입력해 주세요'
  if (p.includes('\\')) return '폴더는 / 로 나눠 주세요'
  if (p.split('/').some((s) => !s.trim() || s === '.' || s === '..')) return '빈 이름이나 . .. 은 쓸 수 없어요'
  if (p.split('/')[0] === '.git') return '.git 폴더는 만들 수 없어요'
  const live = files.filter((f) => f.status !== 'D')
  if (live.some((f) => f.path === p)) return '같은 이름의 파일이 있어요'
  if (live.some((f) => f.path.startsWith(p + '/')) || folders.includes(p)) return '이미 있는 폴더예요'
  return null
}

function NewFolderDialog({ dir = '', files, folders, onClose, onCreated }) {
  const [path, setPath] = useState(dir ? dir + '/' : '')
  const [error, setError] = useState('')
  const submit = (e) => {
    e.preventDefault()
    const msg = folderPathError(path, files, folders)
    if (msg) {
      setError(msg)
      return
    }
    onCreated(path.trim().replace(/^\/+|\/+$/g, ''))
  }
  return (
    <Modal title="새 폴더" onClose={onClose}
      footer={(
        <>
          <button type="button" className="btn" onClick={onClose}>취소</button>
          <button type="submit" form="new-folder" className="btn btn-primary" disabled={!path.trim()}>만들고 파일 추가</button>
        </>
      )}>
      <form id="new-folder" onSubmit={submit}>
        <label className="field">
          <span>폴더 경로 (안쪽 폴더는 / 로 나눠요)</span>
          <input className="input" value={path} onChange={(e) => { setPath(e.target.value); setError('') }} placeholder="폴더 경로" maxLength={300}
            ref={caretAtEnd} />
        </label>
        <p className="muted small">빈 폴더는 내 화면에만 보이고 커밋되지 않아요. 안에 파일을 만들면 그 파일과 함께 GitHub 에 올라가요.</p>
        {error && <p className="bad small" role="alert">{error}</p>}
      </form>
    </Modal>
  )
}

/** 창이 열릴 때 한 번: 입력칸에 포커스, 커서는 미리 채운 폴더 경로 뒤로 */
function caretAtEnd(el) {
  if (el && !el.dataset.focused) {
    el.dataset.focused = '1'
    el.focus()
    el.setSelectionRange(el.value.length, el.value.length)
  }
}

function readFolders(key) {
  try {
    const v = JSON.parse(safeGet(key) || '[]')
    return Array.isArray(v) ? v.filter((d) => typeof d === 'string') : []
  } catch {
    return []
  }
}

/** 폴더 지우기: 안의 파일(하위 폴더 포함)을 모두 지워요. 파일이 없는 빈 폴더면 화면에서만 없애요 */
function DeleteFolderDialog({ folder, files, onClose, onDone }) {
  const [busy, setBusy] = useState(false)
  const [progress, setProgress] = useState(0)
  const onlyNew = files.every((f) => f.status === 'A')
  const run = async () => {
    setBusy(true)
    const removed = []
    try {
      for (const f of files) {
        await api(`/api/code/docs/${f.id}`, { method: 'DELETE' })
        removed.push(f.id)
        setProgress(removed.length)
      }
      onDone(removed, null)
    } catch (e) {
      onDone(removed, `${removed.length}개를 삭제하고 멈췄어요: ${e.message}`)
    }
  }
  return (
    <Modal title="폴더를 지울까요?" onClose={() => !busy && onClose()}
      footer={(
        <>
          <button type="button" className="btn" onClick={onClose} disabled={busy}>취소</button>
          <button type="button" className="btn btn-danger-solid" onClick={run} disabled={busy}>
            {busy ? `삭제하는 중… ${progress}/${files.length}` : files.length ? `파일 ${files.length}개와 함께 삭제` : '삭제'}
          </button>
        </>
      )}>
      <p><b>{folder}/</b></p>
      {files.length > 0 ? (
        <>
          <ul className="code-del-list" aria-label="지울 파일">
            {files.slice(0, 8).map((f) => <li key={f.id}>{f.path.slice(folder.length + 1)}</li>)}
            {files.length > 8 && <li className="muted">외 {files.length - 8}개</li>}
          </ul>
          <p className="muted small">
            {onlyNew ? 'GitHub 에 아직 없는 새 파일이라 바로 지워져요.' : '커밋하면 GitHub 에서도 지워져요. 커밋 전까지는 같은 이름으로 다시 만들면 되살릴 수 있어요.'}
          </p>
        </>
      ) : <p className="muted small">빈 폴더예요. 내 화면에서만 없어져요.</p>}
    </Modal>
  )
}

function RenameDialog({ file, onClose, onDone }) {
  const [path, setPath] = useState(file.path)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const lock = useRef(false) // Enter 를 두 번 눌러도 한 번만
  const submit = async (e) => {
    e.preventDefault()
    if (lock.current || !path.trim() || path === file.path) return
    lock.current = true
    setBusy(true)
    try {
      onDone(await api(`/api/code/docs/${file.id}`, { method: 'PATCH', body: JSON.stringify({ path }) }))
    } catch (err) {
      setError(err.message)
    } finally {
      lock.current = false
      setBusy(false)
    }
  }
  return (
    <Modal title="이름 바꾸기" onClose={onClose}
      footer={(
        <>
          <button type="button" className="btn" onClick={onClose}>취소</button>
          <button type="submit" form="rename-file" className="btn btn-primary" disabled={busy || !path.trim() || path === file.path}>{busy ? '바꾸는 중…' : '바꾸기'}</button>
        </>
      )}>
      <form id="rename-file" onSubmit={submit}>
        <label className="field">
          <span>새 경로</span>
          <input className="input" value={path} onChange={(e) => setPath(e.target.value)} maxLength={400} />
        </label>
        {error && <p className="bad small" role="alert">{error}</p>}
      </form>
    </Modal>
  )
}

function safeGet(key) {
  try { return localStorage.getItem(key) } catch { return null }
}

function safeSet(key, value) {
  try { localStorage.setItem(key, value) } catch { /* 저장이 막혀도 괜찮아요 */ }
}

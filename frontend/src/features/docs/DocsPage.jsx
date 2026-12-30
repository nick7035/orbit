import { Suspense, lazy, useEffect, useRef, useState } from 'react'
import { Link, Navigate, useLocation, useNavigate } from 'react-router-dom'
import { post } from '../../api.js'
import { askConfirm } from '../../components/AskDialog.jsx'
import { getLoginUser } from '../../auth.js'
import { useWorkspace } from '../../components/AppShell.jsx'
import FileTypeIcon from '../../components/FileTypeIcon.jsx'
import Icon from '../../components/Icon.jsx'
import { leftoverDrafts } from '../../lib/docDrafts.js'
import { splitKeys } from '../../lib/marquee.js'
import useMarquee from '../../lib/useMarquee.js'
import { ago } from '../cloud/CloudPage.jsx'
import { isUploadDrag } from '../cloud/useCloud.jsx'
import { DocRow, MoveDocs, useDocMenu, useStars } from './DocMenu.jsx'
import { readDocFile } from './docUpload.js'
import { RecentDocs, StartPanel, useDocs, useNewDoc } from './DocSide.jsx'
import { titleOf } from './docName.js'
import { docMoved } from './docSaver.js'
import './docs.css'

// 편집기가 커서 문서를 열 때만 받아요
const DocPage = lazy(() => import('./DocPage.jsx').catch(() => ({ default: DocLoadFailed })))

function DocLoadFailed() {
  return (
    <div className="empty">
      <p>편집기를 불러오지 못했어요. 새로고침해 주세요.</p>
      <button type="button" className="btn btn-primary" onClick={() => window.location.reload()}>새로고침</button>
    </div>
  )
}

/** 개인 공간의 문서. fileId 가 없으면 목록, 있으면 그 문서 */
export default function DocsPage({ teamId, fileId }) {
  const { teams, teamsError, reloadTeams } = useWorkspace()
  const team = teams?.find((t) => t.id === teamId)
  if (!team && teamsError) {
    return (
      <div className="empty" role="alert">
        <p>개인 공간을 불러오지 못했어요. {teamsError}</p>
        <button type="button" className="btn btn-primary" onClick={() => reloadTeams()}>다시 시도</button>
      </div>
    )
  }
  if (!team) return <p className="docs-wait muted" role="status">불러오는 중…</p>
  // 문서는 개인 공간에만 있어요. 일반 팀이면 같은 파일이 있는 클라우드로
  if (!team.personal) return <Navigate to={`/teams/${teamId}/cloud`} replace />
  if (fileId && !/^[1-9]\d{0,15}$/.test(fileId)) return <Navigate to={`/teams/${teamId}/docs`} replace />
  return <Documents key={`${teamId}-${!!fileId}`} teamId={teamId} fileId={Number(fileId) || null} />
}

function Documents({ teamId, fileId }) {
  const [query, setQuery] = useState('')
  const active = useRef(null)
  const stars = useStars(teamId)
  const docs = useDocs(teamId, query, fileId)
  const menu = useDocMenu(teamId, fileId, active, docs, stars)
  const shared = { teamId, menu, docs, query, setQuery }
  if (!fileId) return <DocList {...shared} />
  return (
    <div className="docs-body">
      {menu.dialogs}
      <RecentDocs {...shared} />
      <div className="docs-main">
        {menu.error && <p className="error-banner" role="alert">{menu.error}</p>}
        <Suspense fallback={<p className="docs-wait muted" role="status">문서를 여는 중…</p>}>
          <DocPage key={fileId} ref={active} teamId={teamId} fileId={fileId} menu={menu} />
        </Suspense>
      </div>
    </div>
  )
}

function DocList({ teamId, menu, docs, query, setQuery }) {
  const navigate = useNavigate()
  const location = useLocation()
  const { page, loadMore, more, reload } = docs
  const { create, making, error: makeError } = useNewDoc(teamId)
  const [drafts, setDrafts] = useState([])
  const [uploading, setUploading] = useState(false)
  const [result, setResult] = useState(null)
  const [drag, setDrag] = useState(false)
  const input = useRef(null)
  const alive = useRef(false)
  const error = menu.error || docs.error || makeError

  useEffect(() => {
    alive.current = true
    if (location.state) navigate('.', { replace: true, state: null })
    return () => { alive.current = false }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  useEffect(() => {
    let alive = true
    leftoverDrafts(getLoginUser()?.id).then((found) => {
      if (alive) setDrafts(found.filter((d) => d.teamId === teamId))
    })
    return () => { alive = false }
  }, [teamId, menu.trashed])

  const upload = async (files) => {
    if (!files.length || uploading) return
    setUploading(true)
    setResult(null)
    const errors = []
    let count = 0
    for (const file of files) {
      try {
        const data = await readDocFile(file)
        const doc = await post(`/api/teams/${teamId}/documents`, data)
        count++
        if (files.length === 1 && alive.current) navigate(`/teams/${teamId}/docs/${doc.fileId}`)
      } catch (e) {
        errors.push(e.message.startsWith(file.name) ? e.message : `${file.name} · ${e.message}`)
      }
    }
    if (!alive.current) return
    setUploading(false)
    if (files.length === 1 && count) return
    setResult({ count, errors })
    if (count) reload()
  }

  const newButton = (
    <div className="docs-actions">
      <button type="button" className="btn" onClick={() => input.current.click()} disabled={uploading || making}>
        {uploading ? '올리는 중…' : '올리기'}
      </button>
      <button type="button" className="btn btn-primary" onClick={() => create()} disabled={making || uploading}>
        <Icon name="plus" size={15} /> {making ? '만드는 중…' : '새 문서'}
      </button>
    </div>
  )
  const items = page?.items
  const blank = items?.length === 0 && !page.next && !page.q

  // 여러 개 고르기 (가운데 목록만)
  const [picked, setPicked] = useState(() => new Set())
  const [notice, setNotice] = useState('')
  const [working, setWorking] = useState(false)
  const [moving, setMoving] = useState(null) // { list, folders }
  const pickedDocs = (items ?? []).filter((d) => picked.has(d.id))
  const toggle = (id) => setPicked((s) => {
    const n = new Set(s)
    if (n.has(id)) n.delete(id)
    else n.add(id)
    return n
  })
  useEffect(() => { setPicked(new Set()); setNotice('') }, [query])
  // 목록에서 사라진 문서는 고른 것에서도 빼요
  useEffect(() => {
    setPicked((s) => {
      const next = new Set([...s].filter((id) => items?.some((d) => d.id === id)))
      return next.size === s.size ? s : next
    })
  }, [items])
  useEffect(() => {
    if (!picked.size) return undefined
    const onKey = (e) => {
      if (e.key === 'Escape' && !document.querySelector('.modal, .ctx-menu')) setPicked(new Set())
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [picked.size])
  // 문서 줄과 그 둘레의 빈 곳에서만 시작해요 (오류 문구 · 안내 · 제목의 글은 끌어서 복사할 수 있게)
  const marquee = useMarquee({
    canStart: (target) => target.matches('.docs-scroll, .docs-list')
      || !!target.closest('.docs-rows') && !target.closest('button, input, label'),
    current: () => [...picked].map((id) => `file:${id}`),
    onPick: (keys) => {
      const next = splitKeys(keys).file
      setPicked((s) => (s.size === next.size && [...s].every((id) => next.has(id)) ? s : next))
    },
  })
  const trashPicked = async () => {
    const list = pickedDocs
    if (!(await askConfirm({ title: `문서 ${list.length}개를 삭제할까요?`, description: '휴지통으로 옮겨요.', confirmText: '삭제', danger: true }))) return
    setWorking(true)
    setNotice('')
    const failed = await menu.trashMany(list)
    if (!alive.current) return
    setWorking(false)
    setPicked(new Set(failed))
    if (failed.length) setNotice(`${failed.length}개는 삭제하지 못했어요. 고른 채로 두었어요.`)
  }
  const movePicked = async () => {
    const list = pickedDocs.filter((d) => !d.fixedName)
    const fixed = pickedDocs.length - list.length
    setNotice(fixed ? `이름이 정해진 문서 ${fixed}개는 옮길 수 없어서 뺐어요.` : '')
    if (!list.length) return
    try {
      const folders = await menu.loadFolders()
      if (alive.current) setMoving({ list, folders })
    } catch (e) {
      if (alive.current) setNotice(e.message)
    }
  }

  return (
    <div className={`docs-body${drag ? ' is-drop' : ''}`}
      onDragOver={(e) => {
        if (!isUploadDrag(e)) return
        e.preventDefault()
        e.dataTransfer.dropEffect = uploading ? 'none' : 'copy'
        setDrag(!uploading)
      }}
      onDragLeave={(e) => { if (!e.currentTarget.contains(e.relatedTarget)) setDrag(false) }}
      onDrop={(e) => {
        if (!isUploadDrag(e)) return
        e.preventDefault()
        setDrag(false)
        upload([...e.dataTransfer.files])
      }}>
      {menu.dialogs}
      <input hidden type="file" multiple accept=".md" ref={input} onChange={(e) => {
        upload([...e.target.files])
        e.target.value = ''
      }} />
      {moving && <MoveDocs {...moving} path={menu.folderPath} onMove={(id, fields) => { docMoved(id, fields); menu.change(id, fields) }}
        onDone={(failed, message) => { setPicked(new Set(failed)); if (message) setNotice(message) }} onClose={() => setMoving(null)} />}
      <div className="docs-scroll" onPointerDown={marquee}>
        <div className="docs-list">
          <header className="docs-head">
            <h1>문서</h1>
            {!blank && newButton}
          </header>
          {error && <p className="error-banner" role="alert">{error}</p>}
          {notice && <p className="error-banner" role="alert">{notice}</p>}
          {menu.undo}
          {drag && <p className="docs-note" role="status">.md 파일을 여기에 놓아 주세요</p>}
          {result && (
            <div className="docs-note" role="status">
              <span>
                {result.count > 0 && `${result.count}개를 올렸어요`}
                {result.errors.length > 0 && <span className="bad" role="alert">{result.count > 0 && '\n'}{result.errors.join('\n')}</span>}
              </span>
              <button type="button" className="icon-btn" aria-label="안내 닫기" onClick={() => setResult(null)}><Icon name="close" size={14} /></button>
            </div>
          )}
          {drafts.length > 0 && (
            <section className="docs-note is-stack" aria-label="저장하지 못한 글">
              <b>저장하지 못한 글이 이 PC 에 있어요</b>
              {drafts.map((d) => (
                <Link key={d.key} to={`/teams/${teamId}/docs/${d.fileId}`}>{titleOf(d.name)} <span className="muted">{ago(new Date(d.at).toISOString())}</span></Link>
              ))}
            </section>
          )}
          {blank ? (
            <div className="empty">
              <Icon name="note" size={32} />
              <p>첫 문서를 써 보세요.<br /><span className="muted">클라우드의 문서 폴더에 .md 파일로 저장돼서 AI 도구도 그대로 읽을 수 있어요.</span></p>
              {newButton}
            </div>
          ) : (
            <>
              {/* 고르는 중에는 찾기 칸 자리에 막대를 둬요. 목록이 밀리면 끌던 네모가 어긋나요 */}
              {picked.size > 0 ? (
                <div className="docs-bulk" role="toolbar" aria-label="선택한 문서">
                  <b className="num">{picked.size}개 고름</b>
                  <button type="button" className="btn btn-ghost btn-sm" onClick={movePicked} disabled={working}><Icon name="folder" size={14} /> 옮기기</button>
                  <button type="button" className="btn btn-ghost btn-sm" onClick={trashPicked} disabled={working}><Icon name="trash" size={14} /> 삭제</button>
                  <button type="button" className="btn btn-ghost btn-sm" onClick={() => setPicked(new Set())} disabled={working}><Icon name="close" size={14} /> 풀기</button>
                </div>
              ) : (
                <input type="search" className="input docs-search" value={query} onChange={(e) => setQuery(e.target.value)}
                  placeholder="이름으로 찾기" aria-label="문서 이름으로 찾기" />
              )}
              {!items && !error && <p className="muted" role="status">불러오는 중…</p>}
              {items?.length === 0 && !page.next && <p className="empty">찾는 문서가 없어요.</p>}
              {items?.length > 0 && (
                <ul className="docs-rows">
                  {items.map((d) => (
                    <DocRow key={d.id} doc={d} menu={menu} select={{ picked: picked.has(d.id), toggle: () => toggle(d.id) }}>
                      <FileTypeIcon name={d.name} size={26} />
                      <span className="docs-row-name">{titleOf(d.name)}</span>
                      <span className="docs-row-folder muted">{d.folderName ?? ''}</span>
                      <span className="docs-row-time muted num">{ago(d.updatedAt)}</span>
                    </DocRow>
                  ))}
                </ul>
              )}
              {page?.next && <button type="button" className="btn docs-more" onClick={loadMore} disabled={more}>{more ? '불러오는 중…' : '더 보기'}</button>}
            </>
          )}
        </div>
      </div>
      <StartPanel teamId={teamId} menu={menu} uploading={uploading} />
    </div>
  )
}

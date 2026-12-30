import { useCallback, useEffect, useImperativeHandle, useRef, useState, useSyncExternalStore } from 'react'
import { Link, useLocation, useNavigate } from 'react-router-dom'
import { get, patch, post } from '../../api.js'
import { getLoginUser } from '../../auth.js'
import { askConfirm } from '../../components/AskDialog.jsx'
import ContextMenu from '../../components/ContextMenu.jsx'
import Icon from '../../components/Icon.jsx'
import { leftoverDrafts, removeDraft } from '../../lib/docDrafts.js'
import { ago } from '../cloud/CloudPage.jsx'
import DocEditor from './DocEditor.jsx'
import DocHistory from './DocHistory.jsx'
import WideScroll from './WideScroll.jsx'
import { openDocImages } from './docImages.js'
import { downloadDoc, trashDoc } from './DocMenu.jsx'
import { saveText, titleOf, titleProblem } from './docName.js'
import { openDocTasks } from './docTasks.js'
import { docMoved, flushDoc, openDocSaver, saveDraftAsNew, settleDoc } from './docSaver.js'

const READ_ONLY = {
  TOO_LARGE: '문서가 너무 커서 여기서 열 수 없어요. 내려받아서 열어 주세요.',
  NOT_UTF8: 'UTF-8 이 아닌 글이라 보기만 돼요. 고치면 글자가 깨질 수 있어요.',
  MIXED_NEWLINES: '줄바꿈 방식이 섞인 글이라 보기만 돼요. 고치면 원래 글이 바뀔 수 있어요.',
  TRASHED: '휴지통에 있는 문서예요.',
}
const IDLE = { status: 'saved', error: null, draftFailed: false }
const noSubscribe = () => () => {}

/** 문서 한 개. 주소의 문서가 바뀌면 key 로 새로 만들어요 (DocsPage) */
export default function DocPage({ teamId, fileId, ref, menu }) {
  const navigate = useNavigate()
  const location = useLocation()
  const [fresh] = useState(() => !!location.state?.fresh) // 방금 만든 문서면 제목부터 쓰게
  const [doc, setDoc] = useState(null) // { name, folderId, reason }
  const [failed, setFailed] = useState(null) // 못 연 까닭
  const [saver, setSaver] = useState(null)
  const [draft, setDraft] = useState(null) // 이 PC 에 남은 글
  const [note, setNote] = useState(null) // { text, to?, linkText? }
  const [history, setHistory] = useState(false)
  const [side, setSide] = useState(null) // 오른쪽 도구가 들어갈 자리
  const [round, setRound] = useState(0) // 다시 열기
  const editor = useRef(null)
  const [images] = useState(() => openDocImages(teamId))
  const pending = useRef(null)
  const titleRef = useRef('')
  titleRef.current = titleOf(doc?.name)
  const [tasks] = useState(() => ({ teamId, sendTask: openDocTasks(teamId, fileId, () => titleRef.current) }))
  const [canImage, setCanImage] = useState(false)
  const saverRef = useRef(null)
  const state = useSyncExternalStore(saver?.subscribe ?? noSubscribe, saver?.getState ?? (() => IDLE))

  /** 저장기를 붙이고 글을 열어요. draftText 가 있으면 그 글을 이어서 써요 */
  const show = useCallback((file, draftText) => {
    images.folderId = file.folderId ?? null
    saverRef.current?.stop({ keep: true })
    saverRef.current = null
    let reason = file.reason
    if (file.text != null || draftText != null) {
      const opened = editor.current.load(draftText ?? file.text)
      reason ??= opened
    }
    if (!reason) {
      saverRef.current = openDocSaver(file, { teamId })
      if (draftText != null) saverRef.current.change(() => draftText)
    }
    setSaver(saverRef.current)
    setDoc({ name: file.name, folderId: file.folderId, fixedName: file.fixedName, reason, empty: file.text == null && draftText == null })
  }, [teamId, images])

  useEffect(() => {
    let alive = true
    const open = async () => {
      setFailed(null)
      setDoc(null)
      await settleDoc(fileId) // 방금 떠난 문서로 돌아왔으면 보내던 저장부터 끝내요
      const [file, error] = await get(`/api/files/${fileId}/text`).then((f) => [f], (e) => [null, e])
      const left = await leftoverDrafts(getLoginUser()?.id, fileId)
      if (!alive) return
      // 서버의 글과 같으면 이미 저장된 거예요
      left.filter((d) => d.text === file?.text).forEach((d) => removeDraft(d.key))
      setDraft(left.find((d) => d.text !== file?.text) ?? null)
      if (error) setFailed(error)
      else show(file)
    }
    open()
    return () => {
      alive = false
      saverRef.current?.leave()
      saverRef.current = null
      setSaver(null)
    }
  }, [fileId, round, show])

  // 발사 폴더의 문서에는 그림을 못 넣어서 메뉴에서 빼요
  const folderId = doc?.folderId
  useEffect(() => {
    if (folderId === undefined) return undefined
    let alive = true
    images.whyNot().then((why) => { if (alive) setCanImage(!why) }, () => {})
    return () => { alive = false }
  }, [images, folderId])

  // 새로 고쳐도 제목 칸으로 다시 가지 않게
  useEffect(() => {
    if (location.state?.fresh) navigate('.', { replace: true, state: null })
  }, [location.state, navigate])

  // 창으로 돌아왔을 때 다른 곳에서 고친 글이 있으면, 내가 고친 것이 없을 때만 새 글로 바꿔요
  useEffect(() => {
    if (!saver) return undefined
    const back = async () => {
      const now = await saver.checkRemote().catch(() => null)
      if (!now || editor.current?.busy() || saverRef.current !== saver) return
      if (now.reason) setRound((n) => n + 1) // 휴지통으로 갔거나 너무 커졌어요
      else {
        const changed = saver.rebase(now)
        if (!changed) return
        images.folderId = now.folderId ?? null
        // 이름이나 폴더만 바뀌었으면 글은 다시 열지 않아요. 되돌리기 기록과 커서가 사라져요
        const reason = changed === 'moved' ? null : editor.current.load(now.text)
        setDoc((d) => ({ ...d, name: now.name, folderId: now.folderId, fixedName: now.fixedName, reason }))
      }
    }
    const leave = () => saver.flush()
    const key = (e) => {
      if ((e.ctrlKey || e.metaKey) && !e.altKey && e.code === 'KeyS') {
        e.preventDefault()
        saver.flush()
      }
    }
    window.addEventListener('focus', back)
    window.addEventListener('blur', leave)
    window.addEventListener('keydown', key)
    return () => {
      window.removeEventListener('focus', back)
      window.removeEventListener('blur', leave)
      window.removeEventListener('keydown', key)
    }
  }, [saver, images])

  const onOpenLink = (href) => {
    if (href.startsWith('/')) navigate(href)
    else window.open(href, '_blank', 'noopener,noreferrer')
  }

  const continueDraft = async () => {
    await saver?.flush() // 띠를 두고 먼저 쓴 글이 있으면 그것부터 저장해요
    // 그사이 다른 곳에서 고쳤을 수 있어요. 남은 글이 시작한 때를 기준으로 저장해서 겹치면 물어보게 해요
    show({ fileId, name: doc.name, folderId: doc.folderId, fixedName: doc.fixedName, reason: null, text: null, hash: draft.baseHash }, draft.text)
    // 새 자리에 옮겨 적은 다음에만 지워요
    if (saverRef.current?.keepDraft()) removeDraft(draft.key)
    setDraft(null)
  }
  const dropDraft = async () => {
    if (!(await askConfirm({ title: '저장하지 못한 글을 버릴까요?', description: '버린 글은 되돌릴 수 없어요.', confirmText: '버리기', danger: true }))) return
    removeDraft(draft.key)
    setDraft(null)
  }
  const openNew = (made) => navigate(`/teams/${teamId}/docs/${made.fileId}`, { replace: true })

  const renamed = ({ name, folderId = null }) => {
    docMoved(fileId, { name, folderId })
    setDoc((d) => d && { ...d, name, folderId })
    menu.change(fileId, { name, folderId })
  }

  useImperativeHandle(ref, () => !doc || failed ? null : {
    doc, renamed, pending,
    download: async () => {
      await pending.current
      await downloadDoc(fileId)
    },
    trash: async () => {
      const name = await pending.current ?? doc.name
      await trashDoc(fileId)
      menu.deleted({ id: fileId, name })
    },
    move: async (apply) => {
      await pending.current
      if (editor.current?.busy()) throw new Error('그림을 다 올린 뒤 옮겨 주세요.')
      if (await flushDoc(fileId)) throw new Error('아직 저장하지 못한 글이 있어요. 저장한 뒤 옮겨 주세요.')
      await apply()
      images.forget()
      setCanImage(false)
      setRound((n) => n + 1)
    },
  })

  if (failed) {
    return (
      <div className="docs-scroll">
        <div className="empty">
          <p>{failed.status === 404 ? '지워졌거나 없는 문서예요.' : failed.message}</p>
          {draft && failed.status === 404 && (
            <>
              <p className="muted">이 PC 에 저장하지 못한 글이 남아 있어요.</p>
              <Doing label="새 문서로 저장" primary run={async () => openNew(await saveDraftAsNew(draft))} />
              <button type="button" className="btn btn-ghost" onClick={dropDraft}>버리기</button>
            </>
          )}
          {failed.status !== 404 && <button type="button" className="btn btn-primary" onClick={() => setRound((n) => n + 1)}>다시 열기</button>}
          <Link className="btn" to={`/teams/${teamId}/docs`}>문서 목록</Link>
        </div>
      </div>
    )
  }

  const locked = !saver || state.status === 'resolving' || state.status === 'stopped'
  return (
    <>
      <TopBar teamId={teamId} fileId={fileId} doc={doc} saver={saver} state={state}
        onHistory={() => saver ? saver.flush().then(() => setHistory(true)) : setHistory(true)} actions={menu} />
      <div className="docs-row">
        <div className="docs-scroll">
          <article className="doc-page" aria-busy={!doc}>
            {!doc && <p className="muted" role="status">문서를 여는 중…</p>}
            <Banners doc={doc} state={state} saver={saver} draft={draft} note={note}
              actions={{
                continueDraft, dropDraft, openNew, closeNote: () => setNote(null),
                reopen: () => setRound((n) => n + 1),
                restoreFile: () => post(`/api/files/${fileId}/restore`),
                takeTheirs: async () => {
                  const { mine, theirs } = await saver.takeTheirs()
                  if (theirs.reason) setRound((n) => n + 1)
                  else {
                    images.folderId = theirs.folderId ?? null
                    const reason = editor.current.load(theirs.text)
                    setDoc((d) => ({ ...d, name: theirs.name, folderId: theirs.folderId, fixedName: theirs.fixedName, reason }))
                  }
                  setNote({ text: `내 글은 ‘${titleOf(mine.name)}’ 문서로 저장했어요`, to: `/teams/${teamId}/docs/${mine.fileId}`, linkText: '열기' })
                },
              }} />
            {doc && (
              <Title doc={doc} fileId={fileId} fresh={fresh} locked={!saver} onDone={() => editor.current?.focus()}
                pending={pending} onRenamed={renamed} />
            )}
            <div hidden={!doc || doc.empty}>
              {/* 같은 글도 새 폴더에서 그림을 다시 찾아요 */}
              <DocEditor key={round} ref={editor} editable={!locked && !doc?.reason} side={side} onOpenLink={onOpenLink}
                onChange={(make) => saverRef.current?.change(make)}
                images={images} canImage={canImage} tasks={tasks} onNote={(n) => setNote(typeof n === 'string' ? { text: n } : n)} />
            </div>
          </article>
          <WideScroll />
        </div>
        <aside className="docs-side is-right" aria-label="문서 도구" ref={setSide} />
      </div>
      {history && (
        <DocHistory fileId={fileId} images={images} canRestore={!!saver} onClose={() => setHistory(false)}
          onRestore={async (text) => {
            if (state.status !== 'saved') throw new Error('지금 글이 저장된 다음에 되돌릴 수 있어요.')
            await saver.restore(text)
            const reason = editor.current.load(text)
            setDoc((d) => ({ ...d, reason }))
          }} />
      )}
    </>
  )
}

/** 누르는 동안 막고, 안 되면 옆에 까닭을 보여 주는 버튼 */
function Doing({ label, run, primary }) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const alive = useRef(true)
  useEffect(() => {
    alive.current = true
    return () => { alive.current = false }
  }, [])
  const click = async () => {
    setBusy(true)
    setError('')
    try {
      await run()
    } catch (e) {
      if (alive.current) setError(e.message)
    } finally {
      if (alive.current) setBusy(false)
    }
  }
  return (
    <>
      <button type="button" className={`btn btn-sm${primary ? ' btn-primary' : ''}`} onClick={click} disabled={busy}>{busy ? '처리하는 중…' : label}</button>
      {error && <span className="bad small" role="alert">{error}</span>}
    </>
  )
}

const Banner = ({ children, buttons, float }) => (
  <div className={`docs-note${float ? ' is-float' : ''}`} role="status"><span>{children}</span>{buttons}</div>
)

function Banners({ doc, state, saver, draft, note, actions }) {
  const { status, error } = state
  return (
    <>
      {note && (
        <Banner float buttons={<>
          {note.to && <Link className="btn btn-sm" to={note.to}>{note.linkText}</Link>}
          <button type="button" className="icon-btn" aria-label="안내 닫기" onClick={actions.closeNote}><Icon name="close" size={14} /></button>
        </>}>{note.text}</Banner>
      )}
      {doc && draft && (
        <Banner buttons={<>
          {(!doc.reason) && <button type="button" className="btn btn-sm btn-primary" onClick={actions.continueDraft}>이어서 쓰기</button>}
          {doc.reason && <Doing label="새 문서로 저장" primary run={async () => actions.openNew(await saveDraftAsNew(draft))} />}
          <button type="button" className="btn btn-sm" onClick={actions.dropDraft}>버리기</button>
        </>}>저장하지 못한 글이 이 PC 에 있어요 ({ago(new Date(draft.at).toISOString())})</Banner>
      )}
      {doc?.reason && (
        <Banner buttons={doc.reason === 'TRASHED' && (
          <Doing label="되돌리고 쓰기" primary run={async () => { await actions.restoreFile(); actions.reopen() }} />
        )}>{READ_ONLY[doc.reason] ?? '보기만 되는 문서예요.'}</Banner>
      )}
      {(status === 'conflict' || (status === 'resolving' && error?.code === 'DOC_CHANGED')) && (
        <Banner buttons={<>
          <Doing label="내 글로 저장" primary run={() => saver.resolveMine()} />
          <Doing label="저쪽 글 보기" run={actions.takeTheirs} />
        </>}>
          다른 창에서 이 문서를 고쳤어요. 어느 쪽을 골라도 두 글이 다 남아요: ‘내 글로 저장’은 저쪽 글을 버전 기록에, ‘저쪽 글 보기’는 내 글을 새 문서로 남겨요.
        </Banner>
      )}
      {(status === 'blocked' || (status === 'resolving' && error && error.code !== 'DOC_CHANGED')) && <Blocked error={error} saver={saver} actions={actions} />}
      {state.draftFailed && status !== 'saved' && (
        <Banner>이 PC 에도 글을 둘 자리가 없어요. 저장될 때까지 이 창을 닫지 마세요.</Banner>
      )}
    </>
  )
}

function Blocked({ error, saver, actions }) {
  if (error.code === 'DOC_TRASHED') {
    return (
      <Banner buttons={<Doing label="되돌리고 계속 쓰기" primary run={async () => { await actions.restoreFile(); await saver.resume() }} />}>
        이 문서가 휴지통에 있어요. 쓴 글은 이 PC 에 남아 있어요.
      </Banner>
    )
  }
  if (error.status === 404) {
    return (
      <Banner buttons={<Doing label="새 문서로 저장" primary run={async () => actions.openNew(await saver.saveAsNew())} />}>
        지워진 문서예요. 쓴 글은 이 PC 에 남아 있어요.
      </Banner>
    )
  }
  if (error.code === 'DOC_UNSAFE') return <Banner>방금 고친 모양은 Markdown 으로 쓸 수 없어서 저장하지 못했어요. 되돌리기(Ctrl+Z)를 하거나 다르게 고쳐 주세요. 쓴 글은 이 PC 에 남아 있어요.</Banner>
  if (error.status === 413) return <Banner>문서가 너무 커요 (512KB 까지). 문서를 나눠 주세요. 쓴 글은 이 PC 에 남아 있어요.</Banner>
  return <Banner buttons={<Doing label="다시 저장" run={() => saver.resume()} />}>저장하지 못했어요. {error.message} 쓴 글은 이 PC 에 남아 있어요.</Banner>
}

/** 큰 제목 = 파일 이름 (.md 는 안 보여요). 칸을 떠나거나 Enter 를 누르면 바꿔요 */
function Title({ doc, fileId, fresh, locked, onDone, pending, onRenamed }) {
  const shown = titleOf(doc.name)
  const [value, setValue] = useState(shown)
  const [error, setError] = useState('')
  const input = useRef(null)
  const fixed = doc.fixedName
  const problem = titleProblem(value)

  useEffect(() => {
    if (fresh && shown.startsWith('제목 없음')) input.current?.select()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  // 이름이 바뀌면 따라가요. 그사이 더 쓴 제목은 그대로 둬요
  const last = useRef(shown)
  const sent = useRef(null)
  const busy = useRef(null) // 보내는 중인 제목. Ctrl+S 다음에 칸을 떠나도 한 번만 보내요
  useEffect(() => {
    const known = [last.current, sent.current]
    last.current = shown
    setValue((v) => (known.includes(v.trim()) ? shown : v))
  }, [shown])

  const changed = !problem && value.trim() !== '' && value.trim() !== shown
  useEffect(() => {
    if (!changed) return undefined
    const stay = (e) => e.preventDefault()
    window.addEventListener('beforeunload', stay)
    return () => window.removeEventListener('beforeunload', stay)
  }, [changed])

  // 뒤로 가기로 나가면 칸을 떠나는 신호(onBlur)가 안 와요. 그때도 고친 제목을 저장해요
  const leaving = useRef(null)
  leaving.current = changed && !locked && !fixed ? value.trim() : null
  useEffect(() => () => {
    if (leaving.current && leaving.current !== sent.current) patch(`/api/files/${fileId}`, { name: `${leaving.current}.md` }).catch(() => {})
  }, [fileId])

  const save = () => {
    const title = value.trim()
    if (problem || title === shown || title === busy.current) return
    if (!title) {
      setValue(shown)
      return
    }
    sent.current = title
    busy.current = title
    const request = Promise.resolve(pending.current)
      .then(() => patch(`/api/files/${fileId}`, { name: `${title}.md` }))
    pending.current = request.then((file) => {
      setError('')
      onRenamed(file)
      return file.name
    }, (e) => {
      setError(e.status === 409 ? '같은 이름의 문서가 있어요' : e.message)
    }).finally(() => {
      if (busy.current === title) {
        busy.current = null
        pending.current = null
      }
    })
  }
  return (
    <div className="doc-title">
      <input ref={input} value={value} aria-label="문서 제목" placeholder="제목 없음" readOnly={locked || fixed}
        title={fixed ? 'AI 도구로 시작할 때 이 이름으로 찾아서 바꿀 수 없어요' : undefined}
        aria-invalid={!!(problem || error)} aria-describedby={problem || error ? 'doc-title-error' : undefined}
        onChange={(e) => { sent.current = null; setValue(e.target.value); setError('') }} onBlur={save}
        onKeyDown={(e) => {
          if ((e.ctrlKey || e.metaKey) && e.code === 'KeyS') save() // 본문은 DocPage 가 저장해요
          if (e.key !== 'Enter' || e.nativeEvent.isComposing) return
          e.preventDefault()
          onDone() // 칸을 떠나면서(onBlur) 저장돼요
        }} />
      {(problem || error) && <p id="doc-title-error" className="bad small" role="alert">{problem ?? error}</p>}
    </div>
  )
}

function TopBar({ teamId, fileId, doc, saver, state, onHistory, actions }) {
  const [menu, setMenu] = useState(null)
  const starred = actions.stars.has(fileId)
  const row = { id: fileId, ...doc }
  const trashed = doc?.reason === 'TRASHED'
  const open = (e) => {
    const r = e.currentTarget.getBoundingClientRect()
    const choices = actions.items(row)
    const item = (key) => choices.find((it) => it.key === key)
    const items = [
      { key: 'history', label: '버전 기록', icon: 'history', onSelect: onHistory },
      item('move'), item('download'), item('cloud'), { divider: true },
      { ...item('trash'), label: '휴지통으로' },
    ]
    setMenu({ x: r.right - 190, y: r.bottom + 4, items })
  }
  return (
    <header className="doc-top">
      <Link className="btn btn-ghost btn-sm" to={`/teams/${teamId}/docs`}><Icon name="arrowLeft" size={15} /> 문서</Link>
      <span className="doc-top-gap" />
      {saver && <span className={`doc-save is-${state.status}`} role="status">{saveText(state.status)}</span>}
      {doc && !trashed && (
        <>
          <button type="button" className="icon-btn" aria-pressed={!!starred} disabled={actions.stars.disabled}
            onClick={() => actions.star(row)}
            aria-label={starred ? '즐겨찾기에서 빼기' : '즐겨찾기'} title={starred ? '즐겨찾기에서 빼기' : '즐겨찾기'}>
            <Icon name="star" size={16} filled={!!starred} />
          </button>
          <button type="button" className="icon-btn" aria-label="더 보기" aria-haspopup="menu" aria-expanded={!!menu}
            onClick={open}>
            <Icon name="more" size={16} filled />
          </button>
        </>
      )}
      {menu && <ContextMenu x={menu.x} y={menu.y} label="문서 메뉴" items={menu.items} onClose={() => setMenu(null)} />}
    </header>
  )
}

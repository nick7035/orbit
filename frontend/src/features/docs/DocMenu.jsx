import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useLocation, useNavigate } from 'react-router-dom'
import { api, del, get, patch, post } from '../../api.js'
import { openContextMenu } from '../../components/AppContextMenu.jsx'
import { askConfirm, useAsk } from '../../components/AskDialog.jsx'
import Icon from '../../components/Icon.jsx'
import MoveDialog from '../cloud/MoveDialog.jsx'
import { docMenuItems } from './docMenuItems.js'
import { titleOf, titleProblem } from './docName.js'
import { docMoved, flushDoc, stopDoc } from './docSaver.js'

export const changeRow = (rows, id, fields) => fields
  ? rows.map((row) => row.id === id ? { ...row, ...fields } : row)
  : rows.filter((row) => row.id !== id)

export function useStars(teamId) {
  const { key } = useLocation()
  const route = useRef(key)
  route.current = key
  const [rows, renderRows] = useState(null)
  const latest = useRef(null)
  const setRows = useCallback((next) => {
    latest.current = next
    renderRows(next)
  }, [])
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const seq = useRef(0)
  const reload = useCallback(async () => {
    const mine = ++seq.current
    const started = route.current
    setRows(null)
    setError('')
    try {
      const found = await get(`/api/teams/${teamId}/documents?favorite=true`)
      if (mine === seq.current) setRows(found.items)
    } catch (e) {
      if (mine === seq.current) setError({ key: started, message: e.message })
    }
  }, [teamId, setRows])
  useEffect(() => { reload() }, [reload])

  const change = (id, fields) => {
    if (!latest.current) reload()
    else {
      seq.current++
      setRows(changeRow(latest.current, id, fields))
    }
  }
  const has = (id) => rows?.some((r) => r.id === id)
  const toggle = async (doc) => {
    const mine = seq.current
    const before = latest.current
    if (!before) return
    const remove = before.some((r) => r.id === doc.id)
    setBusy(true)
    setRows(remove ? changeRow(before, doc.id) : [doc, ...before])
    try {
      await api(`/api/files/${doc.id}/favorite`, { method: remove ? 'DELETE' : 'PUT' })
    } catch (e) {
      if (mine === seq.current) setRows(before)
      throw e
    } finally {
      if (mine !== seq.current) reload()
      setBusy(false)
    }
  }
  return { rows, has, toggle, change, reload, disabled: !rows || busy, error: error.key === key ? error.message : '' }
}

export async function downloadDoc(id) {
  if (await flushDoc(id) && !(await askConfirm({ title: '아직 저장하지 못한 글이 있어요',
    description: '지금 받으면 마지막으로 저장된 글만 들어 있어요. 방금 쓴 글은 빠져요.', confirmText: '저장된 글 받기' }))) return
  const { downloadUrl } = await get(`/api/files/${id}/links`)
  const a = document.createElement('a')
  a.href = downloadUrl
  a.download = ''
  a.click()
}

export async function trashDoc(id) {
  await flushDoc(id)
  await del(`/api/files/${id}`)
  stopDoc(id)
}

const topDocs = (folders) => folders.find((f) => f.parentId == null && f.name === '문서')

async function createFolder(path) {
  try {
    return await post(path, { name: '문서', parentId: null })
  } catch (e) {
    if (e.status !== 409) throw e
    const found = topDocs(await get(path))
    if (!found) throw new Error('문서 폴더를 찾지 못했어요. 다시 시도해 주세요.')
    return found
  }
}

function MoveDoc({ doc, folders, path, onMove, onClose }) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const move = async (folder) => {
    setBusy(true)
    setError('')
    try {
      await onMove(async () => {
        const target = folder === undefined ? await createFolder(path) : folder
        try {
          const file = await patch(`/api/files/${doc.id}`, target ? { folderId: target.id } : { moveToRoot: true })
          return { name: file.name, folderId: target?.id ?? null, folderName: target?.name ?? null }
        } catch (e) {
          if (e.status === 409) throw new Error('그 폴더에 같은 이름의 문서가 있어요. 이름을 바꾼 뒤 옮겨 주세요')
          throw e
        }
      })
      onClose()
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy(false)
    }
  }
  return <MoveDialog files={[{ ...doc, name: titleOf(doc.name) }]} folders={folders} cloudName="내 클라우드" busy={busy} error={error}
    onClose={onClose} onMove={(_, id) => move(folders.find((f) => f.id === id) ?? null)}
    onCreate={topDocs(folders) ? null : () => move()} />
}

/** 고른 문서 여러 개 옮기기. 못 옮긴 것은 onDone 에 번호로 돌려줘요 */
export function MoveDocs({ list, folders, path, onMove, onDone, onClose }) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const move = async (folder) => {
    setBusy(true)
    setError('')
    let target
    try {
      target = folder === undefined ? await createFolder(path) : folder
    } catch (e) {
      setError(e.message)
      setBusy(false)
      return
    }
    const failed = []
    let same = 0
    let why = ''
    for (const doc of list) {
      if ((doc.folderId ?? null) === (target?.id ?? null)) continue
      try {
        const file = await patch(`/api/files/${doc.id}`, target ? { folderId: target.id } : { moveToRoot: true })
        onMove(doc.id, { name: file.name, folderId: target?.id ?? null, folderName: target?.name ?? null })
      } catch (e) {
        failed.push(doc.id)
        if (e.status === 409) same++
        else why = e.message
      }
    }
    onDone(failed, [same && `같은 이름의 문서가 있어 ${same}개는 옮기지 못했어요.`,
      failed.length > same && `${failed.length - same}개는 옮기지 못했어요. ${why}`].filter(Boolean).join(' '))
    onClose()
  }
  return <MoveDialog files={list.map((doc) => ({ ...doc, name: titleOf(doc.name) }))} folders={folders} cloudName="내 클라우드"
    busy={busy} error={error} onClose={onClose} onMove={(_, id) => move(folders.find((f) => f.id === id) ?? null)}
    onCreate={topDocs(folders) ? null : () => move()} />
}

export function useDocMenu(teamId, fileId, active, docs, stars) {
  const navigate = useNavigate()
  const location = useLocation()
  const dialog = useAsk()
  const [moving, setMoving] = useState(null)
  const [error, setError] = useState('')
  const [trashed, setTrashed] = useState(location.state?.trashed)
  const path = `/api/teams/${teamId}/folders`
  const base = `/teams/${teamId}/docs`
  const route = useRef(location.key)
  useEffect(() => {
    route.current = location.key
    setMoving(null)
    setError('')
    dialog.cancel()
    return () => { route.current = null }
  }, [location.key, dialog.cancel])

  const change = (id, fields) => {
    docs.change(id, fields)
    stars.change(id, fields)
  }
  const deleted = (doc) => {
    change(doc.id)
    if (doc.id === fileId && route.current === location.key) navigate(base, { state: { trashed: doc } })
    else setTrashed(doc)
  }
  const current = () => {
    if (!active.current) throw new Error('문서를 다시 여는 중이에요. 잠시 뒤 다시 해 주세요.')
    return active.current
  }
  const run = async (work) => {
    setError('')
    try {
      await work()
    } catch (e) {
      if (route.current === location.key) setError(e.message)
    }
  }
  /** 여러 개를 하나씩 휴지통으로 (저장 못 한 글을 먼저 보내요). 못 지운 것의 번호를 돌려줘요 */
  const trashMany = async (list) => {
    const done = []
    const failed = []
    for (const doc of list) {
      try {
        await trashDoc(doc.id)
        change(doc.id)
        done.push(doc)
      } catch {
        failed.push(doc.id)
      }
    }
    if (done.length) setTrashed(done.length === 1 ? done[0] : done)
    return failed
  }
  const gone = trashed ? [trashed].flat() : []
  const restore = async () => {
    const results = await Promise.allSettled(gone.map((doc) => post(`/api/files/${doc.id}/restore`)))
    const left = gone.filter((_, i) => results[i].status === 'rejected')
    setTrashed(left.length ? left : null)
    docs.reload()
    stars.reload()
    if (left.length) throw results.find((r) => r.status === 'rejected').reason
  }
  const undo = trashed && (
    <p className="docs-note" role="status">
      <span>{fileId ? '옮겼어요' : gone.length > 1 ? `문서 ${gone.length}개를 휴지통으로 옮겼어요` : `‘${titleOf(gone[0].name)}’ 문서를 휴지통으로 옮겼어요`}</span>
      <button type="button" className="btn btn-sm" onClick={() => run(restore)}>되돌리기</button>
    </p>
  )
  /** 여러 개 옮길 때 고를 폴더 목록 */
  const loadFolders = () => get(path)
  const star = (doc) => run(() => stars.toggle(doc))
  const items = (row) => {
    const id = row.id
    const opened = id === fileId
    const latest = () => opened ? { ...row, ...current().doc } : row
    const named = async () => {
      const name = opened && await current().pending.current
      const doc = latest()
      return name ? { ...doc, name } : doc
    }
    const rename = async () => {
      const { name } = await named()
      if (route.current !== location.key) return
      const title = await dialog.ask({ title: '이름 바꾸기', label: '문서 제목', defaultValue: titleOf(name),
        maxLength: 250, validate: titleProblem, confirmText: '바꾸기' })
      if (!title) return
      try {
        const file = await patch(`/api/files/${id}`, { name: `${title}.md` })
        if (opened && route.current === location.key && active.current) active.current.renamed(file)
        else {
          docMoved(id, file)
          change(id, { name: file.name, folderId: file.folderId ?? null })
        }
      } catch (e) {
        if (e.status === 409) throw new Error('같은 이름의 문서가 있어요')
        throw e
      }
    }
    const move = async () => {
      const doc = await named()
      const folders = await get(path)
      if (route.current === location.key) setMoving({ doc, folders })
    }
    const trash = async () => {
      if (opened) return current().trash()
      await trashDoc(id)
      deleted(row)
    }
    return docMenuItems({
      opened, ready: !!active.current, fixedName: opened ? active.current?.doc.fixedName : row.fixedName,
      starred: stars.has(id), starDisabled: stars.disabled,
    }, {
      open: () => navigate(`${base}/${id}`),
      cloud: () => navigate(`/teams/${teamId}/cloud?file=${id}`),
      rename: () => run(rename),
      star: () => run(() => stars.toggle(latest())),
      move: () => run(move),
      download: () => run(() => opened ? current().download() : downloadDoc(id)),
      trash: () => run(trash),
    })
  }
  const onMove = async (perform) => {
    const id = moving.doc.id
    const apply = async () => {
      const fields = await perform()
      docMoved(id, fields)
      change(id, fields)
    }
    if (id === fileId) await current().move(apply)
    else await apply()
  }
  const dialogs = <>{dialog.node}{moving && <MoveDoc {...moving} path={path} onMove={onMove} onClose={() => setMoving(null)} />}</>
  return { base, fileId, items, star, stars, change, deleted, undo, trashed, dialogs, error: error || stars.error,
    trashMany, loadFolders, folderPath: path }
}

/** select 는 가운데 목록에서만 줘요: { picked, toggle }. 줄 위에서 끌면 네모로 고르고, 그냥 누르면 열어요 */
export function DocRow({ doc, menu, children, select }) {
  const title = titleOf(doc.name)
  const open = (e) => openContextMenu(e, select
    ? [{ key: 'select', label: select.picked ? '선택 해제' : '선택', icon: 'checkCircle', onSelect: select.toggle }, ...menu.items(doc)]
    : menu.items(doc), '문서 메뉴')
  // Ctrl · ⌘ 누르기는 새 탭 대신 하나씩 더하거나 빼요
  const pick = (e) => {
    if (!select || !(e.ctrlKey || e.metaKey)) return
    e.preventDefault()
    select.toggle()
  }
  return (
    <li className={`docs-item${select?.picked ? ' is-picked' : ''}`} data-pick={select ? `file:${doc.id}` : undefined} onContextMenu={open}>
      <Link to={`${menu.base}/${doc.id}`} title={title} aria-current={menu.fileId === doc.id ? 'page' : undefined}
        draggable={select ? false : undefined} onClick={pick}>{children}</Link>
      <button type="button" className="icon-btn docs-menu" aria-label={`‘${title}’ 메뉴`} aria-haspopup="menu" onClick={open}>
        <Icon name="more" size={16} filled />
      </button>
    </li>
  )
}

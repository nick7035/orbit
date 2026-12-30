import { useEffect, useMemo, useRef, useState } from 'react'
import Icon from '../../components/Icon.jsx'
import { menuScope } from '../../components/AppContextMenu.jsx'
import { peerColor } from './CodeEditor.jsx'
import { josa } from '../../josa.js'

export const STATUS_LABEL = { A: '새 파일', M: '수정', D: '삭제' }

/** 경로 목록 → 폴더 트리. folders: 아직 파일이 없는 빈 폴더 경로 (내 화면에만 있어요) */
function buildTree(files, folders = []) {
  const root = { name: '', path: '', dirs: new Map(), files: [] }
  const dirOf = (parts) => {
    let node = root
    for (let i = 0; i < parts.length; i++) {
      const p = parts.slice(0, i + 1).join('/')
      if (!node.dirs.has(parts[i])) node.dirs.set(parts[i], { name: parts[i], path: p, dirs: new Map(), files: [] })
      node = node.dirs.get(parts[i])
    }
    return node
  }
  for (const f of files) {
    const parts = f.path.split('/')
    dirOf(parts.slice(0, -1)).files.push({ ...f, name: parts[parts.length - 1] })
  }
  for (const d of folders) dirOf(d.split('/'))
  return root
}

const sortedDirs = (node) => [...node.dirs.values()].sort((a, b) => a.name.localeCompare(b.name))
const sortedFiles = (node) => [...node.files].sort((a, b) => a.name.localeCompare(b.name))

/** 화면에 그리는 순서대로 파일을 늘어놓아요 (찾기에서 ↑↓ 로 고를 때) */
function fileOrder(node, out = []) {
  for (const d of sortedDirs(node)) fileOrder(d, out)
  for (const f of sortedFiles(node)) out.push(f)
  return out
}

function allDirPaths(node, out = []) {
  for (const d of node.dirs.values()) {
    out.push(d.path)
    allDirPaths(d, out)
  }
  return out
}

/** "a/b/c.js" → ["a", "a/b"] */
function ancestors(path) {
  const parts = path.split('/').slice(0, -1)
  return parts.map((_, i) => parts.slice(0, i + 1).join('/'))
}

/** 안에 파일이 하나도 없는 폴더 (커밋되지 않아요) */
function dirEmpty(node) {
  return node.files.length === 0 && [...node.dirs.values()].every(dirEmpty)
}

/** 폴더 안에 바뀐 파일이 있는지 (접혀 있어도 보이게) */
function dirChanged(node) {
  return node.files.some((f) => f.status || f.conflict) || [...node.dirs.values()].some(dirChanged)
}

function loadOpen(key) {
  try {
    const v = JSON.parse(localStorage.getItem(key))
    return Array.isArray(v) ? new Set(v) : null
  } catch {
    return null
  }
}

function saveOpen(key, set) {
  try {
    localStorage.setItem(key, JSON.stringify([...set]))
  } catch {
    // 저장이 안 돼도(시크릿 창 등) 이 화면에서는 그대로 돼요
  }
}

/** 이름에서 찾는 글자를 굵게 */
function Highlight({ text, query }) {
  if (!query) return text
  const i = text.toLowerCase().indexOf(query)
  if (i < 0) return text
  return <>{text.slice(0, i)}<mark className="tree-hit">{text.slice(i, i + query.length)}</mark>{text.slice(i + query.length)}</>
}

/**
 * 파일 트리. 지운 파일(D)은 트리에 안 보이고 커밋 창에만 보여요.
 * - 처음에는 폴더가 모두 접혀 있고, 지금 연 파일이 든 폴더만 펴져요. 펴고 접은 상태는 저장소·브랜치마다 기억해요
 * - 위쪽 "파일 이름 찾기" 칸에 글자를 치면 이름·경로에 그 글자가 든 파일만 보여요 (↑↓ 고르기, Enter 열기, Esc 지우기)
 * @param viewers docId → [{userId, name}] 그 파일을 보고 있는 팀원
 * @param stateKey 펴고 접은 상태를 저장할 이름 (저장소·브랜치마다 달라요)
 * @param searchRef 찾기 칸 (Ctrl+P 로 바로 가려고 화면에서 받아요)
 */
export default function FileTree({ files, folders = [], selectedId, onSelect, viewers, onNewFile, onNewFolder, onRename, onDelete, onDeleteFolder, stateKey, searchRef }) {
  // 펴진 폴더. 저장소·브랜치(stateKey)와 함께 들고 있어서, 브랜치를 바꾸면 그곳 상태를 새로 읽어요
  const [openState, setOpenState] = useState(() => ({ key: stateKey, set: (stateKey && loadOpen(stateKey)) || new Set() }))
  const open = openState.key === stateKey ? openState.set : (stateKey && loadOpen(stateKey)) || new Set()
  const setOpen = (fn) => setOpenState((prev) => {
    const base = prev.key === stateKey ? prev.set : (stateKey && loadOpen(stateKey)) || new Set()
    const next = fn(base)
    if (next !== base && stateKey) saveOpen(stateKey, next)
    return { key: stateKey, set: next }
  })
  const [query, setQuery] = useState('')
  const [active, setActive] = useState(0)
  const listRef = useRef(null)

  const visible = useMemo(() => files.filter((f) => f.status !== 'D'), [files])
  const tree = useMemo(() => buildTree(visible, folders), [visible, folders])
  const q = query.trim().toLowerCase()
  const matches = useMemo(() => (q ? visible.filter((f) => f.path.toLowerCase().includes(q)) : []), [visible, q])
  const matchTree = useMemo(() => buildTree(matches), [matches])
  const ordered = useMemo(() => fileOrder(matchTree), [matchTree])

  // 지금 연 파일이 든 폴더는 펴요 (링크로 들어오거나 찾기로 열었을 때도 보이게)
  const selectedPath = visible.find((f) => f.id === selectedId)?.path
  useEffect(() => {
    if (!selectedPath) return
    const need = ancestors(selectedPath)
    setOpen((s) => (need.every((p) => s.has(p)) ? s : new Set([...s, ...need])))
  }, [selectedPath, stateKey]) // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => { setActive(0) }, [q])

  // 고른 결과가 보이게 스크롤
  useEffect(() => {
    listRef.current?.querySelector('.tree-row.picked')?.scrollIntoView({ block: 'nearest' })
  }, [active, q])

  const toggle = (path) => setOpen((s) => {
    const n = new Set(s)
    if (n.has(path)) n.delete(path)
    else n.add(path)
    return n
  })
  const collapseAll = () => setOpen(() => new Set())
  const expandAll = () => setOpen(() => new Set(allDirPaths(tree)))

  const pick = (f) => {
    setQuery('')
    onSelect(f)
  }

  const onSearchKey = (e) => {
    if (e.nativeEvent.isComposing) return // 한글을 조합하는 중의 Enter 는 글자를 마치는 거예요
    if (e.key === 'ArrowDown') {
      e.preventDefault()
      setActive((i) => Math.min(i + 1, ordered.length - 1))
    } else if (e.key === 'ArrowUp') {
      e.preventDefault()
      setActive((i) => Math.max(i - 1, 0))
    } else if (e.key === 'Enter') {
      e.preventDefault()
      if (ordered[active]) pick(ordered[active])
    } else if (e.key === 'Escape') {
      if (query) {
        e.preventDefault()
        setQuery('')
      } else {
        e.currentTarget.blur()
      }
    }
  }

  const searching = q.length > 0
  const isOpen = (path) => searching || open.has(path)

  // 폴더 안(하위 폴더 포함)의 파일들
  const filesIn = (d) => visible.filter((f) => f.path.startsWith(d.path + '/'))

  // 우클릭 메뉴 (폴더 · 파일)
  const dirMenu = (d) => ({
    title: `${d.path}/`,
    items: [
      !searching && { key: 'toggle', label: isOpen(d.path) ? '접기' : '펴기', icon: isOpen(d.path) ? 'collapse-all' : 'expand-all', onSelect: () => toggle(d.path) },
      onNewFile && !searching && { key: 'new-file', label: '여기에 새 파일', icon: 'file-plus', onSelect: () => onNewFile(d.path) },
      onNewFolder && !searching && { key: 'new-folder', label: '여기에 새 폴더', icon: 'folder-plus', onSelect: () => onNewFolder(d.path) },
      onDeleteFolder && !searching && { divider: true },
      onDeleteFolder && !searching && { key: 'delete-folder', label: '폴더 삭제', icon: 'trash', danger: true, onSelect: () => onDeleteFolder(d.path, filesIn(d)) },
    ],
  })
  const fileMenu = (f) => ({
    title: f.path,
    items: [
      { key: 'open', label: '열기', icon: 'file', onSelect: () => onSelect(f) },
      f.status && { key: 'status', label: `상태: ${STATUS_LABEL[f.status] ?? f.status}`, icon: 'commit', disabled: true, onSelect: () => {} },
      (onRename || onDelete) && f.status !== 'D' && { divider: true },
      onRename && f.status !== 'D' && { key: 'rename', label: '이름 바꾸기', icon: 'edit', onSelect: () => onRename(f) },
      onDelete && f.status !== 'D' && { key: 'delete', label: '삭제', icon: 'trash', danger: true, onSelect: () => onDelete(f) },
    ],
  })

  const renderNode = (node, depth) => (
    <>
      {sortedDirs(node).map((d) => (
        <li key={'d:' + d.path}>
          <div className="tree-dir-row">
            <button type="button" className="tree-row tree-dir" style={{ paddingLeft: 8 + depth * 14 }}
              aria-expanded={isOpen(d.path)} onClick={() => !searching && toggle(d.path)} ref={menuScope(() => dirMenu(d))}>
              <span className={`tree-caret ${isOpen(d.path) ? 'open' : ''}`}><Icon name="chevron" size={12} /></span>
              <Icon name="folder" size={15} />
              <span className="tree-name"><Highlight text={d.name} query={q} /></span>
              {!searching && dirEmpty(d) && <span className="tree-empty-dir" title="빈 폴더는 커밋되지 않아요. 안에 파일을 만들어 주세요">비어 있음</span>}
              {!isOpen(d.path) && dirChanged(d) && <span className="tree-dot" title="안에 바뀐 파일이 있어요" />}
            </button>
            {(onNewFile || onDeleteFolder) && !searching && (
              <span className="tree-actions">
                {onNewFile && (
                  <button type="button" className="icon-btn" title={`${d.path}/ 에 새 파일`} aria-label={`${d.path} 에 새 파일`}
                    onClick={() => onNewFile(d.path)}><Icon name="file-plus" size={14} /></button>
                )}
                {onNewFolder && (
                  <button type="button" className="icon-btn" title={`${d.path}/ 에 새 폴더`} aria-label={`${d.path} 에 새 폴더`}
                    onClick={() => onNewFolder(d.path)}><Icon name="folder-plus" size={14} /></button>
                )}
                {onDeleteFolder && (
                  <button type="button" className="icon-btn tree-del" title={`${d.path}/ 폴더 삭제`} aria-label={`${d.path} 폴더 삭제`}
                    onClick={() => onDeleteFolder(d.path, filesIn(d))}><Icon name="trash" size={14} /></button>
                )}
              </span>
            )}
          </div>
          {isOpen(d.path) && <ul className="tree">{renderNode(d, depth + 1)}</ul>}
        </li>
      ))}
      {sortedFiles(node).map((f) => {
        const picked = searching && ordered[active]?.id === f.id
        return (
          <li key={f.id} className="tree-dir-row tree-file-row">
            <button type="button" className={`tree-row ${selectedId === f.id ? 'active' : ''} ${picked ? 'picked' : ''}`}
              style={{ paddingLeft: 22 + depth * 14 }} onClick={() => (searching ? pick(f) : onSelect(f))}
              aria-current={selectedId === f.id ? 'true' : undefined} title={f.path} ref={menuScope(() => fileMenu(f))}>
              <Icon name="file" size={15} />
              <span className={`tree-name ${f.status ? 'st-' + f.status : ''}`}><Highlight text={f.name} query={q} /></span>
              <span className="tree-peers">
                {(viewers.get(f.id) || []).slice(0, 3).map((p) => (
                  <span key={p.userId} className="peer-dot" style={{ background: peerColor(p.userId) }} title={`${p.name} 님이 보고 있어요`} />
                ))}
              </span>
              {f.conflict && <span className="tree-badge bad" title="충돌 표시(<<<<<<<)가 남아 있어요">!</span>}
              {f.status && <span className={`tree-badge st-${f.status}`} title={STATUS_LABEL[f.status]}>{f.status}</span>}
            </button>
            {onDelete && !searching && (
              <span className="tree-actions">
                <button type="button" className="icon-btn tree-del" title={`${f.path} 삭제`} aria-label={`${f.path} 삭제`}
                  onClick={() => onDelete(f)}><Icon name="trash" size={14} /></button>
              </span>
            )}
          </li>
        )
      })}
    </>
  )

  const hasAny = visible.length > 0 || folders.length > 0
  const hasDirs = tree.dirs.size > 0

  return (
    <div className="tree-wrap">
      {hasAny && (
        <div className="tree-tools">
          <label className="tree-search">
            <Icon name="search" size={14} />
            <span className="sr-only">파일 이름 찾기</span>
            <input ref={searchRef} type="search" value={query} placeholder="파일 이름 찾기 (Ctrl+P)"
              onChange={(e) => setQuery(e.target.value)} onKeyDown={onSearchKey}
              aria-controls="code-file-tree" autoComplete="off" spellCheck={false} />
          </label>
          {hasDirs && !searching && (
            <>
              <button type="button" className="icon-btn" title="모두 접기" aria-label="폴더 모두 접기" onClick={collapseAll}>
                <Icon name="collapse-all" size={15} />
              </button>
              <button type="button" className="icon-btn" title="모두 펴기" aria-label="폴더 모두 펴기" onClick={expandAll}>
                <Icon name="expand-all" size={15} />
              </button>
            </>
          )}
        </div>
      )}
      {!hasAny ? (
        <p className="muted tree-empty">파일이 없어요.</p>
      ) : searching && matches.length === 0 ? (
        <p className="muted tree-empty">{josa(`'${query.trim()}'`, '이', '가')} 들어간 파일이 없어요.</p>
      ) : (
        <>
          {searching && <p className="muted tree-count" aria-live="polite">{matches.length}개 찾았어요 · ↑↓ 고르기 · Enter 열기</p>}
          <ul className="tree" id="code-file-tree" aria-label="파일 목록" ref={listRef}>
            {renderNode(searching ? matchTree : tree, 0)}
          </ul>
        </>
      )}
    </div>
  )
}

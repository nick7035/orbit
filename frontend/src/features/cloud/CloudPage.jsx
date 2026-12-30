import { Fragment, useEffect, useRef, useState } from 'react'
import { get, post } from '../../api.js'
import { formatBytes, formatFull } from '../../format.js'
import Icon from '../../components/Icon.jsx'
import Avatar from '../../components/Avatar.jsx'
import FileTypeIcon, { FolderTypeIcon } from '../../components/FileTypeIcon.jsx'
import ContextMenu from '../../components/ContextMenu.jsx'
import FileAiBrief from './FileAiBrief.jsx'
import { clickAction } from './cloudClick.js'
import { dragZone } from './folderMove.js'
import useMarquee from '../../lib/useMarquee.js'
import { CHIP_SORTS, firstSort } from './cloudSort.js'
import useCloud, { FileTags, KIND_GROUPS, UploadList, isUploadDrag, pathName } from './useCloud.jsx'
import './cloud.css'
import './cloud-drive.css'

/** 팀 클라우드 용량 막대의 기준 (제한이 아니라 표시용이에요) */
const CLOUD_GAUGE_BYTES = 15 * 1024 ** 3
const CLOUD_GAUGE_LABEL = '15GB'

/**
 * 전체 선택 칸 (거르기 칩 줄의 정렬 옆, 고르면 막대 안). 지금 목록(검색·거르기 그대로)의 파일을 모두 골라요.
 * 빈 칸 = 하나도 안 고름 · 가로줄 = 일부만 · 체크 = 모두. 몇 개 골랐는지는 막대가 알려 줘요
 */
function SelectAll({ total, count, onChange }) {
  const ref = useRef(null)
  const all = total > 0 && count === total
  const some = count > 0 && !all
  useEffect(() => {
    if (ref.current) ref.current.indeterminate = some
  }, [some])
  return (
    <label className="cl-a-all">
      <input ref={ref} type="checkbox" checked={all} onChange={() => onChange(!all)} />
      전체 선택
    </label>
  )
}

/** 목록 끝에 가까워지면 다음 파일들을 이어서 보여 줘요. (key 가 바뀔 때마다 새로 지켜봐서, 화면이 덜 찼으면 한 번 더 불러요) */
function LoadMore({ onMore }) {
  const ref = useRef(null)
  useEffect(() => {
    const seen = new IntersectionObserver((es) => { if (es.some((e) => e.isIntersecting)) onMore() }, { root: ref.current.closest('.cl-a-area'), rootMargin: '600px' })
    seen.observe(ref.current)
    return () => seen.disconnect()
  }, [onMore])
  return <div ref={ref} style={{ height: 1 }} aria-hidden="true" />
}

/** "Claude Code 로 시작" + 다른 도구를 고르는 ▾. 고르면 바로 시작하고 다음에도 그 도구가 먼저 보여요. 켤 수 있는 도구가 하나면 ▾ 는 없어요 */
function StartButton({ tools, tool, busy, onStart }) {
  const [menu, setMenu] = useState(null)
  const openMenu = (e) => {
    const box = e.currentTarget.parentElement.getBoundingClientRect()
    setMenu({ x: box.left, y: box.bottom + 4 })
  }
  return (
    <div className="cl-a-start">
      <button type="button" className="btn btn-primary btn-sm" onClick={() => onStart()} disabled={busy}>
        {busy ? '여는 중…' : `${tool.name} 로 시작`}
      </button>
      {tools.length > 1 && (
        <button type="button" className="btn btn-primary btn-sm cl-a-start-more" onClick={openMenu} disabled={busy}
          aria-haspopup="menu" aria-expanded={!!menu} aria-label="다른 AI 도구로 시작" title="다른 AI 도구로 시작">
          <Icon name="chevronDown" size={14} />
        </button>
      )}
      {menu && (
        <ContextMenu x={menu.x} y={menu.y} label="시작할 AI 도구" onClose={() => setMenu(null)}
          items={tools.map((t) => ({ key: t.id, label: `${t.name} 로 시작`, icon: t.id === tool.id ? 'check' : undefined, onSelect: () => onStart(t) }))} />
      )}
    </div>
  )
}

/*
 * 팀 클라우드 · 드라이브형 (Google Drive · Dropbox 의 구조를 참고했어요)
 *   - 왼쪽 위 "새로 만들기" 하나로 올리기·새 폴더
 *   - 큰 검색창 + 아래 거르기 칩 (종류 · 등록자)
 *   - 폴더 타일 → 파일 표. 왼쪽은 드라이브처럼 "내 클라우드"(팀은 "팀 클라우드") 아래에 폴더가 펼쳐져요
 *   - "최근" 은 모든 폴더의 파일을 최근에 고친 순서로 보여 줘요
 *   - 파일 · 폴더를 한 번 누르면 고르고 두 번 누르면 열어요. 손가락은 한 번에 열어요 (cloudClick.js). 휴지통은 두 번 누르면 정보
 *   - 우클릭 → "파일 정보" 로 오른쪽 정보 칸
 *   - 여러 개 고르기: Ctrl · Shift 를 누른 채 누르기, 빈 곳 끌기, 스페이스, 전체 선택
 *   - 고르면 거르기 칩 자리에 한꺼번에 처리 막대 (즐겨찾기 · 내려받기 · 옮기기 · 삭제 / 휴지통이면 복원). 우클릭 메뉴로도 돼요
 *   - 즐겨찾기: 사람마다 따로 서버에 저장 (V47 cloud_favorites)
 * @param openFileId 채팅의 파일 카드에서 넘어왔을 때 바로 미리보기를 열 파일 id
 * @param openVersionId openFileId 를 이 버전으로 열어요 (할 일에 제출한 그때 버전)
 * @param openFolderId 알림(?folder=)에서 넘어왔을 때 바로 열 폴더 id
 */
export default function CloudPage(props) {
  const c = useCloud(props)
  const [layout, setLayout] = useState(() => (localStorage.getItem('orbit.cloud.layout') === 'grid' ? 'grid' : 'list'))
  const [infoOpen, setInfoOpen] = useState(false)
  const [focusId, setFocusId] = useState(null) // 정보 칸에 보여 줄 파일
  const [dragOver, setDragOver] = useState(false)
  const [menu, setMenu] = useState(false)
  const tree = useFolderTree(props.teamId, c.path)
  const rootFolders = c.children(null)

  const changeLayout = (v) => {
    setLayout(v)
    try { localStorage.setItem('orbit.cloud.layout', v) } catch { /* 저장이 막혀도 이번 화면에서는 바뀌어요 */ }
  }
  const focusFile = c.sortedFiles.find((f) => f.id === focusId) ?? null
  // 새로 만들기 메뉴: Esc·바깥을 누르면 닫아요 (마우스를 떼는 것만으로는 키보드·터치에서 닫을 수 없어요)
  useEffect(() => {
    if (!menu) return undefined
    const onKey = (e) => { if (e.key === 'Escape') setMenu(false) }
    const onDown = (e) => { if (!e.target.closest?.('.cl-a-new')) setMenu(false) }
    window.addEventListener('keydown', onKey)
    window.addEventListener('pointerdown', onDown)
    return () => { window.removeEventListener('keydown', onKey); window.removeEventListener('pointerdown', onDown) }
  }, [menu])
  useEffect(() => { setFocusId(null) }, [c.folderId, c.view, c.searching, c.tag])

  const [aiAsk, setAiAsk] = useState(null) // 우클릭 "AI 요약": { id, key } → 정보 칸이 AI 요약으로 내려가고, 없으면 만들어요
  const showInfo = (f, opts) => {
    setFocusId(f.id)
    setInfoOpen(true)
    if (opts?.ai) setAiAsk({ id: f.id, key: Date.now() })
  }
  // "폴더에서 보기"로 찾아간 파일이 보이게 내려요
  useEffect(() => {
    if (c.flashId == null) return
    requestAnimationFrame(() => document.querySelector(`[data-file-id="${c.flashId}"]`)?.scrollIntoView({ block: 'center', behavior: 'smooth' }))
  }, [c.flashId, c.sortedFiles.length, c.showCount])
  // 마우스로 눌렀는지 손가락으로 눌렀는지. click 에는 안 담겨 오는 브라우저가 있어서 누를 때 적어 둬요
  const touch = useRef(false)
  // 빈 곳을 끌어 고르기. 휴지통에는 옮기기가 없어서 이름을 끌어도 골라요
  const marquee = useMarquee({
    canStart: (target) => { const zone = dragZone(target); return c.view === 'trash' ? zone !== 'none' && !target.closest('thead') : zone === 'select' },
    current: c.pickKeys,
    onPick: (keys) => { setFocusId(null); c.setPickKeys(keys) },
  })

  const openRow = (f) => {
    setFocusId(f.id) // 정보 칸이 열려 있으면 방금 연 파일로 맞춰요
    if (c.view === 'trash') showInfo(f) // 휴지통의 파일은 미리보기가 없어서 정보를 보여 줘요
    else openFile(f)
  }
  const clickRow = (f, e) => {
    const action = clickAction(e, { touch: touch.current, selecting: c.pickedCount > 0 })
    if (action === 'open') { openRow(f); return }
    if (action === 'toggle') c.toggleSelect(f.id)
    else if (action === 'range') c.rangeSelect(f.id)
    else if (action === 'only') c.selectOnly(f.id)
    setFocusId(f.id)
  }
  /** 파일 한 줄(칸)이 받는 것들. 안에 든 다른 버튼(별 · 태그 · 내려받기 …)은 각자 할 일을 해요 */
  const rowProps = (f) => {
    const own = (e) => !e.target.closest('button:not(.file-name, .cl-a-gopen), input')
    return {
      onClick: (e) => { if (own(e)) clickRow(f, e) },
      onDoubleClick: (e) => { if (own(e) && !touch.current && !e.ctrlKey && !e.metaKey && !e.shiftKey) openRow(f) },
      onKeyDown: (e) => {
        if (!own(e) || (e.key !== 'Enter' && e.key !== ' ')) return
        e.preventDefault()
        if (e.key === 'Enter') openRow(f)
        else { c.toggleSelect(f.id); setFocusId(f.id) }
      },
      onKeyUp: (e) => { if (own(e) && e.key === ' ') e.preventDefault() }, // 파이어폭스는 스페이스를 뗄 때 click 을 보내요
      onContextMenu: (e) => {
        if (!c.selected.has(f.id)) { c.selectOnly(f.id); setFocusId(f.id) }
        c.openMenu(e, f, showInfo)
      },
    }
  }
  const clickFolder = (d, e) => {
    const action = clickAction(e, { touch: touch.current, selecting: c.pickedCount > 0 })
    if (!action) return
    if (action === 'open') { c.goFiles(d.id); return }
    if (action === 'only') c.selectOnlyFolder(d.id)
    else c.toggleFolder(d.id) // Shift 범위는 파일끼리만이라 하나씩 더해요
    setFocusId(null)
  }
  /** 휴지통의 폴더는 열리지 않아요. 누르면 고르기만 해요 */
  const clickTrashFolder = (d, e) => {
    const action = clickAction(e, { touch: touch.current, selecting: c.pickedCount > 0 })
    if (!action) return
    if (action === 'only' || (action === 'open' && !c.pickedCount)) c.selectOnlyFolder(d.id)
    else c.toggleFolder(d.id)
    setFocusId(null)
  }
  const clearPick = (e) => {
    if (e.target.closest('button, input, a, label, [data-file-id], .cl-a-folder, thead')) return
    setFocusId(null)
    if (c.pickedCount) c.clearSelection()
  }
  const openFile = (f) => c.view !== 'trash' && c.setPreview(f.id)
  const sortItems = CHIP_SORTS.map((s) => ({
    key: s.key, label: s.key === 'date' && c.view === 'trash' ? '삭제일' : s.label, on: c.sort.key === s.key, run: () => c.setSort(firstSort(s.key)),
  }))

  return (
    <div className={`cloud cl-a${c.dragging ? ' is-dragging' : ''}`}
      onDragOver={(e) => { if (!isUploadDrag(e)) return; e.preventDefault(); if (c.canUpload) setDragOver(true) }}
      onDragLeave={(e) => { if (e.currentTarget === e.target || !e.currentTarget.contains(e.relatedTarget)) setDragOver(false) }}
      onDrop={(e) => {
        // 끌어온 파일은 어느 화면에서든 막아요. 안 막으면 브라우저가 파일을 열면서 클라우드 화면을 떠나요 (올리기는 파일 화면에서만)
        if (!isUploadDrag(e)) return
        e.preventDefault()
        setDragOver(false)
        if (c.canUpload && e.dataTransfer.files?.length) c.startUpload([...e.dataTransfer.files])
      }}>
      {c.overlays()}

      {/* ── 왼쪽: 새로 만들기 + 폴더 + 휴지통 + 사용량 ── */}
      <nav className="cloud-tree cl-a-rail" aria-label="폴더" onContextMenu={c.openRailMenu}>
        <div className="cl-a-new">
          <button type="button" className="btn btn-primary cl-a-new-btn" aria-expanded={menu} onClick={() => setMenu((m) => !m)}>
            <Icon name="plus" size={16} /> 새로 만들기
          </button>
          {menu && (
            <div className="cl-menu" role="menu" onMouseLeave={() => setMenu(false)}>
              {c.createDoc && <button type="button" role="menuitem" onClick={() => { setMenu(false); c.createDoc() }}><Icon name="note" size={15} /> 새 문서</button>}
              <button type="button" role="menuitem" onClick={() => { setMenu(false); c.pickFiles() }}><Icon name="upload" size={15} /> 파일 올리기</button>
              <button type="button" role="menuitem" onClick={() => { setMenu(false); c.createFolder() }}><Icon name="folder" size={15} /> 새 폴더</button>
            </div>
          )}
        </div>
        <ul>
          <li>
            <div className={`tree-row ${c.browsing && c.folderId === null ? 'on' : ''}${c.dropClass(null)}`} {...c.dropProps(null)}>
              {rootFolders.length > 0 ? (
                <button type="button" className={`tree-caret${tree.rootOpen ? ' is-open' : ''}`} aria-expanded={tree.rootOpen}
                  aria-label={`${c.cloudName} 폴더 ${tree.rootOpen ? '접기' : '펼치기'}`} onClick={tree.toggleRoot}>
                  <Icon name="chevron" size={13} />
                </button>
              ) : <span className="tree-caret is-empty" aria-hidden="true" />}
              <button type="button" className="tree-btn" onClick={() => c.goFiles(null)}><Icon name="cloud" size={15} /> <span>{c.cloudName}</span></button>
            </div>
          </li>
          {tree.rootOpen && rootFolders.map((f) => <FolderNode key={f.id} f={f} depth={1} c={c} tree={tree} />)}
        </ul>
        <ul className="cl-a-quick">
          <li>
            <div className={`tree-row ${c.view === 'all' && !c.searching && !c.tag ? 'on' : ''}`}>
              <span className="tree-caret is-empty" aria-hidden="true" />
              <button type="button" className="tree-btn" onClick={c.openRecent}><Icon name="clock" size={15} /> <span>최근</span></button>
            </div>
          </li>
          <li>
            <div className={`tree-row ${c.view === 'favorites' ? 'on' : ''}`}>
              <span className="tree-caret is-empty" aria-hidden="true" />
              <button type="button" className="tree-btn" onClick={c.openFavorites}>
                <Icon name="star" size={15} /> <span>즐겨찾기</span>
                {c.favorites.size > 0 && <span className="cl-count num">{c.favorites.size}</span>}
              </button>
            </div>
          </li>
          <li>
            <div className={`tree-row ${c.view === 'trash' ? 'on' : ''}`}>
              <span className="tree-caret is-empty" aria-hidden="true" />
              <button type="button" className="tree-btn" onClick={c.openTrash}><Icon name="trash" size={15} /> <span>휴지통</span></button>
            </div>
          </li>
        </ul>
        {c.usage && (
          <div className="cloud-usage">
            {/* 용량 제한은 없어요. 얼마나 썼는지 감이 오게 15GB 를 기준으로 막대를 그려요 (넘어도 올릴 수 있어요) */}
            <span className="cloud-usage-bar" role="meter" aria-label="저장용량" aria-valuemin={0} aria-valuemax={CLOUD_GAUGE_BYTES}
              aria-valuenow={c.usage.usedBytes}>
              <span style={{ width: `${Math.min(100, Math.max(c.usage.usedBytes > 0 ? 1.5 : 0, (c.usage.usedBytes / CLOUD_GAUGE_BYTES) * 100))}%` }} />
            </span>
            <span>{CLOUD_GAUGE_LABEL} 중 <b>{formatBytes(c.usage.usedBytes)}</b> 사용</span>
            <span className="muted">파일 {c.usage.fileCount}개{c.usage.trashedBytes > 0 && ` · 휴지통 ${formatBytes(c.usage.trashedBytes)}`}</span>
          </div>
        )}
      </nav>

      {/* ── 가운데: 검색 + 거르기 + 목록 ── */}
      <section className="cloud-main cl-a-main" aria-label="파일 목록" onContextMenu={c.openAreaMenu}>
        <div className="cl-a-top">
          <form className="cl-a-search" role="search" onSubmit={(e) => { e.preventDefault(); c.search() }}>
            <Icon name="search" size={17} />
            <label htmlFor="cl-a-q" className="sr-only">파일 이름 또는 등록자 검색</label>
            <input id="cl-a-q" value={c.query} onChange={(e) => c.setQuery(e.target.value)} placeholder="파일 이름, 등록자 검색" />
            {c.searching && <button type="button" className="icon-btn" aria-label="검색 지우기" onClick={() => c.setQuery('')}><Icon name="close" size={14} /></button>}
          </form>
          <button type="button" className={`icon-btn cl-a-info-btn${infoOpen ? ' on' : ''}`} aria-pressed={infoOpen} data-tip="정보 칸" aria-label="정보 칸 보이기" onClick={() => setInfoOpen((v) => !v)}>
            <Icon name="info" size={17} />
          </button>
        </div>

        <header className="cl-a-head">
          <div className="cl-a-title">
            {c.browsing ? (
              <nav className="cl-a-crumbs" aria-label="경로">
                <button type="button" className={`crumb${c.dropClass(null)}`} onClick={() => c.goFiles(null)} {...c.dropProps(null)}>{c.cloudName}</button>
                {c.path.map((p) => (
                  <span key={p.id}><Icon name="chevron" size={14} />
                    <button type="button" className={`crumb${c.dropClass(p.id)}`} onClick={() => c.goFiles(p.id)} {...c.dropProps(p.id)}>{p.name}</button>
                  </span>
                ))}
              </nav>
            ) : <h1>{c.title}</h1>}
            {c.tag && <p className="tag-filter-note">AI 가 붙인 태그로 찾은 자료예요 <button type="button" className="btn btn-ghost btn-sm" onClick={c.closeTag}>태그 지우기</button></p>}
            {c.view === 'trash' && <p className="tag-filter-note">휴지통의 파일은 30일 뒤에 영구 삭제돼요</p>}
          </div>
          {c.launchFolder && c.startRecipe != null && (
            <StartButton tools={c.startTools} tool={c.startTool} busy={c.starting} onStart={c.startAi} />
          )}
          {c.canZip && (
            <button type="button" className="btn btn-surface btn-sm" onClick={() => c.downloadZip()} disabled={c.zipBusy === c.folderId}>
              <Icon name="download" size={14} /> {c.zipBusy === c.folderId ? '준비 중…' : 'ZIP으로 받기'}
            </button>
          )}
          {c.launchFolder && (
            <button type="button" className="btn btn-surface btn-sm" onClick={c.copyPrompt}>AI 에게 보낼 말 복사</button>
          )}
          {c.view === 'trash' && c.files.length + c.trashFolders.length > 0 && (
            <button type="button" className="btn btn-danger btn-sm" onClick={c.emptyTrash}><Icon name="trash" size={14} /> 휴지통 비우기</button>
          )}
          <div className="seg cloud-layout" role="tablist" aria-label="보기 방식">
            <button type="button" role="tab" className="seg-btn" aria-selected={layout === 'list'} aria-label="목록으로 보기" data-tip="목록" onClick={() => changeLayout('list')}><Icon name="menu" size={15} /></button>
            <button type="button" role="tab" className="seg-btn" aria-selected={layout === 'grid'} aria-label="아이콘으로 보기" data-tip="아이콘" onClick={() => changeLayout('grid')}><Icon name="grid" size={15} /></button>
          </div>
          {c.launchFolder && c.startRecipe != null && (
            <p className="cl-a-start-note" role="status">
              {c.startNote || 'AI로 시작하면 커뮤니티 설계도의 지금 내용으로 새 폴더를 만들어요. 여기서 고친 파일은 ZIP으로 받아 주세요'}
            </p>
          )}
        </header>

        {/* 거르기 칩 ↔ 고른 파일 처리 막대 */}
        {c.pickedCount > 0 ? (
          <div className="cl-a-bulk" role="toolbar" aria-label="선택한 것">
            <button type="button" className="icon-btn" aria-label="선택 풀기" onClick={c.clearSelection}><Icon name="close" size={15} /></button>
            <b className="num">{c.pickedFolders.size ? c.countLabel(c.selected.size, c.pickedFolders.size) : `${c.selected.size}개`} 선택</b>
            {c.sortedFiles.length > 0 && <SelectAll total={c.sortedFiles.length} count={c.selected.size} onChange={c.selectAll} />}
            <span className="cl-a-bulk-sep" />
            {c.pickedFolders.size > 0 ? (
              c.view === 'trash' ? (
                <>
                  <button type="button" className="btn btn-ghost btn-sm" onClick={() => c.restoreItems(c.selectedFiles, c.selectedFolders)}><Icon name="restore" size={14} /> 복원</button>
                  <button type="button" className="btn btn-ghost btn-sm cl-danger" onClick={() => c.purge(c.selectedFiles, c.selectedFolders)}><Icon name="trash" size={14} /> 영구 삭제</button>
                </>
              ) : (
                <>
                  <button type="button" className="btn btn-ghost btn-sm" onClick={() => c.startMoving(c.selectedFiles, c.selectedFolders)}><Icon name="folder" size={14} /> 옮기기</button>
                  <button type="button" className="btn btn-ghost btn-sm cl-danger" onClick={() => c.trashItems(c.selectedFiles, c.selectedFolders)}><Icon name="trash" size={14} /> 삭제</button>
                </>
              )
            ) : c.view === 'trash' ? (
              <>
                <button type="button" className="btn btn-ghost btn-sm" onClick={() => c.restoreMany(c.selectedFiles)}><Icon name="restore" size={14} /> 복원</button>
                <button type="button" className="btn btn-ghost btn-sm cl-danger" onClick={() => c.purge(c.selectedFiles)}><Icon name="trash" size={14} /> 영구 삭제</button>
              </>
            ) : (
              <>
                <button type="button" className="btn btn-ghost btn-sm" onClick={() => c.downloadMany(c.selectedFiles)}><Icon name="download" size={14} /> 내려받기</button>
                <button type="button" className="btn btn-ghost btn-sm" onClick={() => c.setSharing(c.selectedFiles)}><Icon name="chat" size={14} /> 채팅방 공유</button>
                <button type="button" className="btn btn-ghost btn-sm" onClick={() => {
                  const allFav = c.selectedFiles.every((f) => c.isFavorite(f.id))
                  c.selectedFiles.forEach((f) => { if (c.isFavorite(f.id) === allFav) c.toggleFavorite(f) })
                }}><Icon name="star" size={14} /> {c.selectedFiles.every((f) => c.isFavorite(f.id)) ? '즐겨찾기 빼기' : '즐겨찾기'}</button>
                <button type="button" className="btn btn-ghost btn-sm" onClick={() => c.startMoving(c.selectedFiles)}><Icon name="folder" size={14} /> 옮기기</button>
                <button type="button" className="btn btn-ghost btn-sm cl-danger" onClick={() => c.trashMany(c.selectedFiles)}><Icon name="trash" size={14} /> 삭제</button>
              </>
            )}
          </div>
        ) : (
          <div className="cl-a-chips" aria-label="거르기">
            <ChipMenu label="종류" value={KIND_GROUPS.find((g) => g.key === c.kindFilter)?.label} onClear={() => c.setKindFilter('')}
              items={KIND_GROUPS.map((g) => ({ key: g.key, label: g.label, on: c.kindFilter === g.key, run: () => c.setKindFilter(g.key) }))} />
            <ChipMenu label="등록자" value={c.people.find((p) => p.id === c.personFilter)?.name} onClear={() => c.setPersonFilter(null)}
              items={c.people.map((p) => ({ key: p.id, label: <><Avatar user={p} size="sm" /> {p.name} <span className="muted num">{p.count}</span></>, on: c.personFilter === p.id, run: () => c.setPersonFilter(p.id) }))} />
            {/* 등록자는 바로 옆 거르기 칩과 겹쳐서 빼요 (표 머리글에서는 그대로 정렬돼요. 그때 이 칩은 "정렬"로 보여요) */}
            <ChipMenu label="정렬" value={sortItems.find((s) => s.on)?.label ?? '정렬'} fixed items={sortItems} />
            {c.sortedFiles.length > 0 && <SelectAll total={c.sortedFiles.length} count={c.selected.size} onChange={c.selectAll} />}
          </div>
        )}

        {c.error && <p className="error-banner" style={{ margin: '10px 20px 0' }} role="alert">{c.error}</p>}
        <UploadList c={c} />

        <div className={`file-area cl-a-area ${dragOver ? 'drag' : ''}`}
          onPointerDown={(e) => { touch.current = e.pointerType !== 'mouse'; c.pressed.current = e.target; marquee(e) }} onClick={clearPick}>
          {dragOver && <div className="drop-hint"><Icon name="upload" size={28} />여기에 놓으면 <b>{c.uploadTo}</b>에 올라가요</div>}

          {c.view === 'trash' && c.shownFolders.length > 0 && (
            <section className="cl-a-section" aria-label="지운 폴더">
              <h2 className="cl-a-h2">폴더</h2>
              <ul className="cl-a-folders is-trash">
                {c.shownFolders.map((d) => (
                  <li key={d.id} className={`cl-a-folder${c.pickedFolders.has(d.id) ? ' on' : ''}`} data-pick={`folder:${d.id}`}
                    data-picked={c.pickedFolders.has(d.id) || undefined} onContextMenu={(e) => c.openFolderMenu(e, d, { tile: true })}>
                    <button type="button" className="cl-a-folder-open" onClick={(e) => clickTrashFolder(d, e)}>
                      <FolderTypeIcon size={26} />
                      <span className="cl-a-folder-names">
                        <span>{d.name}</span>
                        <small>{c.countLabel(d.fileCount, d.folderCount) || '비어 있음'} · {ago(d.deletedAt)} 지움</small>
                      </span>
                    </button>
                    <span className="cl-a-folder-acts">
                      <button type="button" className="icon-btn" data-tip="복원" aria-label={`${d.name} 복원`} onClick={() => c.restoreFolders([d])}><Icon name="restore" size={13} /></button>
                      <button type="button" className="icon-btn" data-tip="영구 삭제" aria-label={`${d.name} 영구 삭제`} onClick={() => c.purge([], [d])}><Icon name="trash" size={13} /></button>
                    </span>
                  </li>
                ))}
              </ul>
            </section>
          )}

          {c.subfolders.length > 0 && (
            <section className="cl-a-section" aria-label="폴더">
              <h2 className="cl-a-h2">폴더</h2>
              <ul className="cl-a-folders">
                {c.subfolders.map((d) => (
                  <li key={d.id} className={`cl-a-folder${c.pickedFolders.has(d.id) ? ' on' : ''}${c.isDraggedFolder(d.id) ? ' is-dragged' : ''}${c.dropClass(d.id)}`}
                    data-pick={`folder:${d.id}`} data-picked={c.pickedFolders.has(d.id) || undefined}
                    onContextMenu={(e) => c.openFolderMenu(e, d, { tile: true })} {...c.folderDragProps(d, { tile: true })} {...c.dropProps(d.id)}>
                    <button type="button" className="cl-a-folder-open" onClick={(e) => clickFolder(d, e)}
                      onDoubleClick={(e) => { if (!touch.current && !e.ctrlKey && !e.metaKey && !e.shiftKey) c.goFiles(d.id) }}>
                      <FolderTypeIcon size={26} /> <span>{d.name}</span>
                    </button>
                    <span className="cl-a-folder-acts">
                      <button type="button" className="icon-btn" data-tip="이름 바꾸기" aria-label={`${d.name} 이름 바꾸기`} onClick={() => c.renameFolder(d)}><Icon name="edit" size={13} /></button>
                      <button type="button" className="icon-btn" data-tip="폴더 삭제" aria-label={`${d.name} 삭제`} onClick={() => c.deleteFolder(d)}><Icon name="trash" size={13} /></button>
                    </span>
                  </li>
                ))}
              </ul>
            </section>
          )}

          {c.sortedFiles.length === 0 ? (
            c.shownFolders.length === 0 && (
              <div className="empty">
                {c.loading ? '불러오는 중…' : c.view === 'trash' && (c.kindFilter || c.personFilter != null) ? '고른 조건에 맞는 파일이 없어요.' : c.view === 'trash' && !c.searching ? '휴지통이 비어 있어요.' : c.view === 'all' && !c.searching && !c.tag && !c.kindFilter && c.personFilter == null ? <>아직 파일이 없어요.<br />파일을 이곳에 끌어다 놓거나 <b>새로 만들기 → 파일 올리기</b>를 눌러 주세요.</> : c.view === 'favorites' && c.favorites.size === 0 ? <>아직 즐겨찾기한 파일이 없어요.<br />파일 이름 옆 <Icon name="star" size={13} /> 를 누르면 여기에 모여요.</> : c.kindFilter || c.personFilter != null ? '고른 조건에 맞는 파일이 없어요.' : c.tag && !c.searching ? `'${c.tag}' 태그가 붙은 자료가 없어요.` : c.searching ? '찾는 파일이 없어요.' : <>아직 파일이 없어요.<br />파일을 이곳에 끌어다 놓거나 <b>새로 만들기 → 파일 올리기</b>를 눌러 주세요.</>}
              </div>
            )
          ) : (
            <section className="cl-a-section" aria-label="파일">
              {c.shownFolders.length > 0 && <h2 className="cl-a-h2">파일</h2>}
              {layout === 'grid' ? (
                <ul className="cl-a-grid">
                  {c.shownGroups.map((g) => (
                    <Fragment key={g.key}>
                      {g.label && <li className="fg-group" role="presentation">{g.label} <span className="num">{g.count}</span></li>}
                      {g.files.map((f) => (
                        <li key={f.id} className={`cl-a-gitem${c.selected.has(f.id) ? ' on' : ''}${focusId === f.id ? ' is-focus' : ''}${c.isLeaving(f.id) ? ' is-leaving' : ''}${c.isDragged(f.id) ? ' is-dragged' : ''}${c.flashId === f.id ? ' is-flash' : ''}${c.mergeClass(f)}`} data-file-id={f.id}
                          data-pick={`file:${f.id}`} data-picked={c.selected.has(f.id) || undefined} {...rowProps(f)} {...c.dragProps(f)} {...c.mergeProps(f)}>
                          <button type="button" className="cl-a-gopen" aria-pressed={c.selected.has(f.id)} aria-label={`${f.name} ${c.view === 'trash' ? '정보 보기' : '미리보기'}`}>
                            <span className="cl-a-gthumb"><FileTypeIcon name={f.name} size={52} />{f.versionNo > 1 && <span className="ver fg-ver">v{f.versionNo}</span>}</span>
                            {c.isFavorite(f.id) && <span className="cl-a-gfav" aria-label="즐겨찾기"><Icon name="star" size={14} filled /></span>}
                            <span className="cl-a-gname"><FileTypeIcon name={f.name} size={18} /> <span>{f.name}</span></span>
                            {c.showWhere && <span className="cl-a-gwhere" title={c.whereOf(f)}>{c.whereOf(f)}</span>}
                            <span className="cl-a-gmeta">{f.uploadedBy?.name ?? '-'} · {ago(c.view === 'trash' ? f.deletedAt : f.updatedAt)}</span>
                          </button>
                        </li>
                      ))}
                    </Fragment>
                  ))}
                </ul>
              ) : (
                <div className="file-table-wrap">
                  <table className={`file-table cl-a-table${c.view === 'trash' ? ' is-trash' : ''}`}>
                    <thead>
                      <tr>
                        <th scope="col" aria-sort={ariaSort(c, 'name')}><SortBtn c={c} col="name" label="이름" /></th>
                        <th scope="col" aria-sort={ariaSort(c, 'uploader')}><SortBtn c={c} col="uploader" label="등록자" /></th>
                        <th scope="col" aria-sort={ariaSort(c, 'date')}><SortBtn c={c} col="date" label={c.view === 'trash' ? '삭제일' : '수정일'} /></th>
                        <th scope="col" aria-sort={ariaSort(c, 'size')}><SortBtn c={c} col="size" label="크기" /></th>
                        <th scope="col"><span className="sr-only">동작</span></th>
                      </tr>
                    </thead>
                    <tbody>
                      {c.shownGroups.map((g) => (
                        <Fragment key={g.key}>
                          {g.label && <tr className="file-group"><th scope="rowgroup" colSpan={5}>{g.label} <span className="num">{g.count}</span></th></tr>}
                          {g.files.map((f) => (
                            <tr key={f.id} className={`${c.selected.has(f.id) ? 'is-sel' : ''}${focusId === f.id ? ' is-focus' : ''}${c.isDragged(f.id) ? ' is-dragged' : ''}${c.isLeaving(f.id) ? ' is-leaving' : ''}${c.flashId === f.id ? ' is-flash' : ''}${c.mergeClass(f)}`} data-file-id={f.id}
                              data-pick={`file:${f.id}`} data-picked={c.selected.has(f.id) || undefined} {...rowProps(f)} {...c.dragProps(f)} {...c.mergeProps(f)}>
                              <td>
                                <div className="file-cell">
                                  <button type="button" className="file-name" aria-pressed={c.selected.has(f.id)}>
                                    <FileTypeIcon name={f.name} size={30} />
                                    <span className="cl-a-names">
                                      <span className="file-title">{f.name}</span>
                                      <small className="cl-a-sub">{c.showWhere && `${c.whereOf(f)} · `}{f.uploadedBy?.name ?? '-'} · {formatFull(c.view === 'trash' ? f.deletedAt : f.updatedAt)}</small>
                                    </span>
                                    {c.showWhere && <span className="file-where" title={c.whereOf(f)}><Icon name={f.folderId == null ? 'cloud' : 'folder'} size={12} /> {c.whereOf(f)}</span>}
                                    {f.versionNo > 1 && <span className="ver">v{f.versionNo}</span>}
                                  </button>
                                  {c.view !== 'trash' && <FavBtn c={c} f={f} />}
                                  {c.view !== 'trash' && <FileTags ai={c.aiOf(f)} current={c.tag} onTag={c.toggleTag} />}
                                </div>
                              </td>
                              <td><span className="cl-who"><Avatar user={f.uploadedBy} size="sm" /> {f.uploadedBy?.name ?? '-'}</span></td>
                              <td className="muted">{formatFull(c.view === 'trash' ? f.deletedAt : f.updatedAt)}</td>
                              <td className="muted">{formatBytes(f.sizeBytes)}</td>
                              <td className="row-actions cl-a-acts">
                                {c.view === 'trash' ? (
                                  <button type="button" className="btn btn-sm" onClick={() => c.restore(f)}><Icon name="restore" size={14} /> 복원</button>
                                ) : (
                                  <>
                                    <button type="button" className="icon-btn" data-tip="내려받기" aria-label={`${f.name} 내려받기`} onClick={() => c.download(f)}><Icon name="download" /></button>
                                    <button type="button" className="icon-btn" data-tip="이름 바꾸기" aria-label={`${f.name} 이름 바꾸기`} onClick={() => c.rename(f)}><Icon name="edit" /></button>
                                    <button type="button" className="icon-btn" data-tip="옮기기" aria-label={`${f.name} 옮기기`} onClick={() => c.startMoving([f])}><Icon name="folder" /></button>
                                    <button type="button" className="icon-btn" data-tip="삭제 (휴지통으로)" aria-label={`${f.name} 휴지통으로`} onClick={() => c.trash(f)}><Icon name="trash" /></button>
                                  </>
                                )}
                              </td>
                            </tr>
                          ))}
                        </Fragment>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
              {c.hasMore && <LoadMore key={c.showCount} onMore={c.showMore} />}
            </section>
          )}
        </div>
      </section>

      {/* ── 오른쪽: 정보 칸 ── */}
      {infoOpen && (
        <InfoPanel c={c} file={focusFile} onClose={() => setInfoOpen(false)} onOpen={openFile} aiAsk={aiAsk} />
      )}
    </div>
  )
}

function InfoPanel({ c, file, onClose, onOpen, aiAsk }) {
  const bodyRef = useRef(null)
  const [versions, setVersions] = useState(null)
  const [aiBusy, setAiBusy] = useState(false)
  const [aiError, setAiError] = useState('')
  useEffect(() => {
    setVersions(null)
    setAiError('')
    if (!file || c.view === 'trash') return undefined
    let stop = false
    get(`/api/files/${file.id}`).then((d) => { if (!stop) setVersions(d.versions) }).catch(() => {})
    return () => { stop = true }
  }, [file, c.view])

  const requestAi = async () => {
    setAiBusy(true)
    setAiError('')
    try {
      const ai = await post(`/api/files/${file.id}/ai-summary`)
      c.setAiById((m) => ({ ...m, [file.id]: ai }))
    } catch (e) { setAiError(e.message) } finally { setAiBusy(false) }
  }

  const folderName = c.folderId == null ? c.cloudName : c.byId.get(c.folderId)?.name
  const ai = file ? c.aiOf(file) : null

  // 우클릭 "AI 요약": AI 요약 칸으로 내리고, 한 번도 요약하지 않은 파일이면 바로 요약을 맡겨요
  const askedRef = useRef(null)
  useEffect(() => {
    if (!aiAsk || !file || aiAsk.id !== file.id || askedRef.current === aiAsk.key) return
    askedRef.current = aiAsk.key
    requestAnimationFrame(() => bodyRef.current?.querySelector('.ai-brief')?.scrollIntoView({ block: 'nearest', behavior: 'smooth' }))
    const status = ai?.status ?? null
    if (status == null && c.aiEnabled && ai?.summarizable !== false && !aiBusy) requestAi()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [aiAsk, file])

  return (
    <aside className="cl-a-info" aria-label="정보">
      <header className="cl-a-info-head">
        <h2>{file ? '파일 정보' : c.view === 'trash' ? '휴지통' : c.view === 'favorites' ? '즐겨찾기' : c.view === 'all' ? '최근' : folderName}</h2>
        <button type="button" className="icon-btn" aria-label="정보 칸 닫기" onClick={onClose}><Icon name="close" size={15} /></button>
      </header>
      {!file ? (
        <div className="cl-a-info-empty">
          {c.view === 'trash' ? <Icon name="trash" size={44} /> : c.view === 'favorites' ? <Icon name="star" size={44} /> : c.view === 'all' ? <Icon name="clock" size={44} /> : <FolderTypeIcon size={64} />}
          <p>{c.view === 'trash' ? '파일을 고르면 여기에서 정보를 볼 수 있어요.' : <>파일을 고르면 여기에서 정보와 AI 요약을 볼 수 있어요.<br />두 번 누르면 미리보기가 열려요.</>}</p>
          {c.usage && <dl className="cl-dl">
            <dt>{c.view === 'favorites' ? '즐겨찾기' : c.view === 'all' ? '모든 폴더' : c.folderId == null ? c.cloudName : '이 폴더'}</dt><dd className="num">파일 {c.view === 'favorites' || c.view === 'all' ? c.sortedFiles.length : c.files.length}개{c.subfolders.length ? ` · 폴더 ${c.subfolders.length}개` : ''}</dd>
            <dt>팀 전체</dt><dd className="num">{formatBytes(c.usage.usedBytes)} · 파일 {c.usage.fileCount}개</dd>
          </dl>}
        </div>
      ) : (
        <div className="cl-a-info-body" ref={bodyRef}>
          <button type="button" className="cl-a-info-thumb" onClick={() => onOpen(file)} disabled={c.view === 'trash'} aria-label={`${file.name} 미리보기`}>
            <FileTypeIcon name={file.name} size={72} />
            {c.view !== 'trash' && <span className="cl-a-info-open"><Icon name="eye" size={14} /> 미리보기</span>}
          </button>
          <h3 className="cl-a-info-name">{file.name}</h3>
          {c.view !== 'trash' && (
            <div className="cl-a-info-acts">
              <button type="button" className="btn btn-surface btn-sm" onClick={() => c.download(file)}><Icon name="download" size={14} /> 내려받기</button>
              <FavBtn c={c} f={file} big />
              <button type="button" className="icon-btn" data-tip="이름 바꾸기" aria-label="이름 바꾸기" onClick={() => c.rename(file)}><Icon name="edit" /></button>
              <button type="button" className="icon-btn" data-tip="옮기기" aria-label="옮기기" onClick={() => c.startMoving([file])}><Icon name="folder" /></button>
              <button type="button" className="icon-btn" data-tip="삭제" aria-label="삭제" onClick={() => c.trash(file)}><Icon name="trash" /></button>
            </div>
          )}
          {c.view === 'trash' && <button type="button" className="btn btn-sm" onClick={() => c.restore(file)}><Icon name="restore" size={14} /> 복원</button>}
          <dl className="cl-dl">
            <dt>위치</dt><dd>{file.folderId == null ? c.cloudName : pathName(c.byId.get(file.folderId) ?? { name: '폴더' }, c.byId)}</dd>
            <dt>등록자</dt><dd><span className="cl-who"><Avatar user={file.uploadedBy} size="sm" /> {file.uploadedBy?.name ?? '-'}</span></dd>
            <dt>크기</dt><dd className="num">{formatBytes(file.sizeBytes)}</dd>
            <dt>{c.view === 'trash' ? '삭제일' : '수정일'}</dt><dd className="num">{formatFull(c.view === 'trash' ? file.deletedAt : file.updatedAt)}</dd>
            <dt>등록일</dt><dd className="num">{formatFull(file.createdAt)}</dd>
          </dl>
          {c.view !== 'trash' && (ai?.summarizable !== false || (ai?.lines?.length ?? 0) > 0) && (
            <FileAiBrief ai={ai} enabled={c.aiEnabled} canMake={ai?.summarizable !== false} busy={aiBusy} error={aiError} onRequest={requestAi} current={c.tag} onTag={c.toggleTag} />
          )}
          {versions && (
            <section className="cl-a-versions">
              <h3><Icon name="history" size={15} /> 버전 {versions.length}개</h3>
              <ol>
                {versions.slice(0, 4).map((v, i) => (
                  <li key={v.id}>
                    <span className="ver">v{v.versionNo}</span>
                    <span>{v.uploadedBy?.name ?? '알 수 없음'}{i === 0 && <b className="version-latest">최신</b>}</span>
                    <span className="muted num">{ago(v.createdAt)}</span>
                  </li>
                ))}
              </ol>
            </section>
          )}
        </div>
      )}
    </aside>
  )
}

/** 즐겨찾기 별: 켜져 있으면 늘 보이고(노란 별), 꺼져 있으면 줄에 마우스를 올렸을 때만 보여요 */
function FavBtn({ c, f, big }) {
  const on = c.isFavorite(f.id)
  return (
    <button type="button" className={`icon-btn cl-fav${on ? ' is-on' : ''}${big ? ' is-big' : ''}`} aria-pressed={on}
      aria-label={on ? `${f.name} 즐겨찾기에서 빼기` : `${f.name} 즐겨찾기에 넣기`} data-tip={on ? '즐겨찾기에서 빼기' : '즐겨찾기'}
      onClick={(e) => { e.stopPropagation(); c.toggleFavorite(f) }}>
      <Icon name="star" size={big ? 16 : 14} filled={on} />
    </button>
  )
}

/**
 * 왼쪽 폴더 목록에서 펼친 폴더들. 처음엔 가장 바깥만 펼쳐져 있고, 펼친 상태는 이 기기에 팀마다 기억해요.
 * 지금 보고 있는 폴더의 위 폴더들은 저절로 펼쳐요 (어디 있는지 보이게)
 */
function useFolderTree(teamId, path) {
  const key = `orbit.cloud.openFolders.${teamId}`
  const [open, setOpen] = useState(() => readOpen(key))
  useEffect(() => { setOpen(readOpen(key)) }, [key])

  const save = (next) => {
    try { localStorage.setItem(key, JSON.stringify([...next])) } catch { /* 저장이 막혀도 이번 화면에서는 돼요 */ }
    return next
  }
  const setFolder = (id, value) => setOpen((cur) => {
    if (cur.has(id) === value) return cur
    const next = new Set(cur)
    if (value) next.add(id)
    else next.delete(id)
    return save(next)
  })

  // 지금 폴더의 위 폴더들 (맨 끝 = 지금 폴더는 빼요)
  const ancestors = path.slice(0, -1).map((p) => p.id).join(',')
  useEffect(() => {
    if (!ancestors) return
    setOpen((cur) => {
      const ids = ancestors.split(',').map(Number)
      if (ids.every((id) => cur.has(id))) return cur
      return save(new Set([...cur, ...ids]))
    })
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [ancestors, key])

  return {
    rootOpen: !open.has(ROOT_CLOSED),
    toggleRoot: () => setFolder(ROOT_CLOSED, !open.has(ROOT_CLOSED)),
    isOpen: (id) => open.has(id),
    toggle: (id) => setFolder(id, !open.has(id)),
    expand: (id) => setFolder(id, true),
  }
}

const ROOT_CLOSED = 0 // 가장 바깥은 펼친 것이 기본이라, 접었을 때만 적어요 (폴더 번호는 1부터)

function readOpen(key) {
  try {
    const list = JSON.parse(localStorage.getItem(key) ?? '[]')
    return new Set(Array.isArray(list) ? list.filter(Number.isFinite) : [])
  } catch {
    return new Set()
  }
}

/** 파일을 끌고 접힌 폴더 위에 이만큼 머무르면 펼쳐요 */
const DRAG_OPEN_MS = 800

function FolderNode({ f, depth, c, tree }) {
  const kids = c.children(f.id)
  const on = c.browsing && c.folderId === f.id
  const open = kids.length > 0 && tree.isOpen(f.id)
  const dropping = c.dropClass(f.id) !== ''
  useEffect(() => {
    if (!dropping || open || !kids.length) return undefined
    const t = setTimeout(() => tree.expand(f.id), DRAG_OPEN_MS)
    return () => clearTimeout(t)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [dropping, open, kids.length, f.id])
  return (
    <li>
      <div className={`tree-row ${on ? 'on' : ''}${c.dropClass(f.id)}`} style={{ paddingLeft: 4 + depth * 14 }}
        onContextMenu={(e) => c.openFolderMenu(e, f)} {...c.folderDragProps(f)} {...c.dropProps(f.id)}>
        {kids.length > 0 ? (
          <button type="button" className={`tree-caret${open ? ' is-open' : ''}`} aria-expanded={open}
            aria-label={`${f.name} 하위 폴더 ${open ? '접기' : '펼치기'}`} onClick={() => tree.toggle(f.id)}>
            <Icon name="chevron" size={13} />
          </button>
        ) : <span className="tree-caret is-empty" aria-hidden="true" />}
        <button type="button" className="tree-btn" onClick={() => c.goFiles(f.id)}><Icon name="folder" size={15} /> <span>{f.name}</span></button>
        <button type="button" className="icon-btn tree-act" data-tip="폴더 이름 바꾸기" aria-label={`${f.name} 이름 바꾸기`} onClick={() => c.renameFolder(f)}><Icon name="edit" size={13} /></button>
        <button type="button" className="icon-btn tree-act" data-tip="폴더 삭제" aria-label={`${f.name} 삭제`} onClick={() => c.deleteFolder(f)}><Icon name="trash" size={13} /></button>
      </div>
      {open && <ul>{kids.map((k) => <FolderNode key={k.id} f={k} depth={depth + 1} c={c} tree={tree} />)}</ul>}
    </li>
  )
}

const ariaSort = (c, col) => (c.sort.key !== col ? undefined : c.sort.dir === 'asc' ? 'ascending' : 'descending')

function SortBtn({ c, col, label }) {
  const on = c.sort.key === col
  return (
    <button type="button" className={`th-sort${on ? ' is-on' : ''}`} onClick={() => c.sortBy(col)}>
      {label}<Icon name="chevronDown" size={12} className={`th-sort-ic${on && c.sort.dir === 'asc' ? ' is-asc' : ''}`} />
    </button>
  )
}

/** 거르기 칩: 누르면 고르는 메뉴가 열려요. 고른 값이 있으면 칩이 파랗고 ✕ 로 풀어요 */
function ChipMenu({ label, value, items, onClear, fixed }) {
  const [open, setOpen] = useState(false)
  const ref = useRef(null)
  useEffect(() => {
    if (!open) return undefined
    const off = (e) => { if (!ref.current?.contains(e.target)) setOpen(false) }
    const esc = (e) => { if (e.key === 'Escape') setOpen(false) }
    document.addEventListener('mousedown', off)
    document.addEventListener('keydown', esc)
    return () => { document.removeEventListener('mousedown', off); document.removeEventListener('keydown', esc) }
  }, [open])
  const active = value && !fixed
  return (
    <span className="cl-chip-wrap" ref={ref}>
      <button type="button" className={`cl-chip${active ? ' on' : ''}`} aria-expanded={open} onClick={() => setOpen((o) => !o)} disabled={items.length === 0}>
        {fixed ? <><Icon name="sliders" size={13} /> {value}</> : value ?? label}
        {!active && <Icon name="chevronDown" size={13} />}
      </button>
      {active && <button type="button" className="cl-chip-x" aria-label={`${label} 거르기 풀기`} onClick={() => { setOpen(false); onClear() }}><Icon name="close" size={12} /></button>}
      {open && (
        <div className="cl-menu" role="menu">
          {items.map((it) => (
            <button key={it.key} type="button" role="menuitemradio" aria-checked={it.on} className={it.on ? 'on' : ''} onClick={() => { it.run(); setOpen(false) }}>
              {it.label}{it.on && <Icon name="check" size={14} className="cl-menu-check" />}
            </button>
          ))}
        </div>
      )}
    </span>
  )
}

/** "방금 · 3분 전 · 2시간 전 · 어제 · 5일 전 · 2026. 10. 3." */
export function ago(iso) {
  if (!iso) return '-'
  const ms = Date.now() - Date.parse(iso)
  const m = Math.floor(ms / 60000)
  if (m < 1) return '방금'
  if (m < 60) return `${m}분 전`
  const h = Math.floor(m / 60)
  if (h < 24) return `${h}시간 전`
  const d = Math.floor(h / 24)
  if (d === 1) return '어제'
  if (d < 7) return `${d}일 전`
  return new Date(iso).toLocaleDateString('ko-KR')
}

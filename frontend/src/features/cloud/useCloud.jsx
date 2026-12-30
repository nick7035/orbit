import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { del, get, patch, post, put, upload } from '../../api.js'
import { onStatus, subscribe } from '../../realtime.js'
import Icon from '../../components/Icon.jsx'
import MoveDialog, { pathName } from './MoveDialog.jsx'
import Modal from '../../components/Modal.jsx'
import { useAsk } from '../../components/AskDialog.jsx'
import FilePreview, { forgetPreviewLinks } from './FilePreview.jsx'
import ShareDialog from './ShareDialog.jsx'
import { useUploadConfirm } from '../../components/UploadConfirm.jsx'
import { useWorkspace } from '../../components/AppShell.jsx'
import DupDialog, { uniqueName } from './DupDialog.jsx'
import { ContextMenu, MenuSettings } from './CloudMenu.jsx'
import { MENU_ITEMS, loadMenuConfig, saveMenuConfig } from './cloudMenu.js'
import { matchText, matchesFile } from './cloudSearch.js'
import { DEFAULT_SORT, dateGroups, nextSort, sortFiles, sortFolders } from './cloudSort.js'
import { startMessage, startTools } from '../../lib/appStart.js'
import { launchPrompt, zipFolderName } from '../../lib/launchPrompt.js'
import { splitKeys } from '../../lib/marquee.js'
import { canDrop, dragZone, isDesignFolder, isInside } from './folderMove.js'
import { latestDeletedAt, purgeQueries } from './trashRequest.js'
import { isMenuOff } from '../../teamMenus.js'
import { josa, particle } from '../../josa.js'

/*
 * 팀 클라우드의 상태와 동작이에요 (화면은 CloudPage).
 * 예전 화면의 동작을 그대로 옮겨 왔어요: 폴더·파일 목록, 올리기(2GB, 새 버전),
 * 끌어서 옮기기 + 되돌리기, 삭제·복원·휴지통 비우기 확인, 이름 바꾸기, 내려받기, 검색(이름·등록자),
 * AI 태그로 거르기, AI 요약 실시간 반영, 정렬·날짜별 묶음.
 * 새로 더한 것: 종류·등록자로 거르기(화면에서), 여러 개 골라서 한꺼번에 처리, 즐겨찾기.
 * 팀원이 만든 것(fix/cloud-code-board-ui)도 그대로 옮겨 왔어요: 입력하는 대로 찾기(초성 포함),
 * Shift 로 범위 고르기, 우클릭 메뉴(+ 메뉴 설정), 채팅방·회의 채팅방에 공유, 같은 이름 파일 올릴 때 묻기.
 */

/** 한 번에 그리는 파일 수. 아래로 내리면 이만큼씩 이어서 보여 줘요 (수백 개를 한꺼번에 그리면 체크 하나도 느려요) */
const SHOW_STEP = 60

export const MAX_BYTES = 2 * 1024 * 1024 * 1024

/** 여러 요청이 모두 끝날 때까지 기다리고, 실패가 있으면 몇 개인지 알려요 */
async function allOrReport(requests) {
  const results = await Promise.allSettled(requests)
  const bad = results.filter((r) => r.status === 'rejected')
  if (!bad.length) return
  const reason = bad[0].reason?.message ?? ''
  throw new Error(results.length > 1 ? `${results.length}개 중 ${bad.length}개를 처리하지 못했어요. ${reason}` : reason)
}
const DRAG_TYPE = 'application/x-orbit-cloud-items' // 담는 모양이 바뀌면 이름도 바꿔요 (배포 전에 열어 둔 창의 것은 무시)
export const isFileDrag = (e) => e.dataTransfer?.types?.includes(DRAG_TYPE)
export const isUploadDrag = (e) => e.dataTransfer?.types?.includes('Files')

/** 파일 종류 묶음 (서버의 kind 를 사람이 고르기 쉬운 몇 가지로) */
export const KIND_GROUPS = [
  { key: 'doc', label: '문서', kinds: ['DOC', 'PDF', 'TEXT'] },
  { key: 'slide', label: '발표 자료', kinds: ['SLIDE'] },
  { key: 'sheet', label: '표', kinds: ['SHEET'] },
  { key: 'media', label: '사진·영상', kinds: ['IMAGE', 'VIDEO', 'AUDIO'] },
  { key: 'etc', label: '기타', kinds: ['ARCHIVE', 'OTHER'] },
]
export const kindGroupOf = (kind) => KIND_GROUPS.find((g) => g.kinds.includes(kind))?.key ?? 'etc'

export default function useCloud({ teamId, openFileId, openVersionId, onOpenedFile, openFolderId, onOpenedFolder }) {
  const dialog = useAsk()
  // 개인 공간은 "팀" 을 뗀 이름(클라우드)으로 불러요
  const { teams } = useWorkspace()
  const team = teams?.find((t) => String(t.id) === String(teamId))
  const personal = !!team?.personal
  const docsOn = personal && !isMenuOff(team, 'docs') // 문서 메뉴를 껐으면 만들어도 열 화면이 없어요
  const cloudName = personal ? '내 클라우드' : '팀 클라우드' // 가장 바깥 자리의 이름이기도 해요 (드라이브의 "내 드라이브")
  const navigate = useNavigate()
  const [folders, setFolders] = useState([])
  const [folderId, setFolderId] = useState(null)
  const [files, setFiles] = useState([])
  const [filesFolder, setFilesFolder] = useState(null)
  const [zipBusy, setZipBusy] = useState(null) // ZIP 을 준비 중인 폴더 번호
  const [view, setView] = useState('files') // files(폴더 하나) | all(최근: 모든 폴더의 파일) | trash | favorites
  const [query, setQuery] = useState('')
  const [tag, setTag] = useState('')
  const [aiById, setAiById] = useState({})
  const [aiEnabled, setAiEnabled] = useState(true)
  const [usage, setUsage] = useState(null)
  const [uploads, setUploads] = useState([])
  const [preview, setPreview] = useState(null)
  const [previewVersion, setPreviewVersion] = useState(null) // 링크로 받은 버전 { fileId, versionId }. 다른 파일로 넘기거나 닫으면 잊어요
  useEffect(() => {
    setPreviewVersion((v) => (v && v.fileId !== preview ? null : v))
  }, [preview])
  const [moving, setMoving] = useState(null) // 옮길 곳을 고르는 중: { files, folders }
  const [confirming, setConfirming] = useState(null)
  const [confirmBusy, setConfirmBusy] = useState(false)
  const [error, setError] = useState('')
  const [dragging, setDragging] = useState(null) // 끌고 있는 것 { files, folders } (고른 것을 끌면 고른 것 모두)
  const [dropTarget, setDropTarget] = useState(undefined)
  const [leavingIds, setLeavingIds] = useState(() => new Set()) // 옮겨지며 사라지는 중인 파일 id
  const [toast, setToast] = useState(null)
  const [restoring, setRestoring] = useState(null) // 복원 확인 창 { list, target, picking }
  const [flashId, setFlashId] = useState(null) // "폴더에서 보기"로 찾아간 파일 (잠깐 반짝여요)
  const [loading, setLoading] = useState(true)
  // 화면에서 거르기 + 여러 개 고르기
  const [kindFilter, setKindFilter] = useState('')
  const [personFilter, setPersonFilter] = useState(null) // 등록자 id
  const [selected, setSelected] = useState(() => new Set())
  const [pickedFolders, setPickedFolders] = useState(() => new Set())
  const [trashFolders, setTrashFolders] = useState([]) // 휴지통의 맨 위 폴더
  const pressed = useRef(null) // 목록에서 마지막으로 누른 곳 (dragstart 는 늘 줄이라 어디를 잡았는지 몰라요)
  const inputRef = useRef(null)
  // 즐겨찾기 (사람마다 따로 서버에 저장해요). 누르면 바로 바뀌고, 저장에 실패하면 되돌려요
  const [favorites, setFavorites] = useState(() => new Set())
  const isFavorite = (id) => favorites.has(id)
  const flipFavorite = (id, on) => setFavorites((s) => {
    const n = new Set(s)
    if (on) n.add(id)
    else n.delete(id)
    return n
  })
  const toggleFavorite = async (f) => {
    const on = !favorites.has(f.id)
    flipFavorite(f.id, on)
    try {
      if (on) await put(`/api/files/${f.id}/favorite`)
      else await del(`/api/files/${f.id}/favorite`)
    } catch (e) {
      flipFavorite(f.id, !on)
      setError(e.message)
    }
  }
  const filesSeq = useRef(0)
  const loadError = useRef('') // 목록을 받지 못한 까닭
  const foldersRef = useRef([])
  const anchorRef = useRef(null) // Shift 로 범위를 고를 때의 시작 파일
  const [menu, setMenu] = useState(null) // 우클릭 메뉴: { x, y, kind, targets | folder }
  const [menuCfg, setMenuCfg] = useState(loadMenuConfig)
  const [menuSetting, setMenuSetting] = useState(false)
  const [sharing, setSharing] = useState(null) // 채팅방에 공유할 파일들
  const [liveMeeting, setLiveMeeting] = useState(undefined) // undefined 확인 중 · null 진행 중인 회의 없음
  const [dupAsk, setDupAsk] = useState(null) // 같은 이름 파일을 올릴 때 묻는 창
  const confirmUpload = useUploadConfirm() // 올리기 전 미리보기·확인 창

  const searching = query.trim() // 입력하는 대로 바로 찾아요 (초성 포함)
  const isSearching = searching !== ''
  useEffect(() => { foldersRef.current = folders }, [folders])

  const byId = useMemo(() => new Map(folders.map((f) => [f.id, f])), [folders])
  const children = useCallback((pid) => folders.filter((f) => (f.parentId ?? null) === pid), [folders])
  const path = useMemo(() => {
    const out = []
    let cur = folderId ? byId.get(folderId) : null
    while (cur) {
      out.unshift(cur)
      cur = cur.parentId ? byId.get(cur.parentId) : null
    }
    return out
  }, [folderId, byId])

  const foldersSeq = useRef(0)
  const loadFolders = useCallback(() => {
    const seq = ++foldersSeq.current // 늦게 온 옛 목록이 새 목록을 덮지 않게
    return get(`/api/teams/${teamId}/folders`).then((list) => {
      if (seq === foldersSeq.current) setFolders(list)
      return list
    })
  }, [teamId])
  const loadUsage = useCallback(() => get(`/api/teams/${teamId}/storage`).then(setUsage), [teamId])
  const loadFiles = useCallback(async () => {
    const seq = ++filesSeq.current
    try {
      let list
      let missed = false
      let gone = []
      if (view === 'trash') [list, gone] = await Promise.all([get(`/api/teams/${teamId}/trash`), get(`/api/teams/${teamId}/trash/folders`)])
      else if (tag) list = await get(`/api/teams/${teamId}/files?tag=${encodeURIComponent(tag)}`)
      else if (view === 'favorites') {
        list = await get(`/api/teams/${teamId}/favorites`)
        setFavorites(new Set(list.map((f) => f.id)))
      } else if (isSearching || view === 'all') {
        // '최근'은 모든 폴더의 파일을 한 목록으로 보여 줘요 (서버는 폴더 하나씩만 줘서 폴더마다 받아 모아요)
        // 초성 검색도 서버가 못 해서, 팀 전체 파일을 받아 화면에서 걸러요
        // 그사이 지워진 폴더 하나 때문에 검색 전체가 실패하지 않게, 받은 폴더만 모아요
        const roots = [null, ...foldersRef.current.map((f) => f.id)]
        const lists = await Promise.allSettled(roots.map((id) => get(`/api/teams/${teamId}/files${id ? `?folderId=${id}` : ''}`)))
        const ok = lists.filter((r) => r.status === 'fulfilled')
        if (!ok.length) throw lists[0].reason
        list = ok.flatMap((r) => r.value)
        // 지워진 폴더(404)가 아닌데 못 받았으면, 목록이 다인 것처럼 보이지 않게 알려요
        missed = lists.some((r) => r.status === 'rejected' && r.reason?.status !== 404)
      } else list = await get(`/api/teams/${teamId}/files${folderId ? `?folderId=${folderId}` : ''}`)
      if (seq !== filesSeq.current) return
      // 목록을 못 받았던 오류만 지워요. 옮기기 · 복원이 실패한 까닭은 새로 받아도 남아야 읽을 수 있어요
      const partial = missed ? '일부 폴더를 불러오지 못해서 빠진 파일이 있을 수 있어요. 잠시 뒤 다시 열어 주세요.' : ''
      setError((shown) => (!shown || shown === loadError.current ? partial : shown))
      loadError.current = partial
      setFiles(list)
      setTrashFolders(gone)
      setFilesFolder(view === 'files' && !isSearching && !tag ? folderId : null)
      setAiById({})
    } catch (e) {
      if (seq === filesSeq.current) {
        loadError.current = e.message
        setError(e.message)
      }
    } finally {
      if (seq === filesSeq.current) setLoading(false)
    }
  }, [teamId, folderId, view, isSearching, tag])

  useEffect(() => { loadFolders().catch((e) => setError(e.message)) }, [loadFolders])
  useEffect(() => { setError(''); loadFiles() }, [loadFiles])
  // 늦게 부르는 곳(이동 뒤 새로고침·되돌리기)은 그때의 최신 loadFiles 를 써요 (다른 폴더로 옮긴 뒤 앞 폴더 목록이 덮지 않게)
  // 초성 검색 · 최근을 보는 중에 폴더 목록이 늦게 오거나 바뀌면 그 폴더들까지 다시 찾아요
  // (검색을 막 시작할 때는 위 loadFiles 가 이미 불러요)
  const searchFolderKey = view !== 'trash' && view !== 'favorites' && !tag && (isSearching || view === 'all') ? `S:${folders.map((f) => f.id).join(',')}` : ''
  const prevFolderKey = useRef('')
  useEffect(() => {
    const prev = prevFolderKey.current
    prevFolderKey.current = searchFolderKey
    if (prev && searchFolderKey && prev !== searchFolderKey) loadFilesRef.current()
  }, [searchFolderKey])
  useEffect(() => { loadUsage().catch(() => {}) }, [loadUsage])
  useEffect(() => {
    get(`/api/teams/${teamId}/favorites`).then((list) => setFavorites(new Set(list.map((f) => f.id)))).catch(() => {})
  }, [teamId])
  useEffect(() => {
    get(`/api/teams/${teamId}/ai-settings`).then((s) => setAiEnabled(s.fileSummary)).catch(() => {})
  }, [teamId])
  // 보는 곳이 바뀌면 고른 것·거르기를 풀어요
  useEffect(() => { setSelected(new Set()); setPickedFolders(new Set()) }, [folderId, view, searching, tag])
  useEffect(() => { setPersonFilter(null); setKindFilter('') }, [folderId, view])

  const loadFilesRef = useRef(loadFiles)
  useEffect(() => { loadFilesRef.current = loadFiles }, [loadFiles])
  useEffect(() => {
    const off = subscribe(`/topic/teams/${teamId}/cloud`, (event) => {
      if (event.type === 'FILE_AI_UPDATED') setAiById((m) => ({ ...m, [event.fileId]: event.ai }))
    })
    let first = true
    const offStatus = onStatus((s) => {
      if (s !== 'connected') return
      if (first) first = false
      else loadFilesRef.current()
    })
    return () => { off(); offStatus() }
  }, [teamId])

  const aiOf = (f) => aiById[f.id] ?? f.ai
  const goFiles = (id) => { setPreview(null); setView('files'); setTag(''); setQuery(''); setFolderId(id) }
  // 태그를 열기 전에 보던 곳 (태그에서 다른 태그로 옮겨도 처음 보던 곳을 기억해요)
  const beforeTag = useRef({ view: 'files', query: '' })
  const openTag = (t) => {
    if (!tag) beforeTag.current = { view, query }
    setView('files'); setQuery(''); setTag(t)
  }
  // 태그를 풀고 보던 곳(폴더·최근·즐겨찾기·검색 결과)으로 돌아가요
  const closeTag = () => { setView(beforeTag.current.view); setQuery(beforeTag.current.query); setTag('') }
  // 보고 있는 태그를 다시 누르면 풀어요
  const toggleTag = (t) => (t === tag ? closeTag() : openTag(t))
  const openRecent = () => { setPreview(null); setFolderId(null); setView('all'); setTag(''); setQuery(''); setSort(DEFAULT_SORT) }
  const openFavorites = () => { setPreview(null); setView('favorites'); setTag(''); setQuery('') }
  const openTrash = () => { setPreview(null); setView('trash'); setQuery(''); setTag('') }
  // 입력하는 대로 찾아요. 휴지통·태그에서는 그 안에서 거르고, Enter 를 누르면 나와서 전체에서 찾아요
  const search = () => { if (view === 'trash') setView('files'); setTag('') }
  useEffect(() => {
    if (openFileId) {
      setPreview(openFileId)
      setPreviewVersion(openVersionId ? { fileId: openFileId, versionId: openVersionId } : null)
      onOpenedFile?.()
    }
  }, [openFileId, openVersionId, onOpenedFile])

  // 알림의 ?folder= 로 폴더를 바로 열어요. 목록을 성공해서 받은 뒤에 있는 번호인지 보고,
  // 없으면 (열어 둔 채 새 폴더 알림을 누른 경우) 한 번 더 받아서 봐요. 목록을 못 받으면 지워졌다고 하지 않아요
  useEffect(() => {
    if (!openFolderId) return undefined
    let alive = true
    ;(async () => {
      try {
        let list = await loadFolders()
        if (!list.some((f) => f.id === openFolderId)) list = await loadFolders()
        if (!alive) return
        if (list.some((f) => f.id === openFolderId)) goFiles(openFolderId)
        else setToast({ key: Date.now(), text: '폴더를 찾지 못했어요. 지워졌을 수 있어요' })
      } catch {
        // 목록을 못 받았어요. 원래의 오류 표시만 남겨요
      }
      if (alive) onOpenedFolder?.()
    })()
    return () => { alive = false }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [openFolderId])

  // ---------------------------------------------------------- 올리기
  const dupSeq = useRef(0) // 창마다 새로 그려서 앞 파일의 이름·선택이 남지 않게
  const dupQueue = useRef(Promise.resolve()) // 올리기가 겹쳐도 묻는 창은 하나씩
  const askDup = (info) => {
    const next = dupQueue.current.then(() => new Promise((resolve) => setDupAsk({ ...info, resolve, key: ++dupSeq.current })))
    dupQueue.current = next
    return next
  }
  /**
   * 올리기 확인 창에 띄울 알림: 다른 폴더에 같은 이름의 파일이 있으면 "'테스트'에도 같은 이름의 파일이 있어요".
   * 같은 사진을 두 번 올리는 실수를 줄여요. 결과: Map(파일 이름 → 알림 글)
   */
  const otherFolderHints = async (list, target) => {
    const out = new Map()
    const names = [...new Set(list.map((f) => f.name))].slice(0, 30)
    await Promise.all(names.map(async (n) => {
      try {
        const found = await get(`/api/teams/${teamId}/files?q=${encodeURIComponent(n)}`)
        const places = [...new Set(found.filter((f) => f.name === n && (f.folderId ?? null) !== target).map((f) => (f.folderId == null ? '폴더 밖' : folderLabel(f.folderId))))]
        if (!places.length) return
        const shown = places.slice(0, 2).map((p) => `'${p}'`).join(', ')
        out.set(n, `${shown}${places.length > 2 ? ` 외 ${places.length - 2}곳` : ''}에도 같은 이름의 파일이 있어요`)
      } catch { /* 알림은 못 띄워도 올리기는 할 수 있어요 */ }
    }))
    return out
  }
  const startUpload = async (picked) => {
    if (!picked?.length) return
    const target = view === 'files' ? folderId : null // 검색·태그 보기 중에도 보던 폴더에 올려요
    // 어떤 파일을 올리는지 미리 보여 주고 확인을 받아요 (뺀 파일은 안 올려요)
    const where = target ? `${cloudName} · ${path.map((f) => f.name).join(' / ')}` : cloudName
    const list = await confirmUpload.ask(picked, { where, hintsFor: (files) => otherFolderHints(files, target) })
    if (!list?.length) return
    // 같은 폴더에 같은 이름이 있으면 올리기 전에 물어봐요 (새 버전으로 올릴지, 이름을 바꿀지)
    let taken = new Map()
    try {
      const cur = await get(`/api/teams/${teamId}/files${target ? `?folderId=${target}` : ''}`)
      taken = new Map(cur.map((f) => [f.name, f]))
    } catch { /* 확인하지 못하면 서버가 같은 이름을 새 버전으로 올려요 */ }
    let all = null // "남은 파일에도 같게" 를 고르면 이후 같은 이름은 묻지 않아요
    for (const original of list) {
      let file = original
      if (original.size <= MAX_BYTES && taken.has(original.name)) {
        const auto = all !== null
        const names = new Set(taken.keys())
        const choice = auto ? all : await askDup({ file: original, existing: taken.get(original.name), suggest: uniqueName(original.name, names), taken: names, many: list.length > 1 })
        if (choice.action === 'cancel') return
        if (choice.all) all = { action: choice.action }
        if (choice.action === 'skip') continue
        if (choice.action === 'rename') {
          const name = auto ? uniqueName(original.name, names) : choice.name
          file = new File([original], name, { type: original.type, lastModified: original.lastModified })
        }
      }
      taken.set(file.name, taken.get(file.name) ?? { name: file.name })
      const key = `${Date.now()}-${Math.random()}`
      if (file.size > MAX_BYTES) {
        setUploads((u) => [...u, { key, name: file.name, progress: 0, error: '2GB 보다 큰 파일은 올릴 수 없어요.' }])
        continue
      }
      const { promise, abort } = upload(`/api/teams/${teamId}/files`, file, { folderId: target },
        (p) => setUploads((u) => u.map((x) => (x.key === key ? { ...x, progress: p } : x))))
      setUploads((u) => [...u, { key, name: file.name, progress: 0, abort }])
      promise
        .then((res) => {
          if (res.newVersion && res.file?.id) forgetPreviewLinks(res.file.id) // 옛 버전 미리보기 링크를 버려요
          setUploads((u) => u.map((x) => (x.key === key ? { ...x, progress: 1, done: true, note: res.newVersion ? `v${res.file.versionNo} 로 올렸어요` : '완료' } : x)))
          setTimeout(() => setUploads((u) => u.filter((x) => x.key !== key)), 2500)
          loadFilesRef.current()
          loadUsage()
        })
        .catch((e) => setUploads((u) => (/취소/.test(e.message ?? '')
          ? u.filter((x) => x.key !== key) // 내가 취소한 건 오류로 남기지 않아요
          : u.map((x) => (x.key === key ? { ...x, error: e.message } : x)))))
    }
  }
  const pickFiles = () => inputRef.current?.click()

  // ---------------------------------------------------------- 정렬 · 거르기
  const [sort, setSort] = useState(DEFAULT_SORT)
  const sortBy = (key) => setSort(nextSort(sort, key))
  const people = useMemo(() => {
    const m = new Map()
    for (const f of files) if (f.uploadedBy && (view !== 'favorites' || favorites.has(f.id))) m.set(f.uploadedBy.id, { ...f.uploadedBy, count: (m.get(f.uploadedBy.id)?.count ?? 0) + 1 })
    return [...m.values()].sort((a, b) => b.count - a.count)
  }, [files, view, favorites])
  const filtered = useMemo(() => files.filter((f) => (view !== 'favorites' || favorites.has(f.id)) &&
    (!isSearching || matchesFile(f, searching)) &&
    (!kindFilter || kindGroupOf(f.kind) === kindFilter) && (personFilter == null || f.uploadedBy?.id === personFilter)),
  [files, kindFilter, personFilter, view, favorites, isSearching, searching])
  const sortedFiles = useMemo(() => sortFiles(filtered, sort, view === 'trash'), [filtered, sort, view])
  const grouped = sort.key === 'date'
  const fileGroups = useMemo(
    () => (grouped ? dateGroups(sortedFiles, view === 'trash') : [{ key: 'all', label: null, files: sortedFiles }]),
    [sortedFiles, grouped, view],
  )
  const [showCount, setShowCount] = useState(SHOW_STEP)
  useEffect(() => { setShowCount(SHOW_STEP) }, [folderId, view, searching, tag, sort.key, sort.dir, kindFilter, personFilter])
  const showMore = useCallback(() => setShowCount((n) => n + SHOW_STEP), [])
  // "폴더에서 보기"로 찾아간 파일은 아래쪽에 있어도 그려 둬요
  const flashIndex = flashId == null ? -1 : sortedFiles.findIndex((f) => f.id === flashId)
  useEffect(() => {
    if (flashIndex >= 0) setShowCount((n) => Math.max(n, flashIndex + SHOW_STEP))
  }, [flashIndex])
  const hasMore = sortedFiles.length > showCount
  // 묶음의 개수(count)는 아직 안 그린 파일까지 세요
  const shownGroups = useMemo(() => {
    let left = showCount
    const out = []
    for (const g of fileGroups) {
      if (left <= 0) break
      out.push({ ...g, count: g.files.length, files: g.files.slice(0, left) })
      left -= g.files.length
    }
    return out
  }, [fileGroups, showCount])
  // 미리보기에서 이전·다음 파일로 넘기기: 지금 목록(정렬·검색·거르기 그대로)의 순서를 따라요
  const previewNav = useMemo(() => {
    const i = preview == null ? -1 : sortedFiles.findIndex((f) => f.id === preview)
    if (i < 0) return undefined // 목록 밖에서 연 파일(알림·채팅 등)은 넘기지 않아요
    const prev = sortedFiles[i - 1] ?? null
    const next = sortedFiles[i + 1] ?? null
    return {
      index: i, total: sortedFiles.length, prev, next,
      onPrev: () => prev && setPreview(prev.id),
      onNext: () => next && setPreview(next.id),
    }
  }, [preview, sortedFiles])
  const browsing = view === 'files' && !searching && !tag
  const canUpload = view === 'files' || view === 'all'
  // 여러 폴더의 파일이 섞여 보일 때(최근·즐겨찾기·검색·태그)는 파일마다 어느 폴더에 있는지 같이 보여요
  const showWhere = view !== 'trash' && !browsing
  const whereOf = (f) => (f.folderId == null ? cloudName : byId.has(f.folderId) ? pathName(byId.get(f.folderId), byId) : '폴더')
  const subfolders = browsing && !kindFilter && personFilter == null ? sortFolders(children(folderId), sort) : []
  // 휴지통의 폴더는 종류 · 올린 사람으로 거를 수 없어서, 거르는 중에는 숨겨요
  const shownTrashFolders = view === 'trash' && !kindFilter && personFilter == null
    ? trashFolders.filter((d) => !isSearching || matchText(d.name, searching)) : []
  const shownFolders = view === 'trash' ? shownTrashFolders : subfolders

  // ---------------------------------------------------------- 폴더
  /** parent: 만들 곳 (생략하면 지금 보고 있는 폴더, null 이면 맨 위)
   *  휴지통·즐겨찾기에서는 보이지 않는 이전 폴더 대신 맨 위에 만들어요 (올리기와 같은 규칙) */
  const createFolder = async (parent = view === 'files' ? folderId : null) => {
    const name = await dialog.ask({
      title: '새 폴더',
      description: parent ? `'${byId.get(parent)?.name}' 폴더 안에 만들어요.` : `${cloudName}에 만들어요.`,
      label: '폴더 이름', placeholder: '폴더 이름', confirmText: '만들기', icon: 'folder', maxLength: 50,
    })
    if (!name) return
    try {
      await post(`/api/teams/${teamId}/folders`, { name, parentId: parent })
      await loadFolders()
    } catch (e) { setError(e.message) }
  }
  /** 새 문서(.md)를 만들고 바로 열어요. 문서 화면은 개인 공간에만 있어요 */
  const createDoc = async (parent = view === 'files' ? folderId : null) => {
    try {
      const doc = await post(`/api/teams/${teamId}/documents`, { folderId: parent })
      navigate(`/teams/${teamId}/docs/${doc.fileId}`, { state: { fresh: true } })
    } catch (e) { setError(e.message) }
  }
  /** "새 문서" 메뉴 한 줄 (개인 공간에서 문서 메뉴를 켰을 때만) */
  const newDocItem = (key, label, parent) => (docsOn ? [{ key, label, icon: 'note', onClick: () => createDoc(parent) }] : [])
  const renameFolder = async (f) => {
    const name = await dialog.ask({ title: '폴더 이름 바꾸기', label: '폴더 이름', defaultValue: f.name, confirmText: '바꾸기', icon: 'folder', maxLength: 50 })
    if (!name || name === f.name) return
    try {
      await patch(`/api/folders/${f.id}`, { name })
      await loadFolders()
    } catch (e) { setError(e.message) }
  }
  /** 화면에 적는 수: "파일 3개 · 폴더 1개" */
  const countLabel = (fileCount, folderCount) => [fileCount && `파일 ${fileCount}개`, folderCount && `폴더 ${folderCount}개`].filter(Boolean).join(' · ')
  /**
   * 폴더(와 함께 고른 파일)를 휴지통으로. 안에 든 수를 먼저 보여 줘요. 수를 못 받으면 지우지 않아요
   */
  const trashItems = async (list, dirs) => {
    if (!dirs.length) { trashMany(list); return }
    setError('')
    let insides
    try {
      insides = await Promise.all(dirs.map((d) => get(`/api/folders/${d.id}/contents`)))
    } catch (e) {
      setError(e.message)
      return
    }
    const fileCount = insides.reduce((sum, x) => sum + x.fileCount, 0)
    const folderCount = insides.reduce((sum, x) => sum + x.folderCount, 0)
    const inside = [fileCount && <b key="f">파일 {fileCount}개</b>, folderCount && <b key="d">하위 폴더 {folderCount}개</b>].filter(Boolean)
    const one = dirs.length === 1 && !list.length ? dirs[0] : null
    const name = one ? `'${one.name}' 폴더` : countLabel(list.length, dirs.length)
    setConfirming({
      title: `${name}${particle(name, '을', '를')} 삭제할까요?`,
      message: <>
        {!one && <>고른 것을 휴지통으로 옮겨요.<br /></>}
        {inside.length > 0 ? <>안에 든 {inside[0]}{inside[1] && <>와 {inside[1]}</>}도 함께 휴지통으로 옮겨요. 휴지통에서 폴더째 복원할 수 있어요.</>
          : one && '휴지통으로 옮겨요.'}
      </>,
      confirmLabel: '삭제', danger: true,
      run: () => wipe(list, dirs),
    })
  }
  const deleteFolder = (d) => trashItems([], [d])
  const wipe = async (list, dirs) => {
    const items = [
      ...dirs.map((d) => ({ folder: d, url: `/api/folders/${d.id}?withContents=true` })),
      ...list.map((f) => ({ file: f, url: `/api/files/${f.id}` })),
    ]
    const results = await Promise.allSettled(items.map((x) => del(x.url)))
    const done = items.filter((_, i) => results[i].status === 'fulfilled')
    const failed = results.filter((r) => r.status === 'rejected')
    // 보고 있던 폴더가 지운 폴더 안이면 그 부모로 가요
    const around = done.find((x) => x.folder && folderId != null && isInside(folderId, x.folder.id, byId))
    if (around) setFolderId(around.folder.parentId ?? null)
    setPreview((p) => (done.some((x) => x.file?.id === p) ? null : p))
    setPickedFolders(new Set())
    await loadFolders()
    if (done.length) {
      const one = done.length === 1 ? (done[0].folder ?? done[0].file).name : null
      setToast({
        key: Date.now(),
        text: <><Icon name="trash" size={12} /> <b>{one ?? countLabel(done.filter((x) => x.file).length, done.filter((x) => x.folder).length)}</b> 휴지통으로 옮겼어요</>,
        undo: () => restoreBack(done),
      })
    }
    if (failed.length) throw new Error(items.length > 1 ? `${items.length}개 중 ${failed.length}개를 삭제하지 못했어요. ${failed[0].reason.message}` : failed[0].reason.message)
  }
  /** 방금 지운 것 되돌리기. 폴더를 먼저 돌려야 파일이 갈 곳이 있어요 */
  const restoreBack = async (done) => {
    setToast(null)
    setError('')
    // 폴더 하나가 실패해도 나머지는 계속 되돌리고, 결과는 한 번만 알려요
    const results = []
    for (const [kind, path] of [['folder', 'folders'], ['file', 'files']]) {
      results.push(...await Promise.allSettled(done.filter((x) => x[kind]).map((x) => post(`/api/${path}/${x[kind].id}/restore`))))
    }
    try {
      await allOrReport(results.map((r) => (r.status === 'rejected' ? Promise.reject(r.reason) : r.value)))
    } catch (e) {
      setError(e.message)
    }
    await Promise.all([loadFolders(), loadFilesRef.current()]).catch(() => {})
    loadUsage().catch(() => {})
  }
  /** 휴지통의 폴더 복원. 서버가 준 순서(늦게 지운 것 = 위 폴더부터)대로 되돌려요. 같은 이름이 있어 바뀌었으면 알려요 */
  const restoreFolders = async (dirs) => {
    setError('')
    const done = []
    let failed = null
    for (const d of dirs) {
      try {
        done.push({ before: d, after: await post(`/api/folders/${d.id}/restore`) })
      } catch (e) {
        failed = e
      }
    }
    setPickedFolders(new Set())
    await Promise.all([loadFolders(), loadFilesRef.current()]).catch(() => {})
    loadUsage().catch(() => {})
    if (failed) setError(failed.message)
    if (!done.length) return
    const renamed = done.find((x) => x.after.name !== x.before.name)
    setToast({
      key: Date.now(),
      text: <><Icon name="restore" size={12} /> {renamed
        ? <>같은 이름이 있어 <b>{renamed.after.name}</b>{particle(renamed.after.name, '으로', '로')} 복원했어요</>
        : <><b>{done.length === 1 ? done[0].after.name : `폴더 ${done.length}개`}</b> 복원했어요</>}</>,
    })
  }
  /** 폴더와 파일을 함께 복원. 폴더를 먼저 되돌려야 파일이 원래 자리로 가요 */
  const restoreItems = async (list, dirs) => {
    if (dirs.length) await restoreFolders(dirs)
    if (list.length) restoreMany(list)
  }

  // ---------------------------------------------------------- 파일
  const rename = async (file) => {
    const name = await dialog.ask({ title: '파일 이름 바꾸기', label: '파일 이름', defaultValue: file.name, selectBase: true, confirmText: '바꾸기', icon: 'file', maxLength: 120 })
    if (!name || name === file.name) return
    setError('')
    try {
      await patch(`/api/files/${file.id}`, { name })
      loadFilesRef.current()
    } catch (e) { setError(e.message) }
  }
  /** 옮기기. name 을 주면 그 이름으로 바꿔서 옮겨요 */
  const moveRequest = (file, target, name) => patch(`/api/files/${file.id}`, {
    ...(target == null ? { moveToRoot: true } : { folderId: target }),
    ...(name ? { name } : {}),
  })
  const folderLabel = (id) => (id == null ? cloudName : byId.get(id)?.name ?? '폴더')
  /**
   * 옮길 곳에 같은 이름의 파일이 있는지 먼저 보고, 있으면 "이름 바꿔서 옮기기 · 그대로 두기"를 물어요.
   * 결과: [{ file, name? }] (name 이 있으면 그 이름으로 바꿔 옮겨요), 취소하면 null
   */
  const planMoves = async (list, target) => {
    const todo = list.filter((f) => (f.folderId ?? null) !== target)
    if (!todo.length) return []
    let names
    try {
      const cur = await get(`/api/teams/${teamId}/files${target ? `?folderId=${target}` : ''}`)
      names = new Set(cur.map((f) => f.name))
    } catch {
      return todo.map((file) => ({ file })) // 확인하지 못하면 그대로 보내요 (겹치면 서버가 막아요)
    }
    const plan = []
    let all = null // "다른 파일도 같게" 를 고르면 이후는 묻지 않아요
    for (const file of todo) {
      let name
      if (names.has(file.name)) {
        const auto = all !== null
        const suggest = uniqueName(file.name, names)
        const choice = auto ? all : await askDup({ move: true, file, where: `'${folderLabel(target)}'`, suggest, taken: new Set(names), many: todo.length > 1 })
        if (choice.action === 'cancel') return null
        if (choice.all) all = { action: choice.action }
        if (choice.action === 'skip') continue
        name = auto ? suggest : choice.name
      }
      names.add(name ?? file.name) // 함께 옮기는 파일끼리도 이름이 겹치지 않게
      plan.push({ file, name })
    }
    return plan
  }
  const moveFolderRequest = (d, target) => patch(`/api/folders/${d.id}`, target == null ? { moveToRoot: true } : { parentId: target })
  const designNote = (count) => `설계도 폴더 ${count}개는 옮길 수 없어서 뺐어요.`
  /** 옮길 곳 고르는 창 열기. 설계도 폴더는 빼고 알려요 */
  const startMoving = (list, dirs = []) => {
    const able = dirs.filter((d) => !isDesignFolder(d, byId))
    if (able.length < dirs.length) setError(able.length || list.length ? designNote(dirs.length - able.length) : '설계도 폴더는 옮길 수 없어요.')
    if (list.length || able.length) setMoving({ files: list, folders: able })
  }
  const move = async (list, target) => {
    const dirs = moving?.folders ?? []
    setMoving(null) // 고르는 창을 먼저 닫아서, 이름이 겹칠 때 묻는 창이 가려지지 않게
    if (dirs.length) { await dropMove(list, dirs, target); return } // 폴더가 섞이면 되돌리기가 있는 쪽으로
    const plan = await planMoves(list, target)
    if (!plan?.length) return
    setError('')
    try {
      await allOrReport(plan.map(({ file, name }) => moveRequest(file, target, name)))
      setSelected(new Set())
      loadFilesRef.current()
    } catch (e) {
      await loadFilesRef.current() // 일부는 옮겨졌을 수 있어요
      setSelected(new Set())
      setError(e.message)
    }
  }
  /** 끌어다 놓아 옮기기 (여러 개 함께). 옮긴 뒤 "되돌리기"로 각자 원래 폴더·이름으로 돌려요 */
  const dropMove = async (list, dirs, target) => {
    const able = dirs.filter((d) => !isDesignFolder(d, byId))
    const skipped = dirs.length - able.length
    const todo = able.filter((d) => (d.parentId ?? null) !== target)
    const plan = await planMoves(list, target)
    if (!plan) return
    if (!plan.length && !todo.length) {
      if (skipped) setError(designNote(skipped))
      return
    }
    setError('')
    setLeavingIds(new Set(plan.map(({ file }) => file.id)))
    const jobs = [
      ...todo.map((folder) => ({ folder, run: () => moveFolderRequest(folder, target) })),
      ...plan.map(({ file, name }) => ({ file, name, run: () => moveRequest(file, target, name) })),
    ]
    const results = await Promise.allSettled(jobs.map((job) => job.run()))
    const done = jobs.filter((_, i) => results[i].status === 'fulfilled')
    const failed = results.find((r) => r.status === 'rejected')
    if (todo.length) await loadFolders().catch(() => {})
    setTimeout(() => { loadFilesRef.current(); setLeavingIds(new Set()) }, 180)
    const left = (kind) => (set) => {
      if (!done.some((job) => set.has(job[kind]?.id))) return set
      const next = new Set(set)
      done.forEach((job) => next.delete(job[kind]?.id))
      return next
    }
    setSelected(left('file'))
    setPickedFolders(left('folder'))
    const why = [failed && (failed.reason?.message ?? '옮기지 못한 것이 있어요'), skipped && designNote(skipped)].filter(Boolean).join(' ')
    if (why) setError(why)
    if (!done.length) return
    const first = done[0]
    const label = done.length === 1 ? first.folder?.name ?? first.name ?? first.file.name
      : countLabel(done.filter((job) => job.file).length, done.filter((job) => job.folder).length)
    setToast({
      key: Date.now(),
      text: <><b className="num">{label}</b> <Icon name="arrowRight" size={12} /> {folderLabel(target)}</>,
      undo: async () => {
        setToast(null)
        // 이름을 바꿔서 옮겼으면 원래 이름으로 되돌려요
        try {
          await allOrReport(done.map(({ file, folder, name }) => (folder
            ? moveFolderRequest(folder, folder.parentId ?? null)
            : moveRequest(file, file.folderId ?? null, name ? file.name : undefined))))
        } catch (e) {
          setError(e.message)
        }
        await loadFolders().catch(() => {})
        loadFilesRef.current() // 그사이 다른 폴더로 옮겨 갔어도 지금 보는 폴더를 새로 받아요
      },
    })
  }
  useEffect(() => {
    if (!toast) return undefined
    const t = setTimeout(() => setToast(null), 5000)
    return () => clearTimeout(t)
  }, [toast])

  const startDrag = (e, list, dirs, label) => {
    e.dataTransfer.setData(DRAG_TYPE, JSON.stringify({ files: list.map((x) => x.id), folders: dirs.map((x) => x.id) }))
    e.dataTransfer.effectAllowed = 'move'
    const ghost = document.createElement('div')
    ghost.className = 'cloud-drag-ghost'
    const rest = list.length + dirs.length - 1
    ghost.textContent = rest > 0 ? `${label} 외 ${rest}개` : label
    document.body.append(ghost)
    e.dataTransfer.setDragImage(ghost, 14, 16)
    setTimeout(() => ghost.remove(), 0)
    setDragging({ files: list, folders: dirs })
  }
  const endDrag = () => { setDragging(null); setDropTarget(undefined) }
  /** 목록에서 끌기 시작한 곳이 옮기기 자리가 아니면(네모로 고르는 자리) 끌기를 그만둬요 */
  const fromMoveZone = (e) => {
    if (!pressed.current || dragZone(pressed.current) === 'move') return true
    e.preventDefault()
    return false
  }
  const pickedDirs = () => subfolders.filter((d) => pickedFolders.has(d.id))
  const dragProps = (f) => view === 'trash' ? {} : {
    draggable: true,
    onDragStart: (e) => {
      if (!fromMoveZone(e)) return
      // 고른 파일 중 하나를 끌면 고른 것 모두, 아니면 끈 파일 하나만
      const group = selected.has(f.id)
      startDrag(e, group ? sortedFiles.filter((x) => selected.has(x.id)) : [f], group ? pickedDirs() : [], f.name)
    },
    onDragEnd: endDrag,
  }
  /** 폴더 칸(tile)과 왼쪽 목록의 줄. 설계도 폴더는 끌리지 않아요. 왼쪽 목록의 펼침 화살표 · 작업 버튼도 끌리지 않아요 */
  const folderDragProps = (d, { tile = false } = {}) => view === 'trash' || isDesignFolder(d, byId) ? {} : {
    draggable: true,
    ...(!tile && { onPointerDown: (e) => { pressed.current = e.target } }),
    onDragStart: (e) => {
      if (tile && !fromMoveZone(e)) return
      if (!tile && pressed.current?.closest('.tree-caret, .tree-act')) { e.preventDefault(); return }
      e.stopPropagation()
      // 고르지 않은 폴더를 끌면 그 폴더만 가요
      const group = pickedFolders.has(d.id)
      startDrag(e, group ? selectedFiles : [], group ? pickedDirs() : [d], d.name)
    },
    onDragEnd: endDrag,
  }
  /** 다른 창에서 끌어온 것은 끄는 중에는 무엇인지 몰라요 */
  const droppable = (target) => !dragging || canDrop(target, dragging.files, dragging.folders, byId)
  const dragged = (e) => {
    if (dragging) return dragging
    const ids = JSON.parse(e.dataTransfer.getData(DRAG_TYPE))
    return { files: files.filter((x) => ids.files.includes(x.id)), folders: folders.filter((x) => ids.folders.includes(x.id)) }
  }
  const dropProps = (target) => ({
    onDragOver: (e) => {
      // 못 놓는 곳에서는 아무 표시도 하지 않아요 (왼쪽 목록도 저절로 펼치지 않아요)
      if (!isFileDrag(e) || !droppable(target)) return
      e.preventDefault()
      e.stopPropagation()
      e.dataTransfer.dropEffect = 'move'
      if (dropTarget !== target) setDropTarget(target)
    },
    onDragLeave: (e) => {
      if (!e.currentTarget.contains(e.relatedTarget)) setDropTarget((t) => (t === target ? undefined : t))
    },
    onDrop: (e) => {
      if (!isFileDrag(e) || !droppable(target)) return
      e.preventDefault()
      e.stopPropagation()
      setDropTarget(undefined)
      const what = dragged(e)
      setDragging(null)
      if (what.files.length || what.folders.length) dropMove(what.files, what.folders, target)
    },
  })
  const dropClass = (target) => (dragging && dropTarget === target ? ' is-drop' : '')

  /** 파일을 다른 파일 위에 놓으면: 그 파일이 있는 곳에 새 폴더를 만들고 둘(끈 파일 모두)을 넣어요 */
  const mergeIntoFolder = async (list, onto) => {
    const parent = onto.folderId ?? null
    const all = [onto, ...list.filter((x) => x.id !== onto.id)]
    const taken = new Set(children(parent).map((d) => d.name))
    let suggest = '새 폴더'
    for (let i = 2; taken.has(suggest); i += 1) suggest = `새 폴더 ${i}`
    const name = await dialog.ask({
      title: '새 폴더로 합치기',
      description: `파일 ${all.length}개를 '${folderLabel(parent)}' 안의 새 폴더에 넣어요.`,
      label: '폴더 이름', defaultValue: suggest, confirmText: '만들기', icon: 'folder', maxLength: 50,
    })
    if (!name) return
    setError('')
    setLeavingIds(new Set(all.map((f) => f.id)))
    try {
      const folder = await post(`/api/teams/${teamId}/folders`, { name, parentId: parent })
      await allOrReport(all.map((f) => moveRequest(f, folder.id)))
      setSelected(new Set())
      setToast({ key: Date.now(), text: <><Icon name="folder" size={12} /> <b>{name}</b> 폴더에 파일 {all.length}개를 합쳤어요</> })
    } catch (e) {
      setError(e.message)
    } finally {
      await Promise.all([loadFolders(), loadFilesRef.current()]).catch(() => {})
      setLeavingIds(new Set())
    }
  }
  const mergeKey = (f) => `file-${f.id}`
  const mergeProps = (f) => view === 'trash' ? {} : {
    onDragOver: (e) => {
      // 폴더가 섞이면 새 폴더로 합치지 않아요
      if (!isFileDrag(e) || dragging?.folders.length || dragging?.files.some((x) => x.id === f.id)) return
      e.preventDefault()
      e.stopPropagation()
      e.dataTransfer.dropEffect = 'move'
      if (dropTarget !== mergeKey(f)) setDropTarget(mergeKey(f))
    },
    onDragLeave: (e) => {
      if (!e.currentTarget.contains(e.relatedTarget)) setDropTarget((t) => (t === mergeKey(f) ? undefined : t))
    },
    onDrop: (e) => {
      if (!isFileDrag(e)) return
      const what = dragged(e)
      if (what.folders.length) return
      e.preventDefault()
      e.stopPropagation()
      setDropTarget(undefined)
      setDragging(null)
      if (what.files.length && !what.files.some((x) => x.id === f.id)) mergeIntoFolder(what.files, f)
    },
  }
  const mergeClass = (f) => (dragging && dropTarget === mergeKey(f) ? ' is-drop is-merge' : '')

  const runConfirmed = async (action) => {
    setConfirmBusy(true)
    setError('')
    let failed = null
    try {
      await action()
    } catch (e) {
      failed = e
    }
    try {
      // 실패해도 일부는 처리됐을 수 있어서 항상 다시 불러요
      setSelected(new Set())
      setPickedFolders(new Set())
      await loadFilesRef.current()
      loadUsage().catch(() => {})
      if (failed) setError(failed.message)
    } finally {
      setConfirmBusy(false)
      setConfirming(null)
    }
  }
  const trash = (file) => setConfirming({
    title: '파일을 삭제할까요?',
    message: <><b>{file.name}</b> 파일을 휴지통으로 옮겨요.<br />휴지통에서 30일 안에 복원할 수 있어요.</>,
    confirmLabel: '삭제', danger: true,
    run: async () => {
      await del(`/api/files/${file.id}`)
      setPreview((p) => (p === file.id ? null : p))
    },
  })
  const trashMany = (list) => {
    if (list.length === 1) { trash(list[0]); return }
    setConfirming({
      title: `파일 ${list.length}개를 삭제할까요?`,
      message: <>선택한 파일 <b>{list.length}개</b>를 휴지통으로 옮겨요.<br />휴지통에서 30일 안에 복원할 수 있어요.</>,
      confirmLabel: '삭제', danger: true,
      run: () => allOrReport(list.map((f) => del(`/api/files/${f.id}`))),
    })
  }
  // ---------------------------------------------------------- 복원
  // restoring: { list, target, picking } — target 이 undefined 면 원래 폴더 (지워졌으면 가장 바깥), 아니면 고른 곳 (null = 가장 바깥)
  const restore = (file) => setRestoring({ list: [file], target: undefined, picking: false })
  const restoreMany = (list) => setRestoring({ list, target: undefined, picking: false })
  const folderGone = (f) => f.folderId != null && !byId.has(f.folderId)
  const restoreDest = (f, target) => (target !== undefined ? target : folderGone(f) ? null : f.folderId ?? null)
  const placeLabel = (id) => (id == null ? cloudName : byId.has(id) ? pathName(byId.get(id), byId) : '폴더')
  /**
   * 복원할 곳마다 같은 이름이 있는지 먼저 보고, 있으면 "이름 바꿔서 복원 · 복원하지 않기"를 물어요.
   * 그다음 한꺼번에 복원하고, 일부가 실패하면 나머지는 복원된 채로 이유를 보여 줘요
   */
  const runRestore = async (list, target) => {
    setRestoring(null) // 묻는 창이 가려지지 않게 먼저 닫아요
    const groups = new Map()
    list.forEach((f) => {
      const d = restoreDest(f, target)
      if (!groups.has(d)) groups.set(d, [])
      groups.get(d).push(f)
    })
    const plan = []
    let all = null // "다른 파일도 같게" 를 고르면 이후는 묻지 않아요
    for (const [dest, group] of groups) {
      let names
      try {
        const cur = await get(`/api/teams/${teamId}/files${dest ? `?folderId=${dest}` : ''}`)
        names = new Set(cur.map((f) => f.name))
      } catch {
        names = new Set() // 확인하지 못하면 그대로 보내요 (겹치면 서버가 막아요)
      }
      for (const file of group) {
        let name
        if (names.has(file.name)) {
          const auto = all !== null
          const suggest = uniqueName(file.name, names)
          const choice = auto ? all : await askDup({ restore: true, file, where: `'${placeLabel(dest)}'`, suggest, taken: new Set(names), many: list.length > 1 })
          if (choice.action === 'cancel') return
          if (choice.all) all = { action: choice.action }
          if (choice.action === 'skip') continue
          name = auto ? suggest : choice.name
        }
        names.add(name ?? file.name) // 함께 복원하는 파일끼리도 이름이 겹치지 않게
        plan.push({ file, dest, name })
      }
    }
    if (!plan.length) return
    setError('')
    const results = await Promise.allSettled(plan.map(({ file, dest, name }) => post(`/api/files/${file.id}/restore`, {
      ...(dest == null ? { toRoot: true } : { folderId: dest }),
      ...(name ? { name } : {}),
    })))
    const done = plan.filter((_, i) => results[i].status === 'fulfilled')
    const failed = results.find((r) => r.status === 'rejected')
    setSelected(new Set())
    await loadFilesRef.current() // 기다리는 동안 다른 폴더로 갔으면 지금 보는 곳을 새로 받아요
    loadUsage().catch(() => {})
    if (failed) setError(failed.reason?.message ?? '복원하지 못한 파일이 있어요')
    if (done.length) {
      const dests = new Set(done.map((p) => p.dest))
      const where = dests.size === 1 ? placeLabel([...dests][0]) : '원래 폴더'
      setToast({ key: Date.now(), text: <><Icon name="restore" size={12} /> {done.length === 1 ? <><b>{done[0].name ?? done[0].file.name}</b>{particle(done[0].name ?? done[0].file.name, '을', '를')}</> : <><b className="num">파일 {done.length}개</b>를</>} {josa(where, '으로', '로')} 복원했어요</> })
    }
  }
  /** 휴지통에서 이 파일 · 폴더만 영구 삭제. 주소가 너무 길어지지 않게 나눠 보내요 */
  const purgeOnly = async (list, dirs, until) => {
    for (const query of purgeQueries(list, dirs, until)) await del(`/api/teams/${teamId}/trash?${query}`)
  }
  const purge = (list, dirs = []) => {
    const one = list.length + dirs.length === 1 ? (list[0] ?? dirs[0]).name : null
    const what = dirs.length ? countLabel(list.length, dirs.length) : `파일 ${list.length}개`
    const until = latestDeletedAt([...list, ...dirs]) // 창을 연 뒤 다시 지운 것은 남겨요
    setConfirming({
      title: one ? `${dirs.length ? '폴더를' : '파일을'} 영구 삭제할까요?` : `${what}를 영구 삭제할까요?`,
      message: <>{one ? <><b>{one}</b> {dirs.length ? '폴더와 그 안에 든 것을' : '파일을'}</> : <>선택한 <b>{what}</b>를</>} 영구 삭제해요.<br /><b className="danger-text">삭제한 {dirs.length ? '것은' : '파일은'} 복원할 수 없어요.</b></>,
      confirmLabel: '영구 삭제', danger: true,
      run: () => purgeOnly(list, dirs, until),
    })
  }
  const emptyTrash = () => {
    const until = latestDeletedAt([...files, ...trashFolders])
    setConfirming({
      title: '휴지통을 비울까요?',
      message: <>휴지통의 <b>{trashFolders.length ? countLabel(files.length, trashFolders.length) : `파일 ${files.length}개`}</b>를 영구 삭제해요.<br /><b className="danger-text">삭제한 {trashFolders.length ? '것은' : '파일은'} 복원할 수 없어요.</b> 정말 지울까요?</>,
      confirmLabel: '영구 삭제', danger: true,
      run: () => purgeOnly(files, trashFolders, until), // 창을 띄운 뒤 다른 팀원이 버린 것까지 지우지 않게, 보여 준 것만 지워요
    })
  }
  const folder = byId.get(folderId)
  const parent = byId.get(folder?.parentId)
  const hasChildren = children(folderId).length > 0
  const canZip = browsing && !!folder && filesFolder === folderId && (files.length > 0 || hasChildren)
  const launchFolder = canZip && parent?.name === 'Launchpad 설계도' && parent.parentId == null
    && files.some((file) => file.name === '시작하기.md')

  // 다른 폴더로 옮긴 뒤 앞 폴더의 오류가 남지 않게 해요.
  const location = useRef(0)
  const [startRecipe, setStartRecipe] = useState(null) // 지금 폴더를 만든 설계도 번호
  const [starting, setStarting] = useState(false)
  const [startNote, setStartNote] = useState('')
  const tools = startTools(window.orbitDesktop?.launch)
  // 마지막에 고른 도구를 기억해요. 이 앱에서 못 켜는 도구면 첫 번째(Claude)
  const [startToolId, setStartToolId] = useState(() => localStorage.getItem('orbit.startTool'))
  const startTool = tools.find((tool) => tool.id === startToolId) ?? tools[0]
  useEffect(() => {
    location.current++
    setStartNote('')
  }, [teamId, folderId, browsing])

  // files 를 넣지 않아요. 같은 폴더의 목록을 새로 받아도 다시 묻거나 깜빡이지 않게요.
  // 실패하면 버튼만 안 보여요 (ZIP 은 그대로 돼요)
  useEffect(() => {
    if (!launchFolder || !window.orbitDesktop?.launch?.start) return undefined
    let alive = true
    get(`/api/community/follows/folders/${folderId}`).then((d) => alive && setStartRecipe(d.recipeId), () => {})
    return () => {
      alive = false
      setStartRecipe(null)
    }
  }, [launchFolder, folderId])

  /** 앱에서 고른 AI 도구로 시작. 앱이 한 번에 하나만 받아서 여는 중에는 다른 폴더에서도 잠겨요 */
  const startAi = async (tool = startTool) => {
    if (starting) return
    setStartToolId(tool.id)
    try { localStorage.setItem('orbit.startTool', tool.id) } catch { /* 저장이 막혀도 이번 화면에서는 바뀌어요 */ }
    const here = location.current
    setStarting(true)
    setStartNote('')
    let reply = null
    try {
      reply = await window.orbitDesktop.launch.start(startRecipe, tool.id)
    } catch {
      // 알 수 없는 실패로 알려요
    } finally {
      setStarting(false)
      if (here === location.current) setStartNote(startMessage(reply, tool.name))
    }
  }

  /** 폴더를 ZIP 으로 받기. 번호가 없으면 지금 보는 폴더 (우클릭 메뉴는 다른 폴더도 받아요) */
  const downloadZip = async (id = folderId) => {
    const here = location.current
    setError('')
    setZipBusy(id)
    try {
      const { downloadUrl, fileName } = await get(`/api/folders/${id}/zip-link`)
      const a = document.createElement('a')
      a.href = downloadUrl
      a.download = fileName
      a.click()
    } catch (e) {
      if (here === location.current) setError(e.message)
    } finally {
      setZipBusy((cur) => (cur === id ? null : cur)) // 그 사이 다른 폴더를 받기 시작했으면 그대로 둬요
    }
  }

  const copyPrompt = async () => {
    const here = location.current
    const message = launchPrompt(zipFolderName(folder.name))
    setError('')
    try {
      await navigator.clipboard.writeText(message)
      if (here === location.current) setToast({ key: Date.now(), text: '복사했어요. AI 에게 붙여 넣으세요' })
    } catch {
      if (here === location.current) setError('복사하지 못했어요. 브라우저의 클립보드 권한을 확인해 주세요.')
    }
  }

  const download = async (file) => {
    try {
      const l = await get(`/api/files/${file.id}/links`)
      const a = document.createElement('a')
      a.href = l.downloadUrl
      a.download = file.name
      a.click()
    } catch (e) { setError(e.message) }
  }

  const downloadMany = async (list) => {
    for (const f of list) {
      await download(f)
      await new Promise((r) => setTimeout(r, 250))
    }
  }

  // ---------------------------------------------------------- 고르기 (Ctrl·⌘ 하나씩, Shift 범위, Esc 풀기)
  const toggleSelect = (id) => {
    anchorRef.current = id
    setSelected((s) => {
      const n = new Set(s)
      if (n.has(id)) n.delete(id)
      else n.add(id)
      return n
    })
  }
  const rangeSelect = (id) => {
    const ids = sortedFiles.map((f) => f.id)
    const a = ids.indexOf(anchorRef.current)
    const b = ids.indexOf(id)
    if (a < 0 || b < 0) { toggleSelect(id); return }
    setSelected((prev) => new Set([...prev, ...ids.slice(Math.min(a, b), Math.max(a, b) + 1)]))
  }
  const selectOnly = (id) => { anchorRef.current = id; setSelected(new Set([id])); setPickedFolders(new Set()) }
  const selectOnlyFolder = (id) => { setSelected(new Set()); setPickedFolders(new Set([id])) }
  const toggleFolder = (id) => setPickedFolders((s) => {
    const n = new Set(s)
    if (n.has(id)) n.delete(id)
    else n.add(id)
    return n
  })
  const clearSelection = () => { setSelected(new Set()); setPickedFolders(new Set()) }
  const pickedCount = selected.size + pickedFolders.size
  const selectedFolders = shownFolders.filter((d) => pickedFolders.has(d.id))
  /** 네모로 고른 것 ('file:12' · 'folder:3') */
  const pickKeys = () => [...[...selected].map((id) => `file:${id}`), ...[...pickedFolders].map((id) => `folder:${id}`)]
  const setPickKeys = (keys) => {
    const { file, folder: dirs } = splitKeys(keys)
    const same = (a, b) => a.size === b.size && [...a].every((x) => b.has(x))
    setSelected((s) => (same(s, file) ? s : file))
    setPickedFolders((s) => (same(s, dirs) ? s : dirs))
  }
  const selectAll = (on) => setSelected(on ? new Set(sortedFiles.map((f) => f.id)) : new Set())
  const selectedFiles = sortedFiles.filter((f) => selected.has(f.id))
  // 목록에서 빠진 파일(즐겨찾기 해제·다른 폴더로 옮김·삭제)은 고른 것에서도 빼요.
  // 남아 있으면 "N개 선택" 이 그대로고 일괄 작업이 0개로 열려요
  useEffect(() => {
    setSelected((prev) => {
      if (!prev.size) return prev
      const shown = new Set(sortedFiles.map((f) => f.id))
      const next = new Set([...prev].filter((id) => shown.has(id)))
      return next.size === prev.size ? prev : next
    })
  }, [sortedFiles])
  useEffect(() => {
    setPickedFolders((prev) => {
      if (!prev.size) return prev
      const shown = new Set(shownFolders.map((d) => d.id))
      const next = new Set([...prev].filter((id) => shown.has(id)))
      return next.size === prev.size ? prev : next
    })
  })
  useEffect(() => {
    if (pickedCount === 0) return undefined
    const onKey = (e) => {
      if (e.key === 'Escape' && !document.querySelector('.modal, .ctx-menu')) clearSelection()
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [pickedCount])

  // ---------------------------------------------------------- 우클릭 메뉴 · 채팅방 공유
  const refreshMeeting = useCallback(() => {
    get(`/api/teams/${teamId}/meetings`)
      .then((list) => setLiveMeeting(list.find((m) => m.status === 'LIVE' && m.roomId) ?? null))
      .catch(() => setLiveMeeting(null))
  }, [teamId])
  useEffect(() => { refreshMeeting() }, [refreshMeeting])
  const shareDone = (roomName, n) => {
    setSharing(null)
    setToast({ key: Date.now(), text: <><b>{roomName}</b>에 파일 {n}개를 공유했어요</> })
  }
  const shareToMeeting = async (list) => {
    if (!liveMeeting?.roomId) return
    try {
      for (const f of list) await post(`/api/rooms/${liveMeeting.roomId}/files`, { fileId: f.id, newVersion: false })
      shareDone('회의 채팅방', list.length)
    } catch (e) {
      setError(e.message)
    }
  }
  const closeMenu = useCallback(() => setMenu(null), [])
  const openMenu = (e, f, onInfo) => {
    e.preventDefault()
    const targets = selected.has(f.id) ? selectedFiles : [f]
    if (selected.has(f.id) && selectedFolders.length) {
      setMenu({ x: e.clientX, y: e.clientY, kind: 'mixed', targets, dirs: selectedFolders })
      return
    }
    if (view === 'trash') {
      setMenu({ x: e.clientX, y: e.clientY, kind: 'trash', targets, onInfo })
      return
    }
    setMenu({ x: e.clientX, y: e.clientY, kind: 'file', targets, onInfo })
    refreshMeeting()
  }
  /** tile: 가운데의 폴더 칸. 고른 것 위에서 누르면 고른 것 모두에, 아니면 그것 하나에 */
  const openFolderMenu = (e, d, { tile = false } = {}) => {
    e.preventDefault()
    if (tile && pickedFolders.has(d.id) && pickedCount > 1) {
      setMenu({ x: e.clientX, y: e.clientY, kind: 'mixed', targets: selectedFiles, dirs: selectedFolders })
      return
    }
    if (tile) selectOnlyFolder(d.id)
    setMenu({ x: e.clientX, y: e.clientY, kind: view === 'trash' && tile ? 'trashFolder' : 'folder', folder: d }) // 왼쪽 목록은 쓰는 중인 폴더예요
  }
  /** 파일 목록의 빈 곳 우클릭: 새 폴더 · 파일 올리기 (파일·폴더 위에서는 각자의 메뉴가 먼저 떠요) */
  const openAreaMenu = (e) => {
    if (e.defaultPrevented || !canUpload || e.target.closest?.('input, textarea, select, [contenteditable="true"]')) return
    e.preventDefault()
    setMenu({ x: e.clientX, y: e.clientY, kind: 'area' })
  }
  /** 왼쪽 폴더 목록의 빈 곳 우클릭: 맨 위에 새 폴더 (폴더 위에서는 폴더 메뉴가 먼저 떠요) */
  const openRailMenu = (e) => {
    if (e.defaultPrevented || e.target.closest?.('input, textarea, select')) return
    e.preventDefault()
    setMenu({ x: e.clientX, y: e.clientY, kind: 'rail' })
  }
  /** 이 파일을 바로 미리보기로 여는 주소를 복사해요 (팀원만 열 수 있어요) */
  const copyLink = async (f) => {
    const url = `${window.location.origin}/teams/${teamId}/cloud?file=${f.id}`
    try {
      await navigator.clipboard.writeText(url)
      setToast({ key: Date.now(), text: <><Icon name="link" size={12} /> <b>{f.name}</b> 링크를 복사했어요</> })
    } catch {
      // 클립보드를 못 쓰면 (http 주소 등) 직접 복사하게 보여 줘요
      await dialog.ask({ title: '링크 복사', description: '아래 주소를 복사해 주세요.', label: '링크', defaultValue: url, confirmText: '닫기', icon: 'link' })
    }
  }
  useEffect(() => {
    if (flashId == null) return undefined
    const t = setTimeout(() => setFlashId(null), 2400)
    return () => clearTimeout(t)
  }, [flashId])
  const changeMenuCfg = (cfg) => { setMenuCfg(cfg); saveMenuConfig(cfg) }
  const menuItems = () => {
    if (!menu) return []
    if (menu.kind === 'mixed') {
      const { targets, dirs } = menu
      return view === 'trash' ? [
        { key: 'restoreM', label: '복원', icon: 'restore', onClick: () => restoreItems(targets, dirs) },
        { key: 'purgeM', label: '영구 삭제', icon: 'trash', danger: true, onClick: () => purge(targets, dirs) },
      ] : [
        { key: 'moveM', label: '옮기기…', icon: 'folder', onClick: () => startMoving(targets, dirs) },
        { key: 'trashM', label: '삭제 (휴지통으로)', icon: 'trash', danger: true, onClick: () => trashItems(targets, dirs) },
      ]
    }
    if (menu.kind === 'trashFolder') {
      return [
        { key: 'restoreD', label: '복원', icon: 'restore', onClick: () => restoreFolders([menu.folder]) },
        { key: 'purgeD', label: '영구 삭제', icon: 'trash', danger: true, onClick: () => purge([], [menu.folder]) },
      ]
    }
    if (menu.kind === 'trash') {
      // 휴지통 파일: 복원 · 다른 곳에 복원 · 파일 정보 · 선택 · 영구 삭제 (항목이 적어서 메뉴 설정은 없어요)
      const t = menu.targets
      const many = t.length > 1
      const allSel = t.every((f) => selected.has(f.id))
      return [
        { key: 'restoreT', label: many ? `${t.length}개 복원` : '복원', icon: 'restore', onClick: () => restoreMany(t) },
        { key: 'restoreTo', label: '다른 곳에 복원…', icon: 'folder', onClick: () => setRestoring({ list: t, target: undefined, picking: true }) },
        { key: 'infoT', label: '파일 정보', icon: 'file', disabled: many, onClick: () => menu.onInfo?.(t[0]) },
        {
          key: 'selectT', label: allSel ? '선택 해제' : '선택', icon: 'checkCircle',
          onClick: () => setSelected((prev) => { const n = new Set(prev); t.forEach((f) => (allSel ? n.delete(f.id) : n.add(f.id))); return n }),
        },
        { key: 'purgeT', label: many ? `${t.length}개 영구 삭제` : '영구 삭제', icon: 'trash', danger: true, onClick: () => purge(t) },
      ]
    }
    if (menu.kind === 'area') {
      return [
        ...newDocItem('newDocA', '새 문서'),
        { key: 'newFolderA', label: '새 폴더', icon: 'folder-plus', onClick: () => createFolder() },
        { key: 'uploadA', label: '파일 올리기', icon: 'upload', onClick: () => pickFiles() },
      ]
    }
    if (menu.kind === 'rail') {
      return [...newDocItem('newDocR', '새 문서', null), { key: 'newFolderR', label: '새 폴더', icon: 'folder-plus', onClick: () => createFolder(null) }]
    }
    if (menu.kind === 'folder') {
      const d = menu.folder
      return [
        { key: 'openF', label: '열기', icon: 'folder', onClick: () => goFiles(d.id) },
        ...newDocItem('newDocInF', '새 문서', d.id),
        { key: 'newInF', label: '새 폴더', icon: 'folder-plus', onClick: () => createFolder(d.id) },
        { key: 'zipF', label: 'ZIP으로 받기', icon: 'download', disabled: zipBusy === d.id, hint: zipBusy === d.id ? '준비 중' : null, onClick: () => downloadZip(d.id) },
        { key: 'renameF', label: '이름 바꾸기', icon: 'edit', onClick: () => renameFolder(d) },
        { key: 'moveF', label: '옮기기…', icon: 'folder', disabled: isDesignFolder(d, byId), hint: isDesignFolder(d, byId) ? '설계도 폴더' : null, onClick: () => startMoving([], [d]) },
        { key: 'deleteF', label: '폴더 삭제', icon: 'trash', danger: true, onClick: () => deleteFolder(d) },
      ]
    }
    const t = menu.targets
    const many = t.length > 1
    const allSel = t.every((f) => selected.has(f.id))
    const allFav = t.every((f) => favorites.has(f.id))
    const defs = {
      open: { disabled: many, onClick: () => setPreview(t[0].id) },
      info: { disabled: many, onClick: () => menu.onInfo?.(t[0]) },
      ai: {
        disabled: many || !aiEnabled || aiOf(t[0])?.summarizable === false,
        hint: !aiEnabled ? '팀 설정에서 꺼짐' : !many && aiOf(t[0])?.summarizable === false ? '요약하지 않는 형식' : null,
        onClick: () => menu.onInfo?.(t[0], { ai: true }),
      },
      link: { disabled: many, onClick: () => copyLink(t[0]) },
      download: { label: many ? `${t.length}개 내려받기` : null, onClick: () => downloadMany(t) },
      favorite: {
        label: allFav ? (many ? `${t.length}개 즐겨찾기에서 빼기` : '즐겨찾기에서 빼기') : (many ? `${t.length}개 즐겨찾기` : null),
        onClick: () => t.forEach((f) => { if (favorites.has(f.id) === allFav) toggleFavorite(f) }),
      },
      share: { label: many ? `${t.length}개 채팅방에 공유…` : null, onClick: () => setSharing(t) },
      shareMeeting: {
        disabled: !liveMeeting,
        hint: liveMeeting === undefined ? '확인 중' : liveMeeting ? null : '진행 중인 회의 없음',
        onClick: () => shareToMeeting(t),
      },
      rename: { disabled: many, onClick: () => rename(t[0]) },
      move: { label: many ? `${t.length}개 옮기기…` : null, onClick: () => startMoving(t) },
      select: {
        label: allSel ? '선택 해제' : '선택',
        onClick: () => setSelected((prev) => { const n = new Set(prev); t.forEach((f) => (allSel ? n.delete(f.id) : n.add(f.id))); return n }),
      },
      trash: { label: many ? `${t.length}개 삭제` : null, onClick: () => trashMany(t) },
    }
    return menuCfg.filter((c) => c.on && defs[c.key]).map((c) => {
      const base = MENU_ITEMS.find((i) => i.key === c.key)
      const d = defs[c.key]
      return { ...base, ...d, label: d.label ?? base.label }
    })
  }

  const title = view === 'trash' ? '휴지통' : view === 'favorites' ? '즐겨찾기' : tag ? `#${tag}` : searching ? `'${searching}' 검색 결과` : view === 'all' ? '최근' : path.at(-1)?.name ?? cloudName

  const openDoc = (f) => navigate(`/teams/${teamId}/docs/${f.id}`)

  /** 화면 위에 뜨는 것들 (확인 창·옮기기·미리보기 모달·되돌리기 알림·숨긴 파일 입력칸) */
  const overlays = ({ modalPreview = true } = {}) => (
    <>
      {dialog.node}
      <input ref={inputRef} type="file" multiple hidden onChange={(e) => { startUpload([...e.target.files]); e.target.value = '' }} />
      {modalPreview && preview && (
        <FilePreview fileId={preview} initialVersionId={previewVersion?.fileId === preview ? previewVersion.versionId : null} nav={previewNav} onClose={() => setPreview(null)} onDelete={view === 'trash' ? undefined : trash}
          onOpenDoc={docsOn && view !== 'trash' ? openDoc : undefined} ai={aiById[preview] ?? files.find((f) => f.id === preview)?.ai} aiEnabled={aiEnabled}
          onAiChange={(id, ai) => setAiById((m) => ({ ...m, [id]: ai }))} onTag={(t) => { setPreview(null); openTag(t) }} />
      )}
      {menu && <ContextMenu x={menu.x} y={menu.y} items={menuItems()} onClose={closeMenu} onCustomize={menu.kind === 'file' ? () => setMenuSetting(true) : undefined} />}
      {menuSetting && <MenuSettings config={menuCfg} onChange={changeMenuCfg} onClose={() => setMenuSetting(false)} />}
      {sharing && <ShareDialog teamId={teamId} files={sharing} onClose={() => setSharing(null)} onShared={shareDone} />}
      {confirmUpload.node}
      {dupAsk && <DupDialog key={dupAsk.key} ask={dupAsk} onDone={(r) => { setDupAsk(null); dupAsk.resolve(r) }} />}
      {confirming && (
        <Modal title={confirming.title} onClose={() => !confirmBusy && setConfirming(null)}
          footer={<>
            <button type="button" className="btn btn-ghost" onClick={() => setConfirming(null)} disabled={confirmBusy}>취소</button>
            <button type="button" className={`btn ${confirming.danger ? 'btn-danger-solid' : 'btn-primary'}`}
              onClick={() => runConfirmed(confirming.run)} disabled={confirmBusy}>
              {confirmBusy ? '처리 중…' : confirming.confirmLabel}
            </button>
          </>}>
          <p className="confirm-text">{confirming.message}</p>
        </Modal>
      )}
      {restoring && (() => {
        const { list, target, picking } = restoring
        const one = list.length === 1 ? list[0] : null
        const gone = list.filter(folderGone)
        const dests = new Set(list.map((f) => restoreDest(f, target)))
        const where = dests.size === 1 ? placeLabel([...dests][0]) : '원래 있던 폴더'
        const pick = (id) => setRestoring({ ...restoring, target: id, picking: false })
        return (
          <Modal title={one ? '파일을 복원할까요?' : `파일 ${list.length}개를 복원할까요?`} onClose={() => setRestoring(null)}
            footer={<>
              <button type="button" className="btn btn-ghost" onClick={() => setRestoring(null)}>취소</button>
              <button type="button" className="btn btn-primary" onClick={() => runRestore(list, target)}>복원</button>
            </>}>
            <p className="confirm-text">
              {one ? <><b>{one.name}</b> 파일을</> : <>선택한 파일 <b className="num">{list.length}개</b>를</>}{' '}
              {target === undefined ? '원래 있던 폴더로 되돌려요.' : '고른 곳으로 되돌려요.'}
            </p>
            {target === undefined && gone.length > 0 && (
              <p className="restore-note">
                <Icon name="alert" size={14} />
                {one ? `원래 있던 폴더가 삭제돼서 ${cloudName}로 복원돼요.` : `${gone.length}개는 원래 있던 폴더가 삭제돼서 ${cloudName}로 복원돼요.`}
              </p>
            )}
            <div className="restore-where">
              <span className="muted small">복원할 곳</span>
              <b className="restore-where-name"><Icon name={dests.size === 1 && [...dests][0] == null ? 'cloud' : 'folder'} size={14} /> {where}</b>
              <span style={{ flex: 1 }} />
              {target !== undefined && <button type="button" className="btn btn-ghost btn-sm" onClick={() => pick(undefined)}>원래 위치로</button>}
              <button type="button" className="btn btn-surface btn-sm" aria-expanded={picking} onClick={() => setRestoring({ ...restoring, picking: !picking })}>위치 바꾸기</button>
            </div>
            {picking && (
              <div className="move-list restore-pick">
                <button type="button" className="tree-btn" onClick={() => pick(null)} aria-pressed={target === null}>
                  <Icon name="cloud" size={15} /> {cloudName}
                </button>
                {folders.map((f) => (
                  <button key={f.id} type="button" className="tree-btn" onClick={() => pick(f.id)} aria-pressed={target === f.id}>
                    <Icon name="folder" size={15} /> {pathName(f, byId)}
                  </button>
                ))}
              </div>
            )}
          </Modal>
        )
      })()}
      {moving && <MoveDialog files={moving.files} moving={moving.folders} folders={folders}
        cloudName={cloudName} onClose={() => setMoving(null)} onMove={move} />}
      {dragging && (
        <p className="cloud-drag-hint" role="status"><Icon name="folder" size={14} /> {dragging.files.length + dragging.folders.length > 1 ? `${countLabel(dragging.files.length, dragging.folders.length)}를 ` : ''}폴더나 왼쪽 목록에 놓으면 옮겨져요</p>
      )}
      {toast && (
        <div className="cloud-toast" key={toast.key} role="status">
          <span className="cloud-toast-text">{toast.text}</span>
          {toast.undo && <button type="button" className="btn btn-sm cloud-toast-undo" onClick={toast.undo}>되돌리기</button>}
        </div>
      )}
    </>
  )

  return {
    teamId, folders, byId, children, path, folderId, files, view, query, setQuery, searching, tag, setTag,
    aiOf, aiById, setAiById, aiEnabled, usage, uploads, setUploads, preview, setPreview, error, setError, loading,
    dragging, isDragged: (id) => !!dragging?.files.some((x) => x.id === id), isDraggedFolder: (id) => !!dragging?.folders.some((x) => x.id === id), isLeaving: (id) => leavingIds.has(id), flashId, sort, setSort, sortBy, grouped, shownGroups, showCount, hasMore, showMore, sortedFiles, subfolders, browsing, title,
    people, kindFilter, setKindFilter, personFilter, setPersonFilter,
    selected, selectedFiles, toggleSelect, rangeSelect, selectOnly, selectAll, setSelected, downloadMany,
    pickedFolders, selectedFolders, pickedCount, toggleFolder, selectOnlyFolder, clearSelection, pickKeys, setPickKeys, pressed,
    trashFolders, shownFolders, folderDragProps, countLabel, trashItems, restoreItems, restoreFolders, startMoving,
    openMenu, openFolderMenu, openAreaMenu, openRailMenu, setSharing, isSearching,
    cloudName, canUpload, uploadTo: folderLabel(view === 'files' ? folderId : null), favorites, isFavorite, toggleFavorite, openFavorites, openRecent, showWhere, whereOf,
    goFiles, toggleTag, closeTag, openTrash, search, startUpload, pickFiles, createFolder, createDoc: docsOn ? createDoc : null, renameFolder, deleteFolder,
    rename, trash, trashMany, restore, restoreMany, purge, emptyTrash, download,
    canZip, launchFolder, zipBusy, downloadZip, copyPrompt,
    startRecipe, starting, startNote, startAi, startTool, startTools: tools,
    dragProps, dropProps, dropClass, mergeProps, mergeClass, overlays,
  }
}

export { pathName }

/** 올리는 중인 파일 목록 */
export function UploadList({ c }) {
  if (c.uploads.length === 0) return null
  return (
    <ul className="upload-list" aria-label="올리는 중인 파일">
      {c.uploads.map((u) => (
        <li key={u.key} className={u.error ? 'err' : ''}>
          <span className="upload-name">{u.name}</span>
          {u.error ? <span className="bad">{u.error}</span>
            : <>
              <span className="upload-bar"><span style={{ width: `${Math.round(u.progress * 100)}%` }} /></span>
              <span className="muted">{u.done ? u.note : `${Math.round(u.progress * 100)}%`}</span>
            </>}
          {!u.done && !u.error && u.abort && <button type="button" className="btn btn-ghost" onClick={u.abort}>취소</button>}
          {u.error && <button type="button" className="icon-btn" aria-label="닫기" onClick={() => c.setUploads((x) => x.filter((y) => y.key !== u.key))}><Icon name="close" size={14} /></button>}
        </li>
      ))}
    </ul>
  )
}

/** 파일의 AI 태그 (n개까지, 나머지는 +n) */
export function FileTags({ ai, current, onTag, max = 2 }) {
  const tags = ai?.tags ?? []
  if (tags.length === 0) {
    const working = ai?.status === 'PENDING' || ai?.status === 'RUNNING'
    return working ? <span className="file-ai-working">AI 요약 중</span> : null
  }
  // 보고 있는 태그는 +n 에 숨지 않게 늘 보여 줘요 (다시 눌러 풀 수 있게)
  const shown = tags.indexOf(current) >= max ? [...tags.slice(0, max - 1), current] : tags.slice(0, max)
  return (
    <span className="file-tags">
      {shown.map((t) => (
        <button key={t} type="button" className={`tag-chip ${t === current ? 'on' : ''}`} onClick={(e) => { e.stopPropagation(); onTag(t) }}
          aria-pressed={t === current} aria-label={t === current ? `'${t}' 태그 풀기` : `'${t}' 태그가 붙은 자료 보기`}>#{t}</button>
      ))}
      {tags.length > shown.length && <span className="tag-more" title={tags.filter((t) => !shown.includes(t)).map((t) => `#${t}`).join(' ')}>+{tags.length - shown.length}</span>}
    </span>
  )
}

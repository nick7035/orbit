import { Fragment, useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { get } from '../../api.js'
import { formatBytes } from '../../format.js'
import FileTypeIcon, { FolderTypeIcon, extOf } from '../../components/FileTypeIcon.jsx'
import Icon from '../../components/Icon.jsx'
import { menuScope } from '../../components/AppContextMenu.jsx'

const TEXT_LIMIT = 300_000
const POLL_MS = 2500
const POLL_MAX = 72

const IMAGE_EXTS = new Set(['jpg', 'jpeg', 'png', 'gif', 'webp', 'svg', 'bmp', 'avif'])
const VIDEO_EXTS = new Set(['mp4', 'webm', 'mov', 'ogv'])
const AUDIO_EXTS = new Set(['mp3', 'wav', 'm4a', 'aac', 'flac', 'ogg'])
const TEXT_EXTS = new Set([
  'txt', 'md', 'csv', 'tsv', 'json', 'xml', 'yml', 'yaml', 'html', 'css',
  'js', 'jsx', 'ts', 'tsx', 'java', 'py', 'sql', 'c', 'cpp', 'h', 'go', 'kt',
  'sh', 'log', 'ini', 'properties', 'gradle', 'toml',
])

function detectLocalKind(file) {
  const mime = (file.type || '').toLowerCase()
  const ext = extOf(file.name)
  // 글 파일 확장자를 먼저 봐요. Windows 는 .ts(TypeScript)에 동영상 형식(video/mp2t)을 붙여요
  if (TEXT_EXTS.has(ext)) return 'TEXT'
  if (mime.startsWith('image/') || IMAGE_EXTS.has(ext)) return 'IMAGE'
  if (mime.startsWith('video/') || VIDEO_EXTS.has(ext)) return 'VIDEO'
  if (mime.startsWith('audio/') || AUDIO_EXTS.has(ext)) return 'AUDIO'
  if (mime === 'application/pdf' || ext === 'pdf') return 'PDF'
  if (mime.startsWith('text/') || mime.includes('json') || mime.includes('xml') || mime.includes('javascript') || TEXT_EXTS.has(ext)) return 'TEXT'
  return 'OTHER'
}

/** 로컬 파일을 읽기 좋은 형태로 변환해요 (호출 쪽에서 이전 url 을 revoke 해요) */
export async function readLocalFile(file) {
  const kind = detectLocalKind(file)
  if (kind === 'TEXT') {
    // 큰 파일을 통째로 읽지 않고 보여 줄 만큼만 읽어요 (한 글자가 최대 4바이트)
    const cut = file.size > TEXT_LIMIT * 4
    const raw = await (cut ? file.slice(0, TEXT_LIMIT * 4) : file).text()
    const text = cut || raw.length > TEXT_LIMIT ? `${raw.slice(0, TEXT_LIMIT)}\n\n… (앞부분만 보여 줘요)` : raw
    return { source: 'local', name: file.name, kind, mimeType: file.type, size: file.size, text, url: null }
  }
  const url = kind === 'OTHER' ? null : URL.createObjectURL(file)
  return { source: 'local', name: file.name, kind, mimeType: file.type, size: file.size, text: null, url }
}

/** 팀 클라우드 파일 미리보기 */
function CloudViewer({ fileId, onBack, onClose }) {
  const [detail, setDetail] = useState(null)
  const [versionId, setVersionId] = useState(null)
  const [links, setLinks] = useState(null)
  const [text, setText] = useState(null)
  const [error, setError] = useState('')

  useEffect(() => {
    let alive = true
    setDetail(null)
    setVersionId(null)
    setLinks(null)
    setText(null)
    setError('')
    get(`/api/files/${fileId}`)
      .then((d) => alive && setDetail(d))
      .catch((e) => alive && setError(e.message))
    return () => { alive = false }
  }, [fileId])

  useEffect(() => {
    if (!detail) return undefined
    let stopped = false
    let timer = null
    let tries = 0
    setLinks(null)
    setText(null)
    setError('')
    const q = versionId ? `?versionId=${versionId}` : ''

    const load = () => get(`/api/files/${fileId}/links${q}`)
      .then(async (l) => {
        if (stopped) return
        setLinks(l)
        if (l.previewStatus === 'PENDING') {
          // 변환이 너무 오래 걸리면 계속 돌지 않고 알려요
          if (++tries < POLL_MAX) timer = setTimeout(load, POLL_MS)
          else setError('미리보기를 만드는 데 너무 오래 걸려요. 잠시 뒤 다시 열어 주세요.')
          return
        }
        if (l.previewUrl && detail.file.kind === 'TEXT') {
          const res = await fetch(l.previewUrl)
          if (!res.ok) throw new Error(`미리보기를 불러오지 못했어요 (${res.status})`)
          const body = await res.text()
          if (!stopped) {
            setText(body.length > TEXT_LIMIT ? `${body.slice(0, TEXT_LIMIT)}\n\n… (앞부분만 보여 줘요. 전체는 내려받아 주세요)` : body)
          }
        }
      })
      .catch((e) => { if (!stopped) setError(e.message) })

    load()
    return () => {
      stopped = true
      clearTimeout(timer)
    }
  }, [detail, fileId, versionId])

  const f = detail?.file
  const versions = detail?.versions ?? []
  const current = versions.find((v) => v.id === versionId) ?? versions[0]

  return (
    <>
      <div className="mt-file-head">
        <button type="button" className="icon-btn mt-icon-dark" onClick={onBack} aria-label="파일 목록으로" title="파일 목록">
          <Icon name="arrowLeft" size={16} />
        </button>
        {f && <FileTypeIcon name={f.name} size={22} />}
        <b className="mt-file-title" title={f?.name}>{f?.name ?? '불러오는 중…'}</b>
        {versions.length > 1 && (
          <select className="mt-file-ver" aria-label="버전 선택" value={versionId ?? ''}
            onChange={(e) => setVersionId(e.target.value ? Number(e.target.value) : null)}>
            {versions.map((v, i) => (
              <option key={v.id} value={i === 0 ? '' : v.id}>v{v.versionNo}{i === 0 ? ' (최신)' : ''}</option>
            ))}
          </select>
        )}
        {/* PDF 원본은 아래 PDF 보기 막대에 다운로드가 있어서 겹치지 않게 숨겨요.
            그 밖(이미지·영상·텍스트, PDF 로 바꿔 보여 주는 PPT·Word 등)은 여기서 원본을 받아요 */}
        {links?.downloadUrl && f && f.kind !== 'PDF' && (
          <a className="icon-btn mt-icon-dark" href={links.downloadUrl} download aria-label="내려받기" title={`내려받기${current ? ` (v${current.versionNo})` : ''}`}>
            <Icon name="download" size={16} />
          </a>
        )}
        <button type="button" className="icon-btn mt-icon-dark" onClick={onClose} aria-label="화면 분할 닫기" title="화면 분할 닫기">
          <Icon name="close" size={16} />
        </button>
      </div>

      <div className="mt-file-body">
        {error && <div className="mt-file-empty" role="alert"><p>{error}</p></div>}
        {!error && (!f || !links) && <div className="mt-file-empty"><p className="mt-dim">불러오는 중…</p></div>}
        {!error && f && links && (
          links.previewStatus === 'PENDING' ? (
            <div className="mt-file-empty" role="status">
              <span className="mt-file-spinner" aria-hidden="true" />
              <p>미리보기를 만들고 있어요…<br /><span className="mt-dim">문서 크기에 따라 몇 초에서 1분쯤 걸려요.</span></p>
            </div>
          ) : !links.previewUrl && links.previewError ? (
            <div className="mt-file-empty">
              <Icon name="file" size={32} />
              <p>{links.previewError}</p>
            </div>
          ) : !links.previewUrl ? (
            <div className="mt-file-empty">
              <Icon name="file" size={32} />
              <p>이 형식({f.mimeType ?? '알 수 없음'})은 미리보기를 지원하지 않아요.</p>
              {links.downloadUrl && (
                <a className="btn btn-primary btn-sm" href={links.downloadUrl} download>
                  <Icon name="download" size={14} /> 내려받기
                </a>
              )}
            </div>
          ) : f.kind === 'IMAGE' ? (
            <div className="mt-file-media"><img src={links.previewUrl} alt={f.name} /></div>
          ) : f.kind === 'VIDEO' ? (
            <div className="mt-file-media"><video src={links.previewUrl} controls /></div>
          ) : f.kind === 'AUDIO' ? (
            <div className="mt-file-empty"><audio src={links.previewUrl} controls /></div>
          ) : f.kind === 'PDF' || links.previewStatus === 'READY' ? (
            <iframe className="mt-file-frame" src={links.previewUrl} title={`${f.name} 미리보기`} />
          ) : f.kind === 'TEXT' ? (
            <pre className="mt-file-text">{text ?? '불러오는 중…'}</pre>
          ) : null
        )}
      </div>
    </>
  )
}

/** 내 컴퓨터에서 연 파일 미리보기 */
function LocalViewer({ file, onBack, onClose }) {
  return (
    <>
      <div className="mt-file-head">
        <button type="button" className="icon-btn mt-icon-dark" onClick={onBack} aria-label="파일 목록으로" title="파일 목록">
          <Icon name="arrowLeft" size={16} />
        </button>
        <FileTypeIcon name={file.name} size={22} />
        <b className="mt-file-title" title={file.name}>{file.name}</b>
        <span className="mt-file-badge">내 파일</span>
        <button type="button" className="icon-btn mt-icon-dark" onClick={onClose} aria-label="화면 분할 닫기" title="화면 분할 닫기">
          <Icon name="close" size={16} />
        </button>
      </div>
      <div className="mt-file-body">
        {file.kind === 'IMAGE' && <div className="mt-file-media"><img src={file.url} alt={file.name} /></div>}
        {file.kind === 'VIDEO' && <div className="mt-file-media"><video src={file.url} controls /></div>}
        {file.kind === 'AUDIO' && <div className="mt-file-empty"><audio src={file.url} controls /></div>}
        {file.kind === 'PDF' && <iframe className="mt-file-frame" src={file.url} title={`${file.name} 미리보기`} />}
        {file.kind === 'TEXT' && <pre className="mt-file-text">{file.text}</pre>}
        {file.kind === 'OTHER' && (
          <div className="mt-file-empty">
            <Icon name="file" size={32} />
            <p>이 형식은 브라우저에서 바로 볼 수 없어요.<br /><span className="mt-dim">PDF·이미지·텍스트·영상·음성 파일을 바로 열거나, 팀 클라우드에 올린 문서를 열어 보세요.</span></p>
          </div>
        )}
      </div>
    </>
  )
}

/**
 * 회의 화면 분할용 파일 보기 패널.
 * 팀 클라우드 파일(PDF·PPT·Word·Excel·HWPX·이미지·코드 등)과 내 컴퓨터 파일을 회의 화면 옆에서 같이 봐요.
 */
export default function MeetingFilePane({ teamId, selected, onSelect, onClose }) {
  const [folders, setFolders] = useState([])
  const [folderId, setFolderId] = useState(null)
  const [files, setFiles] = useState(null)
  const [query, setQuery] = useState('')
  const [searching, setSearching] = useState('')
  const [error, setError] = useState('')
  const [dragOver, setDragOver] = useState(false)
  const inputRef = useRef(null)
  const seqRef = useRef(0)

  const byId = useMemo(() => new Map(folders.map((f) => [f.id, f])), [folders])
  const childFolders = useMemo(
    () => (searching ? [] : folders.filter((f) => (f.parentId ?? null) === folderId)),
    [folders, folderId, searching],
  )
  const path = useMemo(() => {
    const out = []
    let cur = folderId ? byId.get(folderId) : null
    while (cur) {
      out.unshift(cur)
      cur = cur.parentId ? byId.get(cur.parentId) : null
    }
    return out
  }, [folderId, byId])

  useEffect(() => {
    if (!teamId) return undefined
    let alive = true
    get(`/api/teams/${teamId}/folders`)
      .then((list) => alive && setFolders(list))
      .catch(() => {})
    return () => { alive = false }
  }, [teamId])

  const loadFiles = useCallback(async () => {
    if (!teamId) return
    const seq = ++seqRef.current
    setError('')
    try {
      const url = searching
        ? `/api/teams/${teamId}/files?q=${encodeURIComponent(searching)}`
        : `/api/teams/${teamId}/files${folderId ? `?folderId=${folderId}` : ''}`
      const list = await get(url)
      if (seq === seqRef.current) setFiles(list)
    } catch (e) {
      if (seq === seqRef.current) setError(e.message)
    }
  }, [teamId, folderId, searching])

  useEffect(() => { loadFiles() }, [loadFiles])

  const openLocal = async (file) => {
    if (!file) return
    try {
      setDropError('')
      onSelect(await readLocalFile(file))
    } catch {
      // 파일을 보고 있는 중이면 목록 쪽 오류 칸이 안 보여서 위에 따로 띄워요
      if (selected) setDropError('파일을 열지 못했어요.')
      else setError('파일을 열지 못했어요.')
    }
  }
  const [dropError, setDropError] = useState('')

  const onDrop = (e) => {
    e.preventDefault()
    setDragOver(false)
    const file = e.dataTransfer?.files?.[0]
    if (file) openLocal(file)
  }

  return (
    <section
      className={`mt-file-pane ${dragOver ? 'is-drop' : ''}`}
      aria-label="파일 같이 보기"
      onDragOver={(e) => { if (e.dataTransfer?.types?.includes('Files')) { e.preventDefault(); setDragOver(true) } }}
      onDragLeave={(e) => { if (!e.currentTarget.contains(e.relatedTarget)) setDragOver(false) }}
      onDrop={onDrop}
      ref={menuScope(() => ({
        title: '파일 같이 보기',
        items: [
          !selected && { key: 'fp-local', label: '내 파일 열기', icon: 'upload', onSelect: () => inputRef.current?.click() },
          !selected && folderId !== null && { key: 'fp-root', label: '팀 클라우드 처음으로', icon: 'folder', onSelect: () => { setQuery(''); setSearching(''); setFolderId(null) } },
          !selected && { key: 'fp-reload', label: '파일 목록 새로고침', icon: 'refresh', onSelect: () => loadFiles() },
          selected && { key: 'fp-back', label: '파일 목록으로', icon: 'arrowLeft', onSelect: () => onSelect(null) },
          { key: 'fp-close', label: '화면 분할 닫기', icon: 'close', onSelect: onClose },
        ],
      }))}
    >
      {dropError && selected && (
        <p className="error-banner" role="alert" onClick={() => setDropError('')}>{dropError}</p>
      )}
      {selected?.source === 'cloud' ? (
        <CloudViewer fileId={selected.id} onBack={() => onSelect(null)} onClose={onClose} />
      ) : selected?.source === 'local' ? (
        <LocalViewer file={selected} onBack={() => onSelect(null)} onClose={onClose} />
      ) : (
        <>
          <div className="mt-file-head">
            <Icon name="split" size={16} className="mt-file-head-ic" />
            <b className="mt-file-title">파일 같이 보기</b>
            <button type="button" className="mt-rec-btn" onClick={() => inputRef.current?.click()}>
              <Icon name="upload" size={13} /> 내 파일
            </button>
            <input ref={inputRef} type="file" hidden onChange={(e) => { openLocal(e.target.files?.[0]); e.target.value = '' }} />
            <button type="button" className="icon-btn mt-icon-dark" onClick={onClose} aria-label="화면 분할 닫기" title="화면 분할 닫기">
              <Icon name="close" size={16} />
            </button>
          </div>

          <div className="mt-file-toolbar">
            <form className="mt-file-search" onSubmit={(e) => { e.preventDefault(); setSearching(query.trim()) }}>
              <Icon name="search" size={14} />
              <input className="input" value={query} onChange={(e) => { setQuery(e.target.value); if (!e.target.value.trim() && searching) setSearching('') }}
                placeholder="팀 클라우드 파일 검색" aria-label="팀 클라우드 파일 검색" />
              {(query || searching) && (
                <button type="button" className="icon-btn mt-icon-dark" aria-label="검색 지우기"
                  onClick={() => { setQuery(''); setSearching('') }}>
                  <Icon name="close" size={14} />
                </button>
              )}
            </form>
            {!searching && (
              <nav className="mt-file-crumb" aria-label="폴더 위치">
                <button type="button" className={folderId === null ? 'on' : ''} onClick={() => setFolderId(null)}>팀 클라우드</button>
                {path.map((f) => (
                  <Fragment key={f.id}>
                    <Icon name="chevron" size={13} />
                    <button type="button" className={folderId === f.id ? 'on' : ''} onClick={() => setFolderId(f.id)}>{f.name}</button>
                  </Fragment>
                ))}
              </nav>
            )}
          </div>

          <div className="mt-file-list-wrap">
            {error && <div className="mt-file-empty" role="alert"><p>{error}</p></div>}
            {!error && files === null && <div className="mt-file-empty"><p className="mt-dim">불러오는 중…</p></div>}
            {!error && files !== null && childFolders.length === 0 && files.length === 0 && (
              <div className="mt-file-empty">
                <Icon name="folder" size={28} />
                <p>{searching ? '검색 결과가 없어요.' : '이 폴더에 파일이 없어요.'}<br />
                  <span className="mt-dim">오른쪽 위 ‘내 파일’을 누르거나 파일을 끌어다 놓아도 바로 볼 수 있어요.</span>
                </p>
              </div>
            )}
            {!error && files !== null && (childFolders.length > 0 || files.length > 0) && (
              <ul className="mt-file-list">
                {childFolders.map((f) => (
                  <li key={`d-${f.id}`}>
                    <button type="button" className="mt-file-row" onClick={() => setFolderId(f.id)}
                      ref={menuScope(() => ({ title: f.name, items: [{ key: 'fp-dir', label: '폴더 열기', icon: 'folder', onSelect: () => setFolderId(f.id) }] }))}>
                      <FolderTypeIcon size={26} />
                      <span className="mt-file-row-main">
                        <b>{f.name}</b>
                        <span>폴더</span>
                      </span>
                      <Icon name="chevron" size={15} className="mt-file-row-arrow" />
                    </button>
                  </li>
                ))}
                {files.map((f) => (
                  <li key={`f-${f.id}`}>
                    <button type="button" className="mt-file-row" onClick={() => onSelect({ source: 'cloud', id: f.id, name: f.name })}
                      ref={menuScope(() => ({ title: f.name, items: [{ key: 'fp-view', label: '같이 보기로 열기', icon: 'eye', onSelect: () => onSelect({ source: 'cloud', id: f.id, name: f.name }) }] }))}>
                      <FileTypeIcon name={f.name} size={26} />
                      <span className="mt-file-row-main">
                        <b>{f.name}</b>
                        <span>v{f.versionNo} · {formatBytes(f.sizeBytes)}</span>
                      </span>
                    </button>
                  </li>
                ))}
              </ul>
            )}
          </div>
        </>
      )}
    </section>
  )
}

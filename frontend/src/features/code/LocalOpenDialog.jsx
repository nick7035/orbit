import { useRef, useState } from 'react'
import { api } from '../../api.js'
import { formatBytes } from '../../format.js'
import Icon from '../../components/Icon.jsx'
import Modal from '../../components/Modal.jsx'

const MAX_BYTES = 1024 * 1024 // 글자 파일 하나당 1MB
const MAX_FILES = 50
const MAX_SKIPPED = 200 // 건너뛴 파일은 이만큼만 보여 줘요
const MAX_LOOK = 5000 // 이만큼만 살펴봐요
const IGNORED_DIRS = new Set(['node_modules', '.git', 'dist', 'build', '.next', '.idea', '.vscode', 'target', '__pycache__'])

const isIgnored = (rel) => rel.split('/').slice(0, -1).some((s) => IGNORED_DIRS.has(s))
const cleanRel = (p) => p.replace(/\\/g, '/').replace(/^\/+/, '')

/** "src/a.js" → "src/a (1).js" 처럼 비어 있는 경로 */
function uniquePath(path, taken) {
  if (!taken.has(path)) return path
  const slash = path.lastIndexOf('/')
  const dir = slash >= 0 ? path.slice(0, slash + 1) : ''
  const name = path.slice(slash + 1)
  const dot = name.lastIndexOf('.')
  const base = dot > 0 ? name.slice(0, dot) : name
  const ext = dot > 0 ? name.slice(dot) : ''
  for (let i = 1; i < 1000; i++) {
    const next = `${dir}${base} (${i})${ext}`
    if (!taken.has(next)) return next
  }
  return `${dir}${base} (${Date.now()})${ext}`
}

/**
 * 내 컴퓨터(로컬 디스크)의 파일·폴더를 실시간 코딩으로 열어요.
 * 글자로 된 파일(1MB 이하)만 가져와서 팀 코드 문서로 만들고, 만든 뒤에는 여러 명이 같이 고칠 수 있어요.
 * existing: 지금 브랜치에 있는 파일 경로들 (겹치면 "이름 (1)" 로 만들어요)
 */
export default function LocalOpenDialog({ teamId, repoId, branch, dir = '', existing, onClose, onDone }) {
  const [items, setItems] = useState(null) // [{ key, rel, text, size, skip }]
  const [target, setTarget] = useState(dir)
  const [reading, setReading] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [over, setOver] = useState(false)
  const fileInput = useRef(null)
  const dirInput = useRef(null)

  const read = async (fileList) => {
    const list = [...fileList].filter((f) => f.size > 0 || f.name)
    if (list.length === 0) return
    setReading(true)
    setError('')
    const out = []
    let ok = 0
    let skipped = 0
    // 건너뛰는 폴더의 파일이 앞을 채워서 정작 열 파일을 못 보는 일이 없게 뒤로 보내요
    const files = list.map((file) => [file, cleanRel(file.webkitRelativePath || file.name)])
    const look = [...files.filter(([, rel]) => !isIgnored(rel)).slice(0, MAX_LOOK), ...files.filter(([, rel]) => isIgnored(rel)).slice(0, MAX_SKIPPED)]
    for (const [file, rel] of look) {
      const item = { key: `${rel}-${file.size}-${file.lastModified}`, rel, size: file.size, text: '', skip: '' }
      if (isIgnored(rel)) item.skip = '자동으로 건너뛰는 폴더예요'
      else if (file.size > MAX_BYTES) item.skip = '1MB 가 넘어요'
      else if (ok >= MAX_FILES) item.skip = `한 번에 ${MAX_FILES}개까지만 열 수 있어요`
      else {
        try {
          const head = await file.slice(0, 8192).text() // 그림 같은 파일은 앞만 보고 넘어가요
          const text = head.includes('\u0000') ? head : await file.text()
          if (text.includes('\u0000')) item.skip = '글자 파일이 아니에요'
          else item.text = text
        } catch {
          item.skip = '읽지 못했어요'
        }
      }
      if (!item.skip) ok++
      else if (++skipped > MAX_SKIPPED) continue
      out.push(item)
    }
    setItems(out)
    setReading(false)
  }

  const submit = async () => {
    setBusy(true)
    setError('')
    const taken = new Set(existing)
    const created = []
    const done = new Set()
    try {
      const base = cleanRel(target.trim()).replace(/\/+$/, '')
      for (const it of items.filter((i) => !i.skip)) {
        const path = uniquePath(base ? `${base}/${it.rel}` : it.rel, taken)
        taken.add(path)
        created.push(await api(`/api/teams/${teamId}/code/files`, {
          method: 'POST', body: JSON.stringify({ repoId, branch, path, content: it.text }),
        }))
        done.add(it.key)
      }
      onDone(created)
    } catch (e) {
      setError(`${created.length}개를 열고 멈췄어요: ${e.message}`)
      setItems((list) => list.filter((i) => !done.has(i.key))) // 다시 누르면 남은 것만 열어요
      if (created.length > 0) onDone(created, true)
      setBusy(false)
    }
  }

  const ready = items?.filter((i) => !i.skip) ?? []
  return (
    <Modal title="내 컴퓨터에서 열기" onClose={() => !busy && onClose()} width={560}
      footer={items ? (
        <>
          <button type="button" className="btn" onClick={() => { setItems(null); setError('') }} disabled={busy}>다시 고르기</button>
          <button type="button" className="btn btn-primary" onClick={submit} disabled={busy || ready.length === 0}>
            {busy ? '여는 중…' : `${ready.length}개 열기`}
          </button>
        </>
      ) : <button type="button" className="btn" onClick={onClose}>닫기</button>}>
      <input ref={fileInput} type="file" multiple hidden onChange={(e) => { read(e.target.files); e.target.value = '' }} />
      <input ref={dirInput} type="file" multiple hidden webkitdirectory="" onChange={(e) => { read(e.target.files); e.target.value = '' }} />
      {!items ? (
        <div className={`local-drop${over ? ' is-over' : ''}`}
          onDragOver={(e) => { e.preventDefault(); setOver(true) }}
          onDragLeave={() => setOver(false)}
          onDrop={(e) => { e.preventDefault(); setOver(false); if (e.dataTransfer.files?.length) read(e.dataTransfer.files) }}>
          <Icon name="upload" size={26} />
          <p>{reading ? '파일을 읽는 중…' : <>내 컴퓨터의 코드 파일을 끌어다 놓거나 아래에서 골라 주세요.<br /><span className="muted small">글자로 된 파일(1MB 이하)만 열 수 있어요. 열면 팀원과 같이 고칠 수 있어요.</span></>}</p>
          <div className="row center" style={{ gap: 8 }}>
            <button type="button" className="btn btn-primary" disabled={reading} onClick={() => fileInput.current.click()}><Icon name="file" size={15} /> 파일 고르기</button>
            <button type="button" className="btn" disabled={reading} onClick={() => dirInput.current.click()}><Icon name="folder" size={15} /> 폴더 고르기</button>
          </div>
        </div>
      ) : (
        <>
          <label className="field">
            <span>열 위치 (비워 두면 맨 위)</span>
            <input className="input" value={target} onChange={(e) => setTarget(e.target.value)} placeholder="폴더 경로" maxLength={300} />
          </label>
          <ul className="local-list" aria-label="열 파일">
            {items.map((i) => (
              <li key={i.key} className={i.skip ? 'is-skip' : ''}>
                <Icon name="file" size={14} />
                <span className="local-name" title={i.rel}>{i.rel}</span>
                <span className="muted small num">{formatBytes(i.size)}</span>
                {i.skip && <span className="bad small">{i.skip}</span>}
                {!i.skip && existing.has(target.trim() ? `${cleanRel(target.trim()).replace(/\/+$/, '')}/${i.rel}` : i.rel) && <span className="muted small">같은 이름이 있어 (1) 을 붙여요</span>}
              </li>
            ))}
          </ul>
        </>
      )}
      {error && <p className="bad small" role="alert">{error}</p>}
    </Modal>
  )
}

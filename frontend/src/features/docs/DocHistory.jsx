import { useEffect, useRef, useState } from 'react'
import { get } from '../../api.js'
import Modal from '../../components/Modal.jsx'
import { formatFull } from '../../format.js'
import DocEditor from './DocEditor.jsx'
import WideScroll from './WideScroll.jsx'

const WHY = { TOO_LARGE: '너무 커서 여기서 볼 수 없는 버전이에요. 클라우드에서 내려받아 주세요.' }

/** 버전 기록: 왼쪽에서 고르면 그때의 글을 보여 주고, 그 글로 되돌려요 */
export default function DocHistory({ fileId, images, canRestore, onRestore, onClose }) {
  const [versions, setVersions] = useState(null)
  const [picked, setPicked] = useState(null)
  const [text, setText] = useState(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const editor = useRef(null)

  useEffect(() => {
    let alive = true
    get(`/api/files/${fileId}`).then((d) => {
      if (!alive) return
      setVersions(d.versions)
      setPicked(d.versions[0]?.id ?? null)
    }).catch((e) => { if (alive) setError(e.message) })
    return () => { alive = false }
  }, [fileId])

  useEffect(() => {
    if (picked == null) return undefined
    let alive = true
    setText(null)
    setError('')
    get(`/api/files/${fileId}/text?versionId=${picked}`).then((d) => {
      if (!alive) return
      if (d.text == null) return setError(WHY[d.reason] ?? '이 버전은 볼 수 없어요.')
      editor.current?.load(d.text)
      return setText({ value: d.text, broken: d.reason === 'NOT_UTF8' })
    }).catch((e) => { if (alive) setError(e.message) })
    return () => { alive = false }
  }, [fileId, picked])

  const latest = versions?.[0]?.id === picked
  const restore = async () => {
    setBusy(true)
    setError('')
    try {
      await onRestore(text.value)
      onClose()
    } catch (e) {
      setError(e.message)
      setBusy(false)
    }
  }

  return (
    <Modal wide title="버전 기록" onClose={onClose} footer={canRestore && (
      <>
        <span className="muted doc-history-note">지금 글도 버전 기록에 남아요</span>
        <button type="button" className="btn btn-primary" onClick={restore} disabled={busy || latest || !text || text.broken}>
          {busy ? '되돌리는 중…' : '이 버전으로 되돌리기'}
        </button>
      </>
    )}>
      <div className="doc-history">
        <ul aria-label="버전">
          {!versions && !error && <li className="muted">불러오는 중…</li>}
          {versions?.map((v, i) => (
            <li key={v.id}>
              <button type="button" aria-pressed={v.id === picked} onClick={() => setPicked(v.id)}>
                <b className="num">{formatFull(v.createdAt)}</b>
                <span className="muted">v{v.versionNo}{i === 0 ? ' · 지금 글' : ''}</span>
              </button>
            </li>
          ))}
        </ul>
        <div className="doc-history-view">
          {error && <p className="error-banner" role="alert">{error}</p>}
          {!text && !error && <p className="muted" role="status">불러오는 중…</p>}
          <div hidden={!text}><DocEditor ref={editor} editable={false} images={images} label="고른 버전의 글" /></div>
          <WideScroll />
        </div>
      </div>
    </Modal>
  )
}

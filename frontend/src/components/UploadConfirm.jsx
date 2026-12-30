import { useEffect, useRef, useState } from 'react'
import Modal from './Modal.jsx'
import Icon from './Icon.jsx'
import { formatBytes } from '../format.js'
import './upload-confirm.css'

/** 파일 이름 끝의 확장자 (없으면 'FILE') */
const extOf = (name) => {
  const dot = name.lastIndexOf('.')
  return dot > 0 && dot < name.length - 1 ? name.slice(dot + 1, dot + 6).toUpperCase() : 'FILE'
}

/**
 * 올리기 전에 어떤 파일을 올리는지 미리 보여 주고 확인을 받아요.
 * 사진은 그림으로, 동영상은 첫 장면으로, 나머지는 확장자와 크기로 보여 줘요. 목록에서 몇 개를 빼고 올릴 수도 있어요.
 *   const confirmUpload = useUploadConfirm()
 *   const files = await confirmUpload.ask(list, { where: '팀 클라우드 · 디자인' })  // 취소하면 null
 *   {confirmUpload.node}
 */
export function useUploadConfirm() {
  const [asking, setAsking] = useState(null)
  // 창이 떠 있는 중에 또 묻게 되면 앞 질문은 취소로 끝내요 (안 그러면 앞 Promise 가 영영 안 끝나요)
  const current = useRef(null)
  const ask = (files, opts = {}) => new Promise((resolve) => {
    current.current?.(null)
    current.current = resolve
    setAsking({ files: [...files], ...opts, resolve, id: Date.now() + Math.random() })
  })
  const node = asking && (
    <UploadConfirm key={asking.id} files={asking.files} where={asking.where} note={asking.note} hintsFor={asking.hintsFor}
      onDone={(picked) => { if (current.current === asking.resolve) current.current = null; asking.resolve(picked); setAsking(null) }} />
  )
  return { ask, node }
}

function UploadConfirm({ files, where, note, hintsFor, onDone }) {
  const [list, setList] = useState(() => files.map((file, i) => ({ id: i, file })))
  // 파일마다 덧붙일 알림 (예: 다른 폴더에도 같은 이름이 있어요). 늦게 와도 창은 먼저 떠요
  const [hints, setHints] = useState(() => new Map())
  useEffect(() => {
    if (!hintsFor) return undefined
    let alive = true
    Promise.resolve(hintsFor(files)).then((m) => { if (alive && m) setHints(m) }).catch(() => {})
    return () => { alive = false }
    // 창이 열릴 때 한 번만 확인해요
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])
  const hinted = list.filter((x) => hints.has(x.file.name)).length
  // 사진·동영상만 미리보기 주소를 만들고, 창이 닫히면 돌려줘요
  // (effect 안에서 만들어야 <StrictMode> 개발 모드의 정리→재실행에도 주소가 살아 있어요)
  const [urls, setUrls] = useState(() => new Map())
  useEffect(() => {
    const m = new Map()
    // 처음 받은 목록 기준으로 한 번만 만들어요 (빼기만 하므로 다시 만들 필요가 없어요)
    files.forEach((file, id) => {
      if (/^(image|video)\//.test(file.type)) m.set(id, URL.createObjectURL(file))
    })
    setUrls(m)
    return () => m.forEach((u) => URL.revokeObjectURL(u))
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  const total = list.reduce((sum, x) => sum + x.file.size, 0)
  const one = list.length === 1
  const remove = (id) => setList((l) => l.filter((x) => x.id !== id))

  return (
    <Modal title={files.length > 1 ? `파일 ${files.length}개를 올릴까요?` : '이 파일을 올릴까요?'} width={one ? 460 : 560}
      onClose={() => onDone(null)}
      footer={<>
        <button type="button" className="btn btn-ghost" onClick={() => onDone(null)}>취소</button>
        <button type="button" className="btn btn-primary" disabled={!list.length} onClick={() => onDone(list.map((x) => x.file))}>
          {list.length > 1 ? `${list.length}개 올리기` : '올리기'}
        </button>
      </>}>
      {where && <p className="upc-where"><Icon name="clip" size={14} /> <b>{where}</b>에 올려요{note ? ` · ${note}` : ''}</p>}
      {hinted > 0 && (
        <p className="upc-warn" role="status">
          {hinted > 1 ? `${hinted}개 파일이` : '이 파일이'} 다른 폴더에도 같은 이름으로 있어요. 같은 파일을 두 번 올리는 건 아닌지 확인해 주세요.
        </p>
      )}
      {list.length === 0 ? (
        <p className="upc-empty">올릴 파일을 모두 뺐어요.</p>
      ) : (
        <ul className={`upc-list${one ? ' is-one' : ''}`}>
          {list.map(({ id, file }) => {
            const url = urls.get(id)
            return (
              <li key={id} className="upc-item">
                <div className="upc-thumb">
                  {url && file.type.startsWith('image/') ? (
                    <img src={url} alt="" />
                  ) : url ? (
                    <video src={url} muted preload="metadata" />
                  ) : (
                    <span className="upc-ext"><Icon name="file" size={one ? 30 : 22} /><b>{extOf(file.name)}</b></span>
                  )}
                  {url && file.type.startsWith('video/') && <span className="upc-badge"><Icon name="video" size={12} /></span>}
                </div>
                <div className="upc-meta">
                  <span className="upc-name" title={file.name}>{file.name}</span>
                  <span className="upc-size">{formatBytes(file.size)}</span>
                  {hints.has(file.name) && <span className="upc-hint">{hints.get(file.name)}</span>}
                </div>
                {files.length > 1 && (
                  <button type="button" className="icon-btn upc-remove" aria-label={`${file.name} 빼기`} title="이 파일은 빼기" onClick={() => remove(id)}>
                    <Icon name="close" size={14} />
                  </button>
                )}
              </li>
            )
          })}
        </ul>
      )}
      {list.length > 1 && <p className="upc-total">모두 {list.length}개 · {formatBytes(total)}</p>}
    </Modal>
  )
}

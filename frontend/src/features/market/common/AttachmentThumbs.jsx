import { useEffect, useState } from 'react'
import { authHeaders } from '../../../api.js'
import { formatBytes } from '../../../format.js'

/**
 * 의뢰 참고 자료 중 사진을 작은 그림으로 보여 주는 조각.
 * 참고 자료는 로그인한 사람만 받을 수 있어서(&lt;img src&gt; 는 로그인 헤더를 못 보내요) 한 번 받아 화면 안 주소로 그려요.
 */

export const IMAGE_ACCEPT = 'image/png,image/jpeg,image/gif,image/webp'
const IMAGE_TYPES = IMAGE_ACCEPT.split(',')

/** 사진(PNG·JPG·GIF·WEBP)인지. mime 이 없으면 파일 이름 끝으로 봐요 */
export function isImage(mime, name = '') {
  if (mime) return IMAGE_TYPES.includes(mime.toLowerCase())
  return /\.(png|jpe?g|gif|webp)$/i.test(name)
}

/** 로그인이 필요한 사진 주소를 받아 그려요. 못 받으면 onFail */
function useAuthImage(path) {
  const [url, setUrl] = useState(null)
  const [failed, setFailed] = useState(false)
  useEffect(() => {
    // 주소가 바뀌면 이전 사진(이미 지운 blob 주소)과 실패 표시를 비우고 새로 받아요
    setUrl(null)
    setFailed(false)
    if (!path) return undefined
    let alive = true
    let made = null
    fetch(path, { headers: authHeaders() })
      .then((res) => (res.ok ? res.blob() : Promise.reject(new Error(String(res.status)))))
      .then((blob) => {
        if (!alive) return
        made = URL.createObjectURL(blob)
        setUrl(made)
      })
      .catch(() => alive && setFailed(true))
    return () => {
      alive = false
      if (made) URL.revokeObjectURL(made)
    }
  }, [path])
  return { url, failed }
}

/** 고른 파일(아직 안 올린 것)의 미리 보기 주소 */
function useFileUrl(file) {
  const [url, setUrl] = useState(null)
  useEffect(() => {
    const u = URL.createObjectURL(file)
    setUrl(u)
    return () => URL.revokeObjectURL(u)
  }, [file])
  return url
}

/** 올려 둔 사진 한 장 (누르면 onOpen(url): 크게 보기·내려받기) */
export function SavedImageThumb({ attachment, onOpen, onRemove }) {
  const { url, failed } = useAuthImage(`/api/market/requests/attachments/${attachment.id}`)
  return (
    <figure className="mk-thumb">
      <button type="button" className="mk-thumb-img" onClick={() => onOpen?.(url)} title={`${attachment.name} 크게 보기`}
        disabled={!url && !failed}>
        {url ? <img src={url} alt={attachment.name} /> : <span className="muted small">{failed ? '불러오지 못했어요' : '불러오는 중…'}</span>}
      </button>
      <figcaption>
        <span className="mk-thumb-name" title={attachment.name}>{attachment.name}</span>
        <span className="muted">{formatBytes(attachment.sizeBytes)}</span>
        {onRemove && <button type="button" className="btn-ghost btn-sm" onClick={onRemove}>지우기</button>}
      </figcaption>
    </figure>
  )
}

/** 고른 사진 한 장 (저장할 때 올라가요) */
export function PendingImageThumb({ file, onRemove }) {
  const url = useFileUrl(file)
  return (
    <figure className="mk-thumb">
      <span className="mk-thumb-img">{url && <img src={url} alt={file.name} />}</span>
      <figcaption>
        <span className="mk-thumb-name" title={file.name}>{file.name}</span>
        <span className="muted">{formatBytes(file.size)} · 저장할 때 올라가요</span>
        {onRemove && <button type="button" className="btn-ghost btn-sm" onClick={onRemove}>빼기</button>}
      </figcaption>
    </figure>
  )
}

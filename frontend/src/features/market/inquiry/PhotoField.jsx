import { useRef, useState } from 'react'
import { upload } from '../../../api.js'
import Icon from '../../../components/Icon.jsx'
import InquiryPhotos from './InquiryPhotos.jsx'

const MAX_PHOTOS = 3

/** 문의에 붙일 사진 고르기 (3장까지). onChange 는 (지금 목록) => 새 목록 을 받아요. 올리는 동안 onBusy(true) */
export default function PhotoField({ images, onChange, onBusy, onError, hint }) {
  const input = useRef(null)
  const [uploading, setUploading] = useState(false)
  const busy = (on) => {
    setUploading(on)
    onBusy(on)
  }

  const add = async (list) => {
    const files = [...list].slice(0, MAX_PHOTOS - images.length)
    if (!files.length) return
    if (files.some((f) => f.size > 5 * 1024 * 1024)) {
      onError('사진은 한 장에 5MB 까지 올릴 수 있어요')
      return
    }
    onError('')
    busy(true)
    try {
      for (const f of files) {
        const r = await upload('/api/market/images', f).promise
        onChange((cur) => [...cur, r.url])
      }
    } catch (e) {
      onError(e.message)
    } finally {
      busy(false)
    }
  }

  return (
    <div className="field"><span>사진 (선택)</span>
      <div className="iq-photos">
        <InquiryPhotos urls={images} onRemove={(url) => onChange((cur) => cur.filter((u) => u !== url))} />
        {images.length < MAX_PHOTOS && (
          <button type="button" className="iq-add" disabled={uploading} onClick={() => input.current?.click()}>
            <Icon name="plus" size={18} />{uploading ? '올리는 중…' : `${images.length} / ${MAX_PHOTOS}`}
          </button>
        )}
      </div>
      {hint && <small className="muted">{hint}</small>}
      <input ref={input} type="file" hidden multiple accept="image/png,image/jpeg,image/gif,image/webp" aria-label="사진 고르기"
        onChange={(e) => { add(e.target.files); e.target.value = '' }} />
    </div>
  )
}

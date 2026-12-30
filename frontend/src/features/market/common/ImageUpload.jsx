import { useRef, useState } from 'react'
import { upload } from '../../../api.js'
import Icon from '../../../components/Icon.jsx'

/**
 * 마켓 사진 올리기 (프로필 사진·의뢰 대표 사진·서비스 썸네일).
 * 올리면 서버가 /api/market/images/… 주소를 주고, onChange(url) 로 넘겨줘요. 저장은 각 화면의 저장 버튼으로.
 *   <ImageUpload value={form.avatarUrl} onChange={(url) => setForm((f) => ({ ...f, avatarUrl: url }))} shape="circle" />
 *   (올리는 동안 다른 칸을 고칠 수 있어서 setForm 은 꼭 함수형으로)
 *
 * @param shape circle(프로필 사진) / wide(16:9 표지)
 */
export default function ImageUpload({ value, onChange, shape = 'wide', label = '사진 올리기' }) {
  const input = useRef(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  const pick = async (file) => {
    if (!file) return
    if (file.size > 5 * 1024 * 1024) {
      setError('사진은 5MB 까지 올릴 수 있어요')
      return
    }
    setBusy(true)
    setError('')
    try {
      const r = await upload('/api/market/images', file).promise
      onChange(r.url)
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className={`mk-img-up is-${shape}`}>
      <button type="button" className="mk-img-box" onClick={() => input.current?.click()} disabled={busy}
        aria-label={value ? '사진 바꾸기' : label}>
        {value
          ? <img src={value} alt="" />
          : shape === 'circle'
            ? <Icon name="upload" size={22} /> /* 동그라미는 작아서 글자 대신 아이콘 (글자는 옆 버튼에) */
            : <span className="mk-img-empty"><Icon name="upload" size={20} />{busy ? '올리는 중…' : label}</span>}
      </button>
      <div className="mk-img-actions">
        <button type="button" className="btn btn-secondary btn-sm" onClick={() => input.current?.click()} disabled={busy}>
          {busy ? '올리는 중…' : value ? '사진 바꾸기' : label}
        </button>
        {value && <button type="button" className="btn-ghost btn-sm" onClick={() => onChange('')} disabled={busy}>빼기</button>}
        <span className="muted small">PNG·JPG·GIF·WEBP, 5MB 까지</span>
      </div>
      {error && <p className="error-banner">{error}</p>}
      <input ref={input} type="file" hidden accept="image/png,image/jpeg,image/gif,image/webp"
        onChange={(e) => { pick(e.target.files?.[0]); e.target.value = '' }} />
    </div>
  )
}

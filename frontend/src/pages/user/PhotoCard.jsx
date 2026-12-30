import { useEffect, useRef, useState } from 'react'
import { api, upload as uploadFile } from '../../api.js'
import { AVATAR_PRESETS } from '../../avatars.js'
import Avatar from '../../components/Avatar.jsx'
import { avatarColors } from '../../format.js'
import './avatar-card.css'

const PHOTO_TYPES = ['image/png', 'image/jpeg', 'image/webp']
const PHOTO_ERROR = 'PNG·JPG·WEBP 파일을 골라 주세요'

/** 사진 가운데를 정사각형으로 잘라 256px 이하 WEBP(안 되면 PNG)로 줄여요. 서버는 1MB 까지만 받아요 */
async function squarePhoto(file) {
  let bitmap = null
  let objectUrl = null
  try {
    let source
    try {
      bitmap = await createImageBitmap(file, { imageOrientation: 'from-image' })
      source = bitmap
    } catch {
      objectUrl = URL.createObjectURL(file)
      const img = new Image()
      img.src = objectUrl
      await img.decode()
      source = img
    }
    const width = source.width || source.naturalWidth
    const height = source.height || source.naturalHeight
    if (!width || !height) throw new Error('empty')
    const side = Math.min(width, height)
    const out = Math.min(256, side) // 작은 사진은 늘리지 않아요
    const canvas = document.createElement('canvas')
    canvas.width = out
    canvas.height = out
    const ctx = canvas.getContext('2d')
    ctx.imageSmoothingQuality = 'high'
    ctx.drawImage(source, (width - side) / 2, (height - side) / 2, side, side, 0, 0, out, out)
    const blob = await new Promise((resolve) => canvas.toBlob(resolve, 'image/webp', 0.9))
    if (!blob || (blob.type !== 'image/webp' && blob.type !== 'image/png')) {
      throw Object.assign(new Error('사진을 줄이지 못했어요. 다른 사진으로 해 보세요'), { shown: true })
    }
    // 브라우저가 WEBP 를 못 만들면 PNG 로 와요 (다시 인코딩하지 않아요)
    return new File([blob], blob.type === 'image/webp' ? 'avatar.webp' : 'avatar.png', { type: blob.type })
  } catch (e) {
    if (e?.shown) throw e
    throw Object.assign(new Error(`사진을 읽지 못했어요. ${PHOTO_ERROR}`), { shown: true })
  } finally {
    bitmap?.close()
    if (objectUrl) URL.revokeObjectURL(objectUrl)
  }
}

/**
 * 프로필 사진: 올리기·지우기·기본 이미지 고르기. 내 정보에서 써요.
 * 고르기만 하면 미리 보기만 바뀌고, [저장]을 눌러야 서버에 적용돼요 ([취소]하면 원래대로).
 * user: 미리 보기에 그릴 사람, current: 지금 정해 둔 사진 주소(없으면 null),
 * endpoint: 올리기(POST)·기본 이미지(PUT)·지우기(DELETE) 주소, onSaved: 서버 응답을 받아요
 */
export default function PhotoCard({ user, current, endpoint, onSaved, note }) {
  // 저장 전 고른 것: null | { kind: 'upload', file, url } | { kind: 'preset', preset } | { kind: 'delete' }
  const [pending, setPending] = useState(null)
  const [busy, setBusy] = useState(null) // null | 'read' | 'save'
  const [error, setError] = useState('')
  const fileInput = useRef(null)

  // 올릴 사진 미리 보기 주소는 바뀌거나 화면을 떠날 때 지워요
  const uploadUrl = pending?.kind === 'upload' ? pending.url : null
  useEffect(() => () => { if (uploadUrl) URL.revokeObjectURL(uploadUrl) }, [uploadUrl])

  const choose = (next) => {
    setError('')
    setPending(next)
  }

  // 저장하면 보일 사진 (null 이면 이름 첫 글자)
  const shown = pending === null ? current
    : pending.kind === 'upload' ? pending.url
      : pending.kind === 'preset' ? pending.preset.url
        : null

  const pickPreset = (preset) => {
    if (busy) return
    choose(preset.url === current ? null : { kind: 'preset', preset })
  }

  const remove = () => {
    if (busy) return
    choose(current ? { kind: 'delete' } : null)
  }

  const onFile = async (e) => {
    const file = e.target.files?.[0]
    e.target.value = '' // 같은 파일을 다시 골라도 바뀐 것으로 알려 줘요
    if (!file || busy) return
    if (file.type && !PHOTO_TYPES.includes(file.type)) {
      setError(PHOTO_ERROR)
      return
    }
    if (file.size > 20 * 1024 * 1024) {
      setError('사진이 너무 커요 (20MB 까지)')
      return
    }
    setBusy('read')
    setError('')
    try {
      const square = await squarePhoto(file)
      choose({ kind: 'upload', file: square, url: URL.createObjectURL(square) })
    } catch (err) {
      setError(err.message)
    } finally {
      setBusy(null)
    }
  }

  const save = async () => {
    if (!pending || busy) return
    setBusy('save')
    setError('')
    try {
      const job = pending.kind === 'upload' ? uploadFile(endpoint, pending.file).promise
        : pending.kind === 'preset' ? api(endpoint, { method: 'PUT', body: JSON.stringify({ preset: pending.preset.key }) })
          : api(endpoint, { method: 'DELETE' })
      onSaved(await job)
      setPending(null)
    } catch (err) {
      setError(err.message || '사진을 바꾸지 못했어요. 다시 시도해 주세요')
    } finally {
      setBusy(null)
    }
  }

  return (
    <section className="card avatar-card">
      <h2>프로필 사진</h2>
      <div className="avatar-card-main">
        {pending === null ? <Avatar user={user} size="lg" /> : <Preview user={user} url={shown} />}
        <div className="avatar-card-actions">
          <button type="button" disabled={!!busy} onClick={() => fileInput.current?.click()}>
            {busy === 'read' ? '사진 읽는 중…' : '사진 올리기'}
          </button>
          {shown && (
            <button type="button" className="secondary" disabled={!!busy} onClick={remove}>사진 삭제</button>
          )}
        </div>
        <input ref={fileInput} type="file" accept="image/png,image/jpeg,image/webp" hidden onChange={onFile} />
      </div>
      <p className="avatar-card-label">기본 이미지</p>
      <div className="avatar-presets" role="group" aria-label="기본 이미지">
        {AVATAR_PRESETS.map((p) => (
          <button key={p.key} type="button" className={`avatar-preset${p.url === shown ? ' is-on' : ''}`}
            aria-pressed={p.url === shown} aria-label={`${p.label} 기본 이미지`} title={p.label}
            disabled={!!busy} onClick={() => pickPreset(p)}>
            <img src={p.url} alt="" width="48" height="48" />
          </button>
        ))}
      </div>
      <p className="hint muted" style={{ marginTop: 10 }}>PNG·JPG·WEBP 사진은 가운데를 정사각형으로 잘라 올려요.</p>
      {note && <p className="hint muted">{note}</p>}
      {error && <p className="hint bad" role="alert">{error}</p>}
      <div className="avatar-card-save">
        {pending && <span className="hint">{PENDING_TEXT[pending.kind]} 저장을 눌러야 적용돼요.</span>}
        {pending && (
          <button type="button" className="secondary" disabled={!!busy} onClick={() => choose(null)}>취소</button>
        )}
        <button type="button" disabled={!pending || !!busy} onClick={save}>
          {busy === 'save' ? '저장하는 중…' : '저장'}
        </button>
      </div>
    </section>
  )
}

const PENDING_TEXT = { upload: '새 사진을 골랐어요.', preset: '기본 이미지를 골랐어요.', delete: '사진을 지울 거예요.' }

/** 저장 전 미리 보기. Avatar 는 저장된 사진만 그려서, 고른 사진은 여기서 그려요 */
function Preview({ user, url }) {
  if (url) {
    return <span className="avatar lg has-img" aria-hidden="true"><img src={url} alt="" draggable={false} /></span>
  }
  const [bg, fg] = avatarColors(user?.id)
  return <span className="avatar lg" style={{ background: bg, color: fg }} aria-hidden="true">{user?.name?.[0] ?? '?'}</span>
}

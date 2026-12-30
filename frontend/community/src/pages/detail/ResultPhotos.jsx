import { useEffect, useRef, useState } from 'react'
import CmIcon from '../../components/CmIcon.jsx'
import { uploadResultImage } from '../../client.js'
import { PHOTO_TYPES, photoProblem } from '../../lib/photos.js'
import { Viewer } from './Gallery.jsx'

export const PHOTO_MAX = 5
let nextKey = 1

/** 이미 올라간 사진({ token, url })을 고르기 칸의 모양으로 */
export const toPicked = (images = []) => images.map(({ token, url }) => ({ key: token, token, url, status: 'done' }))

/**
 * 결과물 쓰는 창의 사진 칸. 고르면 바로 올리고, 미리보기는 브라우저가 가진 파일로 그려요
 * (저장하기 전 사진은 서버 주소로 열리지 않아요).
 *   photos: [{ key, token|null, url, file?, status:'uploading'|'done'|'failed', message? }]
 *   setPhotos 는 setState 처럼 함수를 받아요
 */
export function PhotoPicker({ photos, setPhotos, disabled }) {
  const picker = useRef(null)
  const input = useRef(null)
  const urls = useRef(new Set())
  const [over, setOver] = useState(false)
  const full = photos.length >= PHOTO_MAX
  const removed = useRef(false)

  // 뺀 뒤에는 "사진 넣기"로 초점을 옮겨요. 꽉 찼을 때는 그 단추가 없어서, 다시 그린 다음에 옮겨요
  useEffect(() => {
    if (!removed.current) return
    removed.current = false
    picker.current?.focus()
  }, [photos.length])

  // 창을 닫으면 미리보기 주소를 돌려줘요
  useEffect(() => {
    const made = urls.current
    return () => made.forEach((url) => URL.revokeObjectURL(url))
  }, [])

  const patch = (key, fields) => setPhotos((list) => list.map((p) => (p.key === key ? { ...p, ...fields } : p)))

  const send = async ({ key, file }) => {
    patch(key, { status: 'uploading', message: null })
    try {
      const { token } = await uploadResultImage(file)
      patch(key, { status: 'done', token })
    } catch (err) {
      patch(key, { status: 'failed', message: err.message })
    }
  }

  const take = (files) => {
    const added = files.slice(0, PHOTO_MAX - photos.length).map((file) => {
      const message = photoProblem(file)
      const url = URL.createObjectURL(file)
      urls.current.add(url)
      // 다시 올려도 소용없는 파일은 file 을 두지 않아서 "다시"가 안 보여요
      return { key: `new-${nextKey++}`, token: null, url, file: message ? null : file, status: message ? 'failed' : 'uploading', message }
    })
    setPhotos((list) => [...list, ...added])
    added.filter((p) => p.file).forEach(send)
  }

  const canDrop = !full && !disabled

  return (
    <div role="group" aria-labelledby="cm-result-photos-label" className="cm-result-photos">
      <p className="cm-result-photos-head">
        <span id="cm-result-photos-label" className="cm-report-label">사진 (선택)</span>
        <span className="cm-report-count">{photos.length}/{PHOTO_MAX}</span>
      </p>
      <ul
        className={over ? 'cm-result-picked is-over' : 'cm-result-picked'}
        onDragOver={(e) => {
          if (![...e.dataTransfer.types].includes('Files')) return
          e.preventDefault() // 꽉 찼어도 막아요: 안 그러면 브라우저가 사진 파일을 열어 창이 사라져요
          if (canDrop) setOver(true)
        }}
        onDragLeave={() => setOver(false)}
        onDrop={(e) => {
          e.preventDefault()
          setOver(false)
          if (canDrop) take([...e.dataTransfer.files])
        }}
      >
        {photos.map((p, i) => (
          <li key={p.key} className={p.status === 'failed' ? 'is-failed' : undefined}>
            <img src={p.url} alt={`사진 ${i + 1}`} />
            {p.status === 'uploading' && <span className="cm-result-picked-state" role="status">올리는 중…</span>}
            {p.status === 'failed' && p.file && (
              <button type="button" className="cm-result-picked-state" onClick={() => send(p)}>다시 올리기</button>
            )}
            <button
              type="button"
              className="cm-result-picked-remove"
              aria-label={`사진 ${i + 1} 빼기`}
              disabled={disabled}
              onClick={() => {
                removed.current = true
                setPhotos((list) => list.filter((x) => x.key !== p.key))
              }}
            >
              <CmIcon name="close" size={14} />
            </button>
          </li>
        ))}
        {!full && (
          <li className="cm-result-picked-add">
            <button ref={picker} type="button" disabled={disabled} aria-describedby="cm-result-photos-hint" onClick={() => input.current.click()}>
              <span aria-hidden="true">+</span>
              사진 넣기
            </button>
          </li>
        )}
      </ul>
      <input
        ref={input}
        type="file"
        accept={PHOTO_TYPES.join(',')}
        multiple
        hidden
        onChange={(e) => {
          const files = [...e.target.files]
          e.target.value = '' // 같은 파일을 다시 골라도 알 수 있게
          take(files)
        }}
      />
      {photos.map((p, i) => p.status === 'failed' && (
        <p key={p.key} className="cm-report-error" role="alert">사진 {i + 1}: {p.message}</p>
      ))}
      <p id="cm-result-photos-hint" className="cm-result-photos-hint">
        PNG, JPG, GIF, WEBP · 한 장 5MB · 첫 사진이 크게 보여요. 사진에 키나 비밀번호가 보이지 않는지 확인해 주세요.
      </p>
    </div>
  )
}

/** 결과물 카드의 사진: 첫 장을 크게, 여러 장이면 장수를 보여요. 누르면 화면 가득 넘겨 봐요 */
export function ResultCover({ images, note }) {
  const [at, setAt] = useState(null) // 크게 보는 사진 번호
  const many = images.length > 1
  const alt = (i) => `${note} 사진 ${i + 1}`
  return (
    <>
      <button type="button" className="cm-result-cover" onClick={() => setAt(0)} aria-label={`${note} 사진 ${images.length}장 크게 보기`}>
        <img src={images[0].url} alt="" loading="lazy" />
        {many && <span className="cm-gallery-count">사진 {images.length}장</span>}
      </button>
      {at !== null && (
        <Viewer
          url={images[at].url}
          alt={alt(at)}
          count={many ? `${at + 1} / ${images.length}` : null}
          onGo={many ? (step) => setAt((n) => (n + step + images.length) % images.length) : null}
          onClose={() => setAt(null)}
        />
      )}
    </>
  )
}

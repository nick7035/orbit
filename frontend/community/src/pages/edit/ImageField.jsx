import { useEffect, useRef, useState } from 'react'
import CmIcon from '../../components/CmIcon.jsx'
import { uploadImage } from '../../client.js'
import { PHOTO_TYPES as TYPES, photoProblem, thumbOf } from '../../lib/photos.js'
import { idOf, Notes } from './Field.jsx'
import { COUNT_MAX } from './form.js'

let nextKey = 1

/**
 * 사진 올리기. 고르면 바로 올리고, 미리보기는 브라우저가 가진 파일로 그려요
 * (글에 붙기 전 사진은 서버 주소로 열리지 않아요).
 *   images: [{ key, token|null, url, name, file?, status:'uploading'|'done'|'failed', message? }]
 *   setImages 는 setState 처럼 함수를 받아요
 *   recipeSaved: 고치기 화면이면 true (안내 문구만 달라져요)
 */
export default function ImageField({ images, setImages, hidden, recipeSaved }) {
  const picker = useRef(null)
  const urls = useRef(new Set())
  const [over, setOver] = useState(false) // 끌어다 놓는 중
  // 지운 사진. 올리기·고치기를 누르기 전까지는 되살릴 수 있어요 (서버는 저장할 때 빠진 사진만 지워요)
  //   [{ image, at }]  at: 지울 때 있던 자리
  //   "올린 글로 되돌리기"로 이미 돌아온 사진은 빼요 (두 번 들어가지 않게)
  const [allRemoved, setRemoved] = useState([])
  const removed = allRemoved.filter(({ image }) => !images.some((x) => x.key === image.key))
  const [dragKey, setDragKey] = useState(null) // 순서를 바꾸려고 끌고 있는 사진
  const [dropAt, setDropAt] = useState(null) // 놓을 자리 (사진 번호)

  /** from 번째 사진을 to 번째 자리로 옮겨요 */
  const move = (from, to) => setImages((list) => {
    if (from === to || to < 0 || to >= list.length) return list
    const next = [...list]
    const [moved] = next.splice(from, 1)
    next.splice(to, 0, moved)
    return next
  })

  // 화면을 떠나면 미리보기 주소를 돌려줘요
  useEffect(() => {
    const made = urls.current
    return () => made.forEach((url) => URL.revokeObjectURL(url))
  }, [])

  const patch = (key, fields) => setImages((list) => list.map((i) => (i.key === key ? { ...i, ...fields } : i)))

  const send = async ({ key, file }) => {
    patch(key, { status: 'uploading', message: null })
    try {
      const [{ token }, thumb] = await Promise.all([uploadImage(file), thumbOf(file)])
      patch(key, { status: 'done', token, thumb })
    } catch (err) {
      patch(key, { status: 'failed', message: err.message })
    }
  }

  const take = (files) => {
    const room = COUNT_MAX.images - images.length
    const added = files.slice(0, room).map((file) => {
      const message = photoProblem(file)
      const url = URL.createObjectURL(file)
      urls.current.add(url)
      // 다시 올려도 소용없는 파일은 file 을 두지 않아서 "다시 올리기"가 안 보여요
      return { key: `new-${nextKey++}`, token: null, url, name: file.name, file: message ? null : file, status: message ? 'failed' : 'uploading', message }
    })
    setImages((list) => [...list, ...added])
    added.filter((i) => i.file).forEach(send)
  }

  const pick = (e) => {
    const files = [...e.target.files]
    e.target.value = '' // 같은 파일을 다시 골라도 알 수 있게
    take(files)
  }

  const full = images.length >= COUNT_MAX.images
  const drop = {
    onDragOver: (e) => {
      if (full || ![...e.dataTransfer.types].includes('Files')) return
      e.preventDefault()
      setOver(true)
    },
    onDragLeave: () => setOver(false),
    onDrop: (e) => {
      e.preventDefault()
      setOver(false)
      if (!full) take([...e.dataTransfer.files])
    },
  }

  return (
    <div className="cm-edit-field" role="group" aria-labelledby={`${idOf('images')}-label`}>
      <div className="cm-edit-label">
        <span id={`${idOf('images')}-label`}>사진</span>
        <span className="cm-edit-count">{images.length} / {COUNT_MAX.images}</span>
      </div>
      {hidden && images.length > 0 && <p className="cm-edit-hint">숨긴 동안에는 사진이 안 보여요.</p>}
      {images.length > 0 && (
        <>
        <p className="cm-edit-hint">첫 사진이 메인 사진이에요. 목록 카드와 링크 미리보기에 보여요. 사진을 끌거나 ‹ › 로 순서를 바꿔요.</p>
        <ul className="cm-edit-images">
          {images.map((image, i) => (
            <li
              key={image.key}
              className={[dragKey === image.key && 'is-dragging', dropAt === i && dragKey !== image.key && 'is-drop'].filter(Boolean).join(' ') || undefined}
              draggable
              onDragStart={(e) => {
                setDragKey(image.key)
                e.dataTransfer.effectAllowed = 'move'
                e.dataTransfer.setData('text/x-orbit-photo', image.key)
              }}
              onDragOver={(e) => {
                if (!dragKey) return
                e.preventDefault()
                e.dataTransfer.dropEffect = 'move'
                setDropAt(i)
              }}
              onDrop={(e) => {
                if (!dragKey) return
                e.preventDefault()
                move(images.findIndex((x) => x.key === dragKey), i)
                setDragKey(null)
                setDropAt(null)
              }}
              onDragEnd={() => { setDragKey(null); setDropAt(null) }}
            >
              <div className="cm-edit-image-frame">
                {image.url
                  ? <img src={image.url} alt={`사진 ${i + 1}`} draggable={false} />
                  : <span className="cm-edit-no-preview" role="img" aria-label={`사진 ${i + 1}, 미리보기 없음`}>미리보기 없음</span>}
                <span className="cm-edit-image-no" aria-hidden="true">{i + 1}</span>
                {i === 0 && <span className="cm-edit-image-main">메인 사진</span>}
              </div>
              <p className={image.status === 'failed' ? 'is-bad' : undefined} role={image.status === 'failed' ? 'alert' : undefined}>
                {image.status === 'uploading' ? '올리는 중…' : image.status === 'failed' ? image.message : ''}
              </p>
              <div className="cm-edit-image-actions">
                {image.status === 'failed' && image.file && (
                  <button type="button" className="btn btn-secondary btn-sm" onClick={() => send(image)}>다시 올리기</button>
                )}
                {images.length > 1 && (
                  <span className="cm-edit-image-move">
                    <button type="button" className="btn btn-secondary btn-sm" aria-label={`사진 ${i + 1} 앞으로`}
                      disabled={i === 0} onClick={() => move(i, i - 1)}>
                      <CmIcon name="chevronLeft" size={14} />
                    </button>
                    <button type="button" className="btn btn-secondary btn-sm" aria-label={`사진 ${i + 1} 뒤로`}
                      disabled={i === images.length - 1} onClick={() => move(i, i + 1)}>
                      <CmIcon name="chevron" size={14} />
                    </button>
                  </span>
                )}
                <button
                  type="button"
                  className="btn btn-ghost btn-sm"
                  aria-label={`사진 ${i + 1} 삭제`}
                  onClick={() => {
                    setImages((list) => list.filter((x) => x.key !== image.key))
                    // 다 올라간 사진만 되살릴 수 있어요. 실패한 사진은 그냥 빼요
                    if (image.status === 'done') setRemoved((list) => [{ image, at: i }, ...list])
                    picker.current.focus()
                  }}
                >
                  삭제
                </button>
              </div>
              {i > 0 && (
                <button
                  type="button"
                  className="btn btn-secondary btn-sm cm-edit-image-tomain"
                  aria-label={`사진 ${i + 1} 메인 사진으로`}
                  onClick={() => move(i, 0)}
                >
                  메인 사진으로
                </button>
              )}
            </li>
          ))}
        </ul>
        </>
      )}
      {removed.length > 0 && (
        <div className="cm-edit-removed" role="group" aria-labelledby={`${idOf('images')}-removed`}>
          <p id={`${idOf('images')}-removed`}>
            지운 사진 {removed.length}장 · {recipeSaved ? '저장하기' : '설계도 올리기'}를 누르기 전까지 되살릴 수 있어요.
          </p>
          <ul>
            {removed.map(({ image, at }) => (
              <li key={image.key}>
                {image.url ? <img src={image.url} alt="" /> : <span className="cm-edit-no-preview">미리보기 없음</span>}
                <button
                  type="button"
                  className="btn btn-secondary btn-sm"
                  disabled={full}
                  title={full ? `사진은 ${COUNT_MAX.images}장까지예요` : undefined}
                  aria-label={`지운 사진 ${image.name ?? at + 1} 되살리기`}
                  onClick={() => {
                    setRemoved((list) => list.filter((x) => x.image.key !== image.key))
                    // 지울 때 있던 자리로 돌려놔요
                    setImages((list) => (list.some((x) => x.key === image.key) ? list : [...list.slice(0, at), image, ...list.slice(at)]))
                  }}
                >
                  되살리기
                </button>
              </li>
            ))}
          </ul>
        </div>
      )}
      <button
        ref={picker}
        id={idOf('images')}
        type="button"
        className={over ? 'cm-edit-drop is-over' : 'cm-edit-drop'}
        aria-disabled={full}
        aria-describedby={`${idOf('images')}-hint`}
        onClick={(e) => !full && e.currentTarget.nextElementSibling.click()}
        {...drop}
      >
        <strong>{full ? `사진은 ${COUNT_MAX.images}장까지예요` : '스크린샷을 끌어다 놓거나 눌러서 고르기'}</strong>
        <span id={`${idOf('images')}-hint`}>
          PNG, JPG, GIF, WEBP · 한 장 5MB · 첫 사진이 메인 사진이에요.
          <br />
          사진에 키나 비밀번호가 보이지 않는지 확인해 주세요.
        </span>
      </button>
      <input type="file" accept={TYPES.join(',')} multiple hidden onChange={pick} />
      <Notes field="images" />
    </div>
  )
}

import { useEffect, useRef, useState } from 'react'
import CmIcon from '../../components/CmIcon.jsx'

/**
 * 설계도 사진. 크기가 제각각이어도 같은 틀(16:10)에 한 장씩 크게 보여 주고,
 * 두 장 이상이면 아래에 작은 사진 줄을 둬요.
 * 큰 사진을 누르면 이 창 안에서 화면 가득 열려요. Esc · X 버튼 · 바깥 누르기로 닫아요
 */
export default function Gallery({ images, title }) {
  const [index, setIndex] = useState(0)
  const [zoomed, setZoomed] = useState(false)
  const at = Math.min(index, images.length - 1)
  const current = images[at]
  const many = images.length > 1
  const go = (step) => setIndex((at + step + images.length) % images.length)
  const alt = `${title} 사진 ${at + 1}`

  return (
    <div className="cm-gallery" role="group" aria-label="사진">
      <div className="cm-gallery-stage">
        <button type="button" className="cm-gallery-open" onClick={() => setZoomed(true)} aria-label={`${alt} 크게 보기`}>
          <img src={current.url} alt={alt} />
        </button>
        {many && <Arrows onGo={go} />}
        {many && <span className="cm-gallery-count" aria-live="polite">{at + 1} / {images.length}</span>}
      </div>
      {many && (
        <ul className="cm-gallery-thumbs">
          {images.map((img, i) => (
            <li key={img.token}>
              <button type="button" onClick={() => setIndex(i)} aria-label={`사진 ${i + 1} 보기`}
                aria-current={i === at ? 'true' : undefined}>
                <img src={img.url} alt="" loading="lazy" />
              </button>
            </li>
          ))}
        </ul>
      )}
      {zoomed && (
        <Viewer url={current.url} alt={alt} count={many ? `${at + 1} / ${images.length}` : null}
          onGo={many ? go : null} onClose={() => setZoomed(false)} />
      )}
    </div>
  )
}

function Arrows({ onGo }) {
  return (
    <>
      <button type="button" className="cm-gallery-nav is-prev" onClick={() => onGo(-1)} aria-label="이전 사진">
        <CmIcon name="chevronLeft" size={20} />
      </button>
      <button type="button" className="cm-gallery-nav is-next" onClick={() => onGo(1)} aria-label="다음 사진">
        <CmIcon name="chevron" size={20} />
      </button>
    </>
  )
}

/** 화면 가득 사진 보기. dialog 라서 Esc 로 닫히고, 열려 있는 동안 뒤 화면은 눌리지 않아요 */
export function Viewer({ url, alt, count, onGo, onClose }) {
  const ref = useRef(null)

  useEffect(() => {
    const el = ref.current
    if (!el.open) el.showModal()
    // 뒤 화면이 같이 스크롤되지 않게
    const before = document.documentElement.style.overflow
    document.documentElement.style.overflow = 'hidden'
    return () => { document.documentElement.style.overflow = before }
  }, [])

  return (
    <dialog
      ref={ref}
      className="cm-viewer"
      aria-label={alt}
      onClose={onClose}
      // 사진 밖(어두운 곳)을 누르면 닫아요
      onClick={(e) => { if (e.target === e.currentTarget) ref.current.close() }}
      onKeyDown={(e) => {
        if (!onGo) return
        if (e.key === 'ArrowLeft') { e.preventDefault(); onGo(-1) }
        if (e.key === 'ArrowRight') { e.preventDefault(); onGo(1) }
      }}
    >
      <img src={url} alt={alt} onClick={(e) => e.stopPropagation()} />
      <button type="button" className="cm-viewer-close" onClick={() => ref.current.close()} aria-label="닫기" autoFocus>
        <CmIcon name="close" size={22} />
      </button>
      {onGo && <Arrows onGo={onGo} />}
      {count && <span className="cm-gallery-count">{count}</span>}
    </dialog>
  )
}

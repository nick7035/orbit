import { useEffect, useRef } from 'react'
import { createPortal } from 'react-dom'
import ZoomImage from './ZoomImage.jsx'
import './image-viewer.css'

/**
 * 사진 크게 보기: 새 창 대신 지금 화면 위에 덮어서 보여요.
 * 왼쪽 위 "뒤로" 버튼(또는 Esc·바깥 누르기)으로 닫으면 보던 화면 그대로예요. 휠로 확대·축소하고, 확대하면 끌어서 옮겨요.
 * 대화 창처럼 좁은 곳 안에서 열어도 화면 전체를 덮도록 body 에 그려요.
 *   <ImageViewer url={blobUrl} name="시안.png" onClose={() => setViewing(null)} onDownload={...} />
 */
export function ImageViewer({ url, name, onClose, onDownload }) {
  const close = useRef(onClose)
  close.current = onClose
  useEffect(() => {
    // 창(Modal) 안에서 열었을 때 Esc 한 번에 뒤의 창까지 닫히지 않게 먼저 받아요
    const onKey = (e) => {
      if (e.key !== 'Escape') return
      e.stopImmediatePropagation()
      close.current()
    }
    window.addEventListener('keydown', onKey, true)
    const prev = document.body.style.overflow
    document.body.style.overflow = 'hidden' // 뒤 화면은 스크롤되지 않게
    return () => {
      window.removeEventListener('keydown', onKey, true)
      document.body.style.overflow = prev
    }
  }, [])
  return createPortal(
    <div className="img-viewer" role="dialog" aria-modal="true" aria-label={`${name} 크게 보기`}
      onClick={(e) => e.target === e.currentTarget && onClose()}>
      <div className="img-viewer-bar">
        <button type="button" className="img-viewer-back" onClick={onClose} autoFocus>← 뒤로</button>
        <span className="img-viewer-name" title={name}>{name}</span>
        {onDownload && <button type="button" className="img-viewer-btn" onClick={onDownload}>내려받기</button>}
      </div>
      {/* 사진 바깥(빈 곳)을 누르면 닫아요. 사진을 누르거나 끌어 옮긴 건 ZoomImage 가 막아요 */}
      <div className="img-viewer-stage" onClick={(e) => e.target.tagName !== 'BUTTON' && onClose()}>
        <ZoomImage src={url} alt={name} />
      </div>
    </div>,
    document.body,
  )
}

export default ImageViewer

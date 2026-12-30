import { useState } from 'react'
import { ImageViewer } from '../../../components/ImageViewer.jsx'

/** 문의에 붙은 사진들. 누르면 크게 보여요. onRemove 를 주면 빼기 버튼이 붙어요 (문의 쓰는 중) */
export default function InquiryPhotos({ urls, onRemove }) {
  const [viewing, setViewing] = useState(null)
  return (
    <>
      {urls.map((url, i) => (
        <span key={url} className="iq-photo">
          <button type="button" onClick={() => setViewing(url)} aria-label={`사진 ${i + 1} 크게 보기`}><img src={url} alt="" /></button>
          {onRemove && <button type="button" className="iq-photo-x" onClick={() => onRemove(url)} aria-label={`사진 ${i + 1} 빼기`}>×</button>}
        </span>
      ))}
      {viewing && <ImageViewer url={viewing} name="문의 사진" onClose={() => setViewing(null)} />}
    </>
  )
}

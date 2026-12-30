import { useState } from 'react'
import { joinUrl } from '../join/joinLink.js'
import CopyButton from '../../components/CopyButton.jsx'
import './team-pages.css'

/** 팀 가입 주소를 크게 보여 주고 복사해요 */
export default function TeamAddress({ slug }) {
  const [error, setError] = useState('')
  const url = joinUrl(slug)

  return (
    <div className="tp-address">
      <input readOnly value={url} onFocus={(e) => e.target.select()} aria-label="팀 주소" />
      <CopyButton
        key={url}
        text={url}
        onCopied={() => setError('')}
        onError={() => setError('복사하지 못했어요. 주소를 직접 선택해서 복사해 주세요')}
      />
      {error && <p className="bad small" role="alert">{error}</p>}
    </div>
  )
}

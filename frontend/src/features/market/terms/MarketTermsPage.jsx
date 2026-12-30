import { useState } from 'react'
import { put } from '../../../api.js'
import { TermsDoc } from './MarketTermsForm.jsx'
import { TERMS, TERMS_VERSION } from './marketTerms.js'
import useMarketTerms, { setMarketTerms } from './useMarketTerms.js'
import './terms.css'

/** 마켓 약관 보기 (/market/terms). 로그인 없이도 볼 수 있고, 동의한 사람은 선택 동의를 여기서 바꿔요 */
export default function MarketTermsPage() {
  const { user, status } = useMarketTerms()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  const toggle = async (e) => {
    const on = e.target.checked
    setBusy(true)
    setError('')
    try {
      setMarketTerms(user.id, await put('/api/market/terms/marketing', { on }))
    } catch (err) {
      setError(err.message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <main className="mterm-page">
      <h1>마켓 약관</h1>
      <p className="muted">
        시행일 {TERMS_VERSION}
        {status?.agreed && ` · ${new Date(status.agreedAt).toLocaleDateString('ko-KR')}에 동의했어요`}
      </p>
      {TERMS.filter((t) => t.doc).map((t) => (
        <section key={t.key}>
          <h2>{t.title}{!t.required && ' (선택)'}</h2>
          <TermsDoc doc={t.doc} />
        </section>
      ))}
      {status?.agreed && (
        <label className="check" style={{ marginTop: 20 }}>
          <input type="checkbox" checked={status.marketing} onChange={toggle} disabled={busy} />
          혜택·소식 받기에 동의합니다
        </label>
      )}
      {error && <p className="error-banner" role="alert">{error}</p>}
    </main>
  )
}

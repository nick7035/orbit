import { useState } from 'react'
import { post } from '../../../api.js'
import askLogout from '../../../components/askLogout.js'
import OrbitLogo from '../../../components/OrbitLogo.jsx'
import MarketTermsForm from './MarketTermsForm.jsx'
import useMarketTerms, { loadMarketTerms, setMarketTerms } from './useMarketTerms.js'

/**
 * 로그인했는데 마켓 약관에 아직 동의하지 않은 계정은 마켓 화면 대신 약관 동의서를 봐요 (주소는 그대로라 동의하면 보던 화면이 열려요).
 * 한 번 동의한 계정과 로그인하지 않은 사람은 그냥 지나가요. 서버도 동의 전에는 만들기·바꾸기를 막아요 (MarketTermsWebConfig).
 */
export default function MarketTermsGate({ onOrbit, children }) {
  const { user, status, error } = useMarketTerms()
  const [busy, setBusy] = useState(false)
  const [failed, setFailed] = useState('')

  // ready=false: 약관 표가 아직 없는 DB. 동의를 저장할 수 없어서 막지 않아요
  if (!user || (status && (status.agreed || !status.ready))) return children
  if (!status && !error) return <p className="muted" role="status" style={{ padding: 32 }}>불러오는 중…</p>

  const agree = async (terms) => {
    setBusy(true)
    setFailed('')
    try {
      setMarketTerms(user.id, await post('/api/market/terms/agree', terms))
    } catch (e) {
      setFailed(e.message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="auth-shell">
      <header className="auth-top">
        <span className="mw-brand"><OrbitLogo height={24} suffix="마켓" /></span>
      </header>
      <main className="auth-main">
        <section className="auth-card mterm-card">
          {status ? (
            <>
              <div className="auth-head">
                <h1>마켓 약관에 동의해 주세요</h1>
                <p>{user.name}님, Orbit 마켓은 처음이시네요. 한 번만 동의하면 다음부터는 바로 들어와요.</p>
              </div>
              <MarketTermsForm submitLabel="동의하기" busyLabel="저장하는 중…" busy={busy} error={failed} onSubmit={agree} />
            </>
          ) : (
            <>
              <p className="error-banner" role="alert">약관 동의 상태를 확인하지 못했어요. {error}</p>
              <button type="button" className="btn btn-primary auth-submit" onClick={() => loadMarketTerms(user.id)}>다시 시도</button>
            </>
          )}
          <p className="hint mterm-links">
            <button type="button" className="link-button" onClick={onOrbit}>Orbit으로 돌아가기</button>
            <button type="button" className="link-button" onClick={askLogout}>로그아웃</button>
          </p>
        </section>
      </main>
    </div>
  )
}

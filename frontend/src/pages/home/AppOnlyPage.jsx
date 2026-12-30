import { Link, useLocation, useNavigate, useSearchParams } from 'react-router-dom'
import { getLoginUser, useLoginUser } from '../../auth.js'
import askLogout from '../../components/askLogout.js'
import OrbitAppAsk, { launchOrbitApp } from '../../components/OpenOrbitApp.jsx'
import OrbitLogo from '../../components/OrbitLogo.jsx'
import ThemeToggle from '../../components/ThemeToggle.jsx'
import { safeNotice } from '../../format.js'
import { APP_HOME } from '../../paths.js'

/** 윈도우 브라우저에서 Orbit 화면 대신 보여 주는 안내 */
export default function AppOnlyPage() {
  const navigate = useNavigate()
  const { pathname, state } = useLocation()
  const [params] = useSearchParams()
  const user = useLoginUser()
  const kakao = params.get('kakao') // 카카오를 연결하고 돌아온 결과
  const elsewhere = pathname.toLowerCase().replace(/\/+$/, '') !== APP_HOME

  const signOut = async () => {
    await askLogout()
    if (!getLoginUser()) navigate('/login')
  }

  return (
    <div className="auth-shell">
      <header className="auth-top">
        <Link to="/" className="ws-brand-link" aria-label="Orbit 홈">
          <OrbitLogo variant="lockup" height={24} />
        </Link>
        <ThemeToggle />
      </header>

      <main className="auth-main">
        <section className="invite-card">
          {state?.joined && <p className="ok-banner" role="status">팀에 가입했어요</p>}
          {kakao === 'connected' && (
            <p className="ok-banner" role="status">카카오 계정을 연결했어요. 이제 카카오로 로그인해도 이 계정으로 들어와요.</p>
          )}
          {kakao === 'error' && (
            <p className="error-banner" role="alert">{safeNotice(params.get('reason'), '카카오 연결에 실패했어요.')}</p>
          )}
          <h1 className="invite-team">Orbit 은 앱에서 열려요</h1>
          <p className="muted">윈도우에서는 Orbit 데스크톱 앱으로 써요.</p>
          <div className="row center">
            <button type="button" className="btn btn-primary" onClick={launchOrbitApp}>앱으로 열기</button>
            <Link className="btn btn-secondary" to="/download" style={{ flex: 1, minHeight: 42 }}>앱 설치하기</Link>
          </div>
          {elsewhere && <p className="muted small">앱은 처음 화면부터 열려요. 보려던 화면은 앱에서 찾아 주세요.</p>}
          {user && (
            <p className="muted small">
              {user.email} · <button type="button" className="link-button" onClick={signOut}>로그아웃</button>
            </p>
          )}
        </section>
      </main>
      <OrbitAppAsk />
    </div>
  )
}

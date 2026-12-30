import { useEffect, useRef } from 'react'
import { useNavigate } from 'react-router-dom'
import { getLoginUser, saveLogin } from '../../auth.js'
import { APP_HOME, IN_DESKTOP } from '../../paths.js'

/**
 * 웹(마켓)에서 연 데스크톱 앱이 로그인을 이어받는 화면 (/login/app#code=…).
 * 한 번짜리 코드를 출입증으로 바꿔 저장하고 앱 첫 화면으로 가요. 코드가 지났거나 틀리면 평소처럼 로그인 화면이 떠요.
 * 앱 안에서만 동작하고, 이미 로그인돼 있으면 코드를 쓰지 않아요 (다른 사이트가 보낸 코드로 계정이 바뀌지 않게).
 */
export default function AppLoginPage() {
  const navigate = useNavigate()
  const done = useRef(false)

  useEffect(() => {
    if (done.current) return
    done.current = true
    const code = new URLSearchParams(window.location.hash.slice(1)).get('code')
    window.history.replaceState(null, '', window.location.pathname)
    const go = () => navigate(APP_HOME, { replace: true }) // 로그인 전이면 여기서 로그인 화면으로 가요
    if (!IN_DESKTOP || !code || getLoginUser()) return void go()
    // api() 는 401 이면 로그아웃시켜서 쓰지 않아요
    fetch('/api/auth/app-code/exchange', {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ code }),
    }).then((res) => res.json()).then(({ data }) => {
      if (data?.accessToken && !getLoginUser()) saveLogin(data)
    }).catch(() => {}).finally(go)
  }, [navigate])

  return (
    <div className="auth-shell">
      <main className="auth-main">
        <section className="auth-card"><p className="muted" role="status">마켓에서 쓰던 계정으로 로그인하는 중…</p></section>
      </main>
    </div>
  )
}

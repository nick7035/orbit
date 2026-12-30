import { useEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { saveLogin } from '../../auth.js'
import { APP_HOME, isOutsideApp, safeRedirect } from '../../paths.js'
import { clearKakaoLink, finishKakaoLink, kakaoResultPath, pendingKakaoLink } from './kakaoLink.js'
import AuthShell from './AuthShell.jsx'

const FAILED = '로그인을 마치지 못했어요. 다시 시도해 주세요.'

/**
 * 소셜 로그인에서 돌아오는 화면 (/login/oauth#redirect=...&provider=github|kakao).
 * 주소에는 출입증이 없어요. 서버가 심은 60초짜리 쿠키를 /api/auth/oauth/exchange 에서 출입증으로 바꿔요.
 * 실패해도 지금 로그인은 건드리지 않아요 (저장도 로그아웃도 안 해요).
 */
export default function OAuthCallbackPage() {
  const navigate = useNavigate()
  const [error, setError] = useState('')
  const [back, setBack] = useState('/login')
  const done = useRef(false)
  const [redirect] = useState(() => safeRedirect(new URLSearchParams(window.location.hash.slice(1)).get('redirect'))) // 아래에서 주소의 # 뒤를 지우기 전에 읽어 둬요

  useEffect(() => {
    if (done.current) return
    done.current = true
    const hash = new URLSearchParams(window.location.hash.slice(1))
    window.history.replaceState(null, '', window.location.pathname)
    const provider = hash.get('provider')
    if (redirect !== APP_HOME) setBack(`/login?redirect=${encodeURIComponent(redirect)}`)
    // 떠나기 전에 적어 둔 "로그인 상태 유지". 한 번 읽으면 지우고, 없으면 끈 것으로 봐요
    let remember = false
    try {
      remember = sessionStorage.getItem('orbit.oauthRemember') === '1'
      sessionStorage.removeItem('orbit.oauthRemember')
    } catch {
      // 저장이 막힌 브라우저
    }
    // api() 는 401 이면 로그아웃시키고 지금 출입증을 실어 보내서 쓰지 않아요
    const exchange = async () => {
      let res
      let body
      try {
        res = await fetch('/api/auth/oauth/exchange', {
          method: 'POST',
          credentials: 'same-origin',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ remember }),
        })
        body = await res.json()
      } catch {
        setError(FAILED)
        return
      }
      const data = body?.data
      if (!res.ok || body?.success === false || !data?.accessToken || !data?.expiresAt || !data?.user?.id) {
        setError(body?.error?.message || FAILED)
        return
      }
      saveLogin({ accessToken: data.accessToken, expiresAt: data.expiresAt, user: data.user }, { remember })
      // 처음 보는 카카오를 연결하려고 GitHub 으로 로그인한 경우. 카카오로 돌아왔으면 붙일 것이 없어요
      if (provider === 'github' && pendingKakaoLink()) {
        const to = kakaoResultPath(await finishKakaoLink(), redirect)
        if (isOutsideApp(to)) window.location.replace(to)
        else navigate(to, { replace: true })
        return
      }
      if (provider === 'kakao') clearKakaoLink()
      if (isOutsideApp(redirect)) window.location.replace(redirect)
      else navigate(redirect, { replace: true })
    }
    exchange()
  }, [navigate, redirect])

  return (
    <AuthShell redirect={redirect} top={false}>
        <section className="auth-card">
          {error ? (
            <>
              <p className="error-banner" role="alert">{error}</p>
              <Link className="btn btn-primary auth-submit" to={back}>로그인 화면으로</Link>
            </>
          ) : (
            <p className="muted" role="status">로그인하는 중…</p>
          )}
        </section>
    </AuthShell>
  )
}

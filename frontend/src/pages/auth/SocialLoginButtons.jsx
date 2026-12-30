import { useEffect, useRef, useState } from 'react'
import { api } from '../../api.js'
import { GitHubMark, KakaoBubble } from '../../components/SocialIcons.jsx'
import { APP_HOME } from '../../paths.js'

/**
 * GitHub · 카카오 로그인 버튼.
 * 누르면 서버에서 로그인 주소를 받아 그리로 이동해요. 로그인이 끝나면 /login/oauth 로 돌아와요.
 * 처음 들어온 사람은 자동으로 가입돼요 (GitHub 으로 들어오면 GitHub 계정 연결도 같이 돼요).
 * remember: "로그인 상태 유지". 다녀온 뒤에 쓰려고 sessionStorage 에 적어 둬요.
 * hideKakao: 카카오를 연결하려고 로그인하는 중이면 카카오 버튼은 숨겨요.
 */
export default function SocialLoginButtons({ redirect = APP_HOME, verb = '로그인', remember = false, hideKakao = false }) {
  const [busy, setBusy] = useState('')
  const [error, setError] = useState('')
  // 다시 그리기 전에 연달아 눌려도 한 번만 보내요
  const busyRef = useRef(false)

  useEffect(() => {
    // 뒤로 가기로 저장돼 있던 화면이 돌아오면 버튼이 잠긴 채라 풀어요
    const onShow = (e) => {
      if (!e.persisted) return
      busyRef.current = false
      setBusy('')
    }
    window.addEventListener('pageshow', onShow)
    return () => window.removeEventListener('pageshow', onShow)
  }, [])

  const go = async (provider) => {
    if (busyRef.current) return
    busyRef.current = true
    setBusy(provider)
    setError('')
    try {
      const { url } = await api(`/api/auth/oauth/${provider}/start`, {
        method: 'POST',
        body: JSON.stringify({ origin: window.location.origin, redirect }),
      })
      try {
        sessionStorage.setItem('orbit.oauthRemember', remember ? '1' : '0')
      } catch {
        // 저장이 막힌 브라우저에서는 보통 로그인(24시간)이 돼요
      }
      window.location.assign(url)
    } catch (e) {
      setError(e.message)
      busyRef.current = false
      setBusy('')
    }
  }

  return (
    <div className="social-login">
      <div className="auth-divider">또는</div>
      <button type="button" className="social-btn social-github" onClick={() => go('github')} disabled={!!busy}>
        <GitHubMark size={18} />
        <span>{busy === 'github' ? 'GitHub 으로 이동하는 중…' : `GitHub 으로 ${verb}`}</span>
      </button>
      {!hideKakao && (
        <button type="button" className="social-btn social-kakao" onClick={() => go('kakao')} disabled={!!busy}>
          <KakaoBubble size={18} />
          <span>{busy === 'kakao' ? '카카오로 이동하는 중…' : verb === '로그인' ? '카카오 로그인' : `카카오로 ${verb}`}</span>
        </button>
      )}
      {error && <p className="error-banner" role="alert">{error}</p>}
    </div>
  )
}

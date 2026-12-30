import { useEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { getLoginUser, saveLogin } from '../../auth.js'
import { APP_HOME, isMobilePath, isOutsideApp, safeRedirect } from '../../paths.js'
import { KakaoBubble } from '../../components/SocialIcons.jsx'
import {
  clearKakaoLink, dropPendingKakao, finishKakaoLink, kakaoResultPath, startKakaoLink,
} from './kakaoLink.js'
import AuthShell from './AuthShell.jsx'

const FAILED = '카카오 로그인을 마치지 못했어요. 다시 시도해 주세요.'

/** 로그인 전에 부르는 요청. api() 는 남아 있는 출입증을 실어 보내서 쓰지 않아요 */
async function request(path, options) {
  let res
  let body
  try {
    res = await fetch(path, { credentials: 'same-origin', ...options })
    body = await res.json()
  } catch {
    throw new Error(FAILED)
  }
  if (!res.ok || body?.success === false || !body?.data) throw new Error(body?.error?.message || FAILED)
  return body.data
}

/**
 * 처음 보는 카카오로 로그인했을 때 (/login/kakao#redirect=...).
 * 바로 가입시키지 않고 "Orbit 계정이 있어요 / 처음이에요" 를 물어요.
 */
export default function KakaoChoicePage() {
  const navigate = useNavigate()
  const [me] = useState(getLoginUser) // 들어올 때 이미 로그인한 상태였는지
  const [redirect, setRedirect] = useState(APP_HOME)
  const [info, setInfo] = useState(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const busyRef = useRef(false)
  const rememberRef = useRef(false)
  const done = useRef(false)

  useEffect(() => {
    if (done.current) return
    done.current = true
    const hash = new URLSearchParams(window.location.hash.slice(1))
    window.history.replaceState(null, '', window.location.pathname)
    setRedirect(safeRedirect(hash.get('redirect')))
    try {
      rememberRef.current = sessionStorage.getItem('orbit.oauthRemember') === '1'
      sessionStorage.removeItem('orbit.oauthRemember')
    } catch {
      // 저장이 막힌 브라우저
    }
    request('/api/auth/oauth/kakao/pending')
      .then(setInfo)
      .catch((e) => setError(e.message))
  }, [])

  const loginPath = redirect === APP_HOME ? '/login' : `/login?redirect=${encodeURIComponent(redirect)}${isMobilePath(redirect) && !rememberRef.current ? '&remember=0' : ''}`

  const haveAccount = () => {
    startKakaoLink(info.nickname)
    navigate(loginPath, { replace: true })
  }

  const signup = async () => {
    if (busyRef.current) return
    busyRef.current = true
    setBusy(true)
    const remember = rememberRef.current
    try {
      const data = await request('/api/auth/oauth/kakao/pending/signup', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ remember }),
      })
      clearKakaoLink()
      saveLogin(data, { remember })
      if (isOutsideApp(redirect)) window.location.replace(redirect)
      else navigate(redirect, { replace: true })
    } catch (e) {
      // 서버가 쿠키를 지워서 다시 누를 수 없어요. 카카오 로그인부터 다시 해요
      setError(e.message)
    }
  }

  const link = async () => {
    if (busyRef.current) return
    busyRef.current = true
    setBusy(true)
    const to = kakaoResultPath(await finishKakaoLink(), redirect)
    if (isOutsideApp(to)) window.location.replace(to)
    else navigate(to, { replace: true })
  }

  const cancel = () => {
    dropPendingKakao()
    // 로그인 전이면 돌아갈 주소를 지켜서 로그인 화면으로, 팀 가입 QR·휴대폰 화면에서 왔으면 그 화면으로 돌아가요
    if (me && isMobilePath(redirect)) window.location.replace(redirect)
    else if (me) navigate(redirect === '/join/qr' ? redirect : APP_HOME, { replace: true })
    else navigate(loginPath, { replace: true })
  }

  return (
    <AuthShell redirect={redirect} top={false}>
        <section className="auth-card">
          {error ? (
            <>
              <p className="error-banner" role="alert">{error}</p>
              <Link className="btn btn-primary auth-submit" to={loginPath}>로그인 화면으로</Link>
            </>
          ) : !info ? (
            <p className="muted" role="status">불러오는 중…</p>
          ) : (
            <>
              <div className="row">
                {info.avatarUrl ? (
                  <img src={info.avatarUrl} alt="" width="48" height="48" referrerPolicy="no-referrer"
                    style={{ borderRadius: '50%' }} />
                ) : <KakaoBubble size={32} />}
                <b>{info.nickname}</b>
              </div>
              {me ? (
                <>
                  <div className="auth-head">
                    <h1>카카오 계정을 연결할까요?</h1>
                    <p>지금 로그인한 계정 ‘{me.name}’에 이 카카오를 연결할까요?</p>
                  </div>
                  <button type="button" className="btn btn-primary auth-submit" onClick={link} disabled={busy}>
                    {busy ? '연결하는 중…' : '연결하기'}
                  </button>
                </>
              ) : (
                <>
                  <div className="auth-head">
                    <h1>처음 보는 카카오 계정이에요</h1>
                    <p>이미 Orbit 계정이 있다면 로그인해서 이 카카오를 연결하세요. 다음부터는 카카오로 바로 들어와요.</p>
                  </div>
                  <button type="button" className="btn btn-primary auth-submit" onClick={haveAccount} disabled={busy}>
                    Orbit 계정이 있어요 · 로그인해서 연결
                  </button>
                  <button type="button" className="btn btn-ghost auth-submit" onClick={signup} disabled={busy}>
                    {busy ? '만드는 중…' : '처음이에요 · 새 계정 만들기'}
                  </button>
                </>
              )}
              <p className="hint">
                <button type="button" className="link-button" onClick={cancel} disabled={busy}>취소</button>
              </p>
            </>
          )}
        </section>
    </AuthShell>
  )
}

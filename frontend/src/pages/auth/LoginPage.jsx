import { useEffect, useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { api } from '../../api.js'
import { getSavedEmail, saveLogin, setSavedEmail, useLoginUser } from '../../auth.js'
import { safeNotice } from '../../format.js'
import AlreadyLoggedIn from './AlreadyLoggedIn.jsx'
import AuthShell from './AuthShell.jsx'
import SocialLoginButtons from './SocialLoginButtons.jsx'
import {
  clearKakaoLink, dropPendingKakao, finishKakaoLink, kakaoResultPath, pendingKakaoLink, readKakaoLink,
} from './kakaoLink.js'
import { APP_HOME, isMobilePath, isOutsideApp, safeRedirect } from '../../paths.js'

/**
 * 로그인 (/login): 이메일 또는 GitHub · 카카오
 * ?redirect=/join/abc 로 들어오면 로그인 후 그 주소로 돌아가요.
 */
export default function LoginPage() {
  const navigate = useNavigate()
  const [params] = useSearchParams()
  const user = useLoginUser()
  const [savedEmail] = useState(getSavedEmail) // 화면을 열 때 한 번만 읽어요
  const [form, setForm] = useState({ email: savedEmail, password: '' })
  const [remember, setRemember] = useState(() => isMobilePath(params.get('redirect')) && params.get('remember') !== '0')
  const [saveEmail, setSaveEmail] = useState(savedEmail !== '')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [kakaoLink, setKakaoLink] = useState(readKakaoLink) // 로그인하면 붙일 카카오

  const redirect = safeRedirect(params.get('redirect'))
  const justSignedUp = params.get('signedUp') === '1'
  const oauthError = params.get('oauthError') && safeNotice(params.get('oauthError'), '소셜 로그인에 실패했어요. 다시 시도해 주세요.')
  const justReset = params.get('reset') === '1'
  const expired = params.get('expired') === '1'
  const justLeft = params.get('left') === '1'

  const change = (key) => (e) => {
    setForm({ ...form, [key]: e.target.value })
    setError('')
  }

  // 로그인하지 않고도 이미 로그인 상태면 곧바로 넘어가니, 남은 카카오 연결 표시는 지워요
  useEffect(() => {
    if (user && !busy) clearKakaoLink()
  }, [user, busy])

  const cancelKakaoLink = () => {
    dropPendingKakao()
    setKakaoLink(null)
  }

  // 이미 로그인했으면 로그인 화면 없이 바로 앱으로 (디스코드처럼)
  if (user && !busy) return <AlreadyLoggedIn redirect={redirect} />

  const submit = async (e) => {
    e.preventDefault()
    if (!form.email.trim() || !form.password) {
      setError('이메일과 비밀번호를 입력해 주세요')
      return
    }
    setBusy(true)
    try {
      const data = await api('/api/auth/login', { method: 'POST', body: JSON.stringify({ ...form, remember }) })
      setSavedEmail(saveEmail ? form.email.trim() : null)
      saveLogin(data, { remember })
      if (pendingKakaoLink()) {
        // busy 를 풀지 않아야 "이미 로그인" 이동이 결과 화면을 덮지 않아요
        const to = kakaoResultPath(await finishKakaoLink(), redirect)
        if (isOutsideApp(to)) window.location.replace(to)
        else navigate(to, { replace: true })
        return
      }
      if (isOutsideApp(redirect)) window.location.replace(redirect)
      else navigate(redirect, { replace: true })
      setBusy(false)
    } catch (err) {
      setError(err.message)
      setForm((f) => ({ ...f, password: '' }))
      setBusy(false)
    }
  }

  return (
    <AuthShell redirect={redirect}>
        <section className="auth-card">
          <nav className="auth-tabs" aria-label="인증 방식">
            <span className="auth-tab is-on" aria-current="page">로그인</span>
            <Link
              className="auth-tab"
              to={redirect !== APP_HOME ? `/signup?redirect=${encodeURIComponent(redirect)}${isMobilePath(redirect) && !remember ? '&remember=0' : ''}` : '/signup'}
            >
              회원가입
            </Link>
          </nav>

          <div className="auth-head">
            <h1>다시 만나서 반가워요</h1>
            <p>
              {redirect !== APP_HOME
                ? '로그인하면 보던 화면으로 바로 돌아가요.'
                : '팀 대화, 자료, 할 일 보드를 한 곳에서 이어가세요.'}
            </p>
          </div>

          {oauthError && <p className="error-banner" role="alert">{oauthError}</p>}
          {kakaoLink && (
            <p className="info-banner" role="status">
              로그인하면 카카오 계정 ‘{kakaoLink.nickname}’이 이 계정에 연결돼요.{' '}
              <button type="button" className="link-button" onClick={cancelKakaoLink} disabled={busy}>연결 취소</button>
            </p>
          )}

          {justReset && <p className="ok-banner" role="status">비밀번호를 바꿨어요. 새 비밀번호로 로그인해 주세요.</p>}
          {justLeft && <p className="ok-banner" role="status">탈퇴가 끝났어요. 그동안 Orbit 을 써 주셔서 고마워요.</p>}
          {expired && !justReset && <p className="hint" role="status">로그인 시간이 지났어요. 다시 로그인해 주세요.</p>}

          {justSignedUp && (
            <p className="ok-banner" role="status">가입이 완료됐어요. 방금 만든 계정으로 로그인해 주세요.</p>
          )}

          <form className="form" onSubmit={submit} noValidate>
            <label htmlFor="login-email">이메일</label>
            <input
              id="login-email"
              type="email"
              autoComplete="email"
              autoFocus={!savedEmail}
              value={form.email}
              onChange={change('email')}
              placeholder="name@example.com"
            />

            <label htmlFor="login-password">비밀번호</label>
            <input
              id="login-password"
              type="password"
              autoComplete="current-password"
              autoFocus={!!savedEmail}
              value={form.password}
              onChange={change('password')}
              placeholder="비밀번호를 입력하세요"
            />
            <label className="check">
              <input type="checkbox" checked={remember} onChange={(e) => setRemember(e.target.checked)} />
              로그인 상태 유지
            </label>
            <label className="check">
              <input type="checkbox" checked={saveEmail} onChange={(e) => setSaveEmail(e.target.checked)} />
              아이디 저장
            </label>
            <p className="hint">
              <Link to={redirect !== APP_HOME ? `/password-reset?redirect=${encodeURIComponent(redirect)}` : '/password-reset'}>
                비밀번호를 잊으셨나요?
              </Link>
            </p>

            {error && <p className="error-banner" role="alert">{error}</p>}
            <button type="submit" className="btn btn-primary auth-submit" disabled={busy}>
              {busy ? '로그인하는 중…' : '로그인'}
            </button>
          </form>

          <SocialLoginButtons redirect={redirect} remember={remember} hideKakao={!!kakaoLink} />
        </section>
    </AuthShell>
  )
}

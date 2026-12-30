import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import useCountdown from './useCountdown.js'
import { api } from '../../api.js'
import { getLoginUser, logout } from '../../auth.js'
import { UnlinkSocial } from '../user/PasswordCard.jsx'
import AuthShell from './AuthShell.jsx'
import { APP_HOME, safeRedirect } from '../../paths.js'

const EMPTY = { code: '', newPassword: '', confirm: '' }

/**
 * 비밀번호 찾기 (/password-reset, 로그인 없이).
 * 이메일로 코드를 받아 새 비밀번호를 정해요. 가입하지 않은 이메일이어도 같은 안내가 나와요.
 */
export default function PasswordResetPage() {
  const navigate = useNavigate()
  const [params] = useSearchParams()
  const [enabled, setEnabled] = useState(null) // null: 확인 중, true, false, 'error'
  const [email, setEmail] = useState('')
  const [form, setForm] = useState(EMPTY)
  const [fieldErrors, setFieldErrors] = useState({})
  const [codeNote, setCodeNote] = useState(null) // { ok, text }
  const [error, setError] = useState('')
  const [sending, setSending] = useState(false)
  const [busy, setBusy] = useState(false)
  const [unlinkSocial, setUnlinkSocial] = useState(false)
  const [wait, setWait] = useCountdown()
  const emailRef = useRef('') // 코드를 보내는 동안 이메일을 바꾸면 그 응답은 버려요

  const redirect = safeRedirect(params.get('redirect'))
  const loginPath = redirect !== APP_HOME ? `/login?redirect=${encodeURIComponent(redirect)}` : '/login'

  const check = useCallback(() => {
    setEnabled(null)
    api('/api/auth/email-verification')
      .then((data) => setEnabled(!!data?.enabled))
      .catch(() => setEnabled('error'))
  }, [])

  useEffect(() => {
    check()
  }, [check])

  const changeEmail = (e) => {
    setEmail(e.target.value)
    emailRef.current = e.target.value.trim()
    setForm((f) => ({ ...f, code: '' }))
    setFieldErrors({})
    setCodeNote(null)
    setError('')
    setWait(0)
  }

  const change = (key) => (e) => {
    setForm({ ...form, [key]: e.target.value })
    setFieldErrors((errors) => ({ ...errors, [key]: undefined }))
    setError('')
    if (key === 'code') setCodeNote(null)
  }

  const sendCode = async () => {
    const target = email.trim()
    if (!target || sending || wait > 0) return
    emailRef.current = target
    setSending(true)
    setCodeNote(null)
    setError('')
    try {
      await api('/api/auth/password-reset/code', { method: 'POST', body: JSON.stringify({ email: target }) })
      if (emailRef.current !== target) return
      setWait(60)
      setCodeNote({ ok: true, text: '가입된 이메일이면 인증 코드를 보냈어요. 메일함(스팸함도)을 확인해 주세요' })
    } catch (err) {
      if (emailRef.current !== target) return
      const emailError = err.fields?.find((f) => f.field === 'email')
      if (emailError) setFieldErrors((errors) => ({ ...errors, email: emailError.reason }))
      else setCodeNote({ ok: false, text: err.message })
    } finally {
      setSending(false)
    }
  }

  const mismatch = form.confirm !== '' && form.newPassword !== form.confirm

  const submit = async (e) => {
    e.preventDefault()
    if (form.newPassword !== form.confirm) {
      setError('새 비밀번호 확인이 맞지 않아요')
      return
    }
    setBusy(true)
    setError('')
    setFieldErrors({})
    try {
      const target = email.trim()
      await api('/api/auth/password-reset', {
        method: 'POST',
        body: JSON.stringify({ email: target, code: form.code, newPassword: form.newPassword, unlinkSocial }),
      })
      // 지금 로그인한 계정을 재설정했으면 그 로그인은 끝났어요. 저장 못 한 문서 글은 다시 로그인해 이어 쓰게 남겨요
      if (getLoginUser()?.email?.toLowerCase() === target.toLowerCase()) logout({ expired: true })
      navigate(`${loginPath}${redirect !== APP_HOME ? '&' : '?'}reset=1`, { replace: true })
    } catch (err) {
      // 입력한 코드는 그대로 둬요 (비밀번호만 고쳐 다시 보낼 수 있게)
      const byField = Object.fromEntries((err.fields || []).map((f) => [f.field, f.reason]))
      setFieldErrors(byField)
      if (err.code?.startsWith('EMAIL_CODE_')) setCodeNote({ ok: false, text: err.message })
      else if (!err.fields?.length) setError(err.message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <AuthShell redirect={redirect} home="/">
        <section className="auth-card">
          <div className="auth-head">
            <h1>비밀번호 찾기</h1>
            <p>가입한 이메일로 코드를 받아 새 비밀번호를 정해요.</p>
          </div>

          {enabled === null && <p className="muted" role="status">확인하는 중…</p>}
          {enabled === false && (
            <p className="error-banner" role="alert">지금은 비밀번호 찾기를 쓸 수 없어요. 팀 관리자에게 문의해 주세요.</p>
          )}
          {enabled === 'error' && (
            <>
              <p className="error-banner" role="alert">서버에 연결하지 못했어요.</p>
              <button type="button" className="btn btn-secondary" onClick={check}>다시 시도</button>
            </>
          )}

          {enabled === true && (
            <form className="form" onSubmit={submit} noValidate>
              <label htmlFor="reset-email">이메일</label>
              <div className="row">
                <input id="reset-email" type="email" className="grow" autoComplete="email" autoFocus
                  value={email} onChange={changeEmail} placeholder="name@example.com" />
                <button type="button" className="btn btn-secondary" onClick={sendCode}
                  disabled={sending || wait > 0 || !email.trim()}>
                  {sending ? '보내는 중…' : wait > 0 ? `${wait}초 뒤 다시` : '인증 코드 받기'}
                </button>
              </div>
              {fieldErrors.email && <p className="hint bad">{fieldErrors.email}</p>}

              <label htmlFor="reset-code">인증 코드</label>
              <input id="reset-code" inputMode="numeric" autoComplete="one-time-code" maxLength={20}
                value={form.code} onChange={change('code')} placeholder="메일로 받은 6자리" />
              {fieldErrors.code && <p className="hint bad">{fieldErrors.code}</p>}
              {codeNote && <p className={`hint ${codeNote.ok ? 'good' : 'bad'}`} role="status">{codeNote.text}</p>}

              <label htmlFor="reset-password">새 비밀번호</label>
              <input id="reset-password" type="password" autoComplete="new-password"
                value={form.newPassword} onChange={change('newPassword')} placeholder="8~72자로 입력해 주세요" />
              {fieldErrors.newPassword && <p className="hint bad">{fieldErrors.newPassword}</p>}

              <label htmlFor="reset-confirm">새 비밀번호 확인</label>
              <input id="reset-confirm" type="password" autoComplete="new-password"
                value={form.confirm} onChange={change('confirm')} />
              {mismatch && <p className="hint bad">새 비밀번호와 똑같이 입력해 주세요</p>}

              <UnlinkSocial checked={unlinkSocial} onChange={setUnlinkSocial} disabled={busy} />

              {error && <p className="error-banner" role="alert">{error}</p>}
              <button type="submit" className="btn btn-primary auth-submit"
                disabled={busy || !email.trim() || !form.code.trim() || !form.newPassword || !form.confirm}>
                {busy ? '바꾸는 중…' : '비밀번호 바꾸기'}
              </button>
            </form>
          )}

          <p className="hint">
            <Link to={loginPath}>로그인 화면으로</Link>
          </p>
        </section>
    </AuthShell>
  )
}

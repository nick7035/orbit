import { useEffect, useRef, useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import AlreadyLoggedIn from './AlreadyLoggedIn.jsx'
import SocialLoginButtons from './SocialLoginButtons.jsx'
import useCountdown from './useCountdown.js'
import { api } from '../../api.js'
import { saveLogin, useLoginUser } from '../../auth.js'
import AuthShell from './AuthShell.jsx'
import MarketTermsForm from '../../features/market/terms/MarketTermsForm.jsx'
import { APP_HOME, isMarketPath, isMobilePath, safeRedirect } from '../../paths.js'

const EMPTY = { email: '', password: '', name: '' }

/** 보내기 전에 서버와 같은 규칙으로 먼저 확인해요 (SignupRequest.java). 비밀번호 확인(again)은 여기서만 보고 서버에 보내지 않아요 */
function checkForm(form, again, code, verify) {
  const errors = {}
  if (!form.email.trim()) errors.email = '이메일을 입력해 주세요'
  else if (!/^[^\s@]+@[^\s@]+$/.test(form.email.trim())) errors.email = '이메일 형식이 아니에요'
  if (verify && !code.trim()) errors.code = '메일로 받은 인증 코드를 입력해 주세요'
  if (!form.name.trim()) errors.name = '이름을 입력해 주세요'
  else if (form.name.length > 100) errors.name = '이름은 100자까지 쓸 수 있어요'
  if (form.password.length < 8 || form.password.length > 72) errors.password = '비밀번호는 8~72자로 입력해 주세요'
  else if (new TextEncoder().encode(form.password).length > 72) errors.password = '비밀번호가 너무 길어요 (한글은 24자까지)'
  if (!again) errors.again = '비밀번호를 한 번 더 입력해 주세요'
  else if (again !== form.password) errors.again = '비밀번호가 서로 달라요'
  return errors
}

/**
 * 회원가입 (/signup) — POST /api/users/signup.
 * 이메일 인증이 켜져 있으면 "중복 확인" 대신 인증 코드를 받아 같이 보내요.
 * 마켓에서 왔으면(redirect 가 마켓 주소) [다음] → 마켓 약관 동의서 → [가입하기] 두 단계예요. 계정은 동의한 뒤에 만들어요.
 */
export default function SignupPage() {
  const navigate = useNavigate()
  const user = useLoginUser()
  const [params] = useSearchParams()
  const [form, setForm] = useState(EMPTY)
  const [again, setAgain] = useState('') // 비밀번호 확인
  const [fieldErrors, setFieldErrors] = useState({})
  const [emailCheck, setEmailCheck] = useState(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [verify, setVerify] = useState(null) // null: 확인 중, true: 인증 코드 필요, false: 중복 확인만
  const [code, setCode] = useState('')
  const [codeNote, setCodeNote] = useState(null) // { ok, text }
  const [sending, setSending] = useState(false)
  const [wait, setWait] = useCountdown()
  const emailRef = useRef('') // 코드를 보내는 동안 이메일을 바꾸면 그 응답은 버려요

  useEffect(() => {
    api('/api/auth/email-verification')
      .then((data) => setVerify(!!data?.enabled))
      .catch(() => setVerify(false))
  }, [])

  const redirect = safeRedirect(params.get('redirect'))
  const market = isMarketPath(redirect)
  const [step, setStep] = useState('form') // 마켓 가입: 'form' → 'terms'
  const remember = isMobilePath(redirect) && params.get('remember') !== '0'
  const rememberOff = isMobilePath(redirect) && !remember

  const change = (key) => (e) => {
    setForm({ ...form, [key]: e.target.value })
    // 비밀번호를 고치면 확인 칸의 오류도 지워요 (지금 같은지는 칸 아래에 바로 나와요)
    setFieldErrors({ ...fieldErrors, [key]: undefined, ...(key === 'password' ? { again: undefined } : {}) })
    setError('')
    if (key === 'email') {
      emailRef.current = e.target.value.trim()
      setEmailCheck(null)
      setCode('')
      setCodeNote(null)
      setWait(0)
    }
  }

  const sendCode = async () => {
    const email = form.email.trim()
    if (!email || sending || wait > 0) return
    emailRef.current = email
    setSending(true)
    setCodeNote(null)
    setError('')
    try {
      await api('/api/auth/email-code', { method: 'POST', body: JSON.stringify({ email }) })
      if (emailRef.current !== email) return
      setEmailCheck(null)
      setWait(60)
      setCodeNote({ ok: true, text: '코드를 보냈어요. 메일함(스팸함도)을 확인해 주세요' })
    } catch (err) {
      if (emailRef.current !== email) return
      const emailError = err.fields?.find((f) => f.field === 'email')
      if (err.code === 'EMAIL_DUPLICATED') setEmailCheck({ ok: false, text: err.message })
      else if (emailError) setFieldErrors((errors) => ({ ...errors, email: emailError.reason }))
      else setCodeNote({ ok: false, text: err.message })
    } finally {
      setSending(false)
    }
  }

  const checkEmail = async () => {
    const email = form.email.trim()
    if (!email) return
    emailRef.current = email
    try {
      const data = await api(`/api/users/check-email?email=${encodeURIComponent(email)}`)
      if (emailRef.current !== email) return // 그 사이 이메일을 바꿨으면 버려요
      setEmailCheck(
        data.available
          ? { ok: true, text: '사용할 수 있는 이메일이에요' }
          : { ok: false, text: '이미 가입된 이메일이에요' },
      )
    } catch (e) {
      if (emailRef.current !== email) return
      setEmailCheck({ ok: false, text: e.fields?.[0]?.reason || e.message })
    }
  }

  /** 마켓 가입: 입력한 것을 확인하고 약관 동의서로 */
  const next = async () => {
    setError('')
    setBusy(true)
    try {
      const data = await api(`/api/users/check-email?email=${encodeURIComponent(form.email.trim())}`)
      if (data.available) setStep('terms')
      else setFieldErrors({ email: '이미 가입된 이메일이에요. 로그인해 주세요' })
    } catch (err) {
      if (err.fields?.length) setFieldErrors({ email: err.fields[0].reason })
      else setError(err.message)
    } finally {
      setBusy(false)
    }
  }

  /** 마켓 가입을 마치면 바로 로그인하고 동의를 저장한 뒤 마켓으로 가요 */
  const enterMarket = async (email, terms) => {
    try {
      const login = await api('/api/auth/login', { method: 'POST', body: JSON.stringify({ email, password: form.password }) })
      saveLogin(login)
    } catch {
      return false // 계정은 만들어졌으니 로그인 화면에서 이어가요
    }
    try {
      await api('/api/market/terms/agree', { method: 'POST', body: JSON.stringify(terms) })
    } catch {
      // 저장하지 못했으면 마켓에 들어갈 때 동의서가 다시 나와요
    }
    window.location.replace(redirect)
    return true
  }

  const submit = (e) => {
    e.preventDefault()
    setError('')
    const errors = checkForm(form, again, code, verify)
    setFieldErrors(errors)
    if (Object.keys(errors).length) return undefined
    return market ? next() : signup()
  }

  const signup = async (terms) => {
    setBusy(true)
    setError('')
    setFieldErrors({})
    try {
      // 이메일 앞뒤 공백은 지워서 보내요 (인증 코드도 다듬은 이메일로 받았어요)
      const body = { ...form, email: form.email.trim() }
      await api('/api/users/signup', { method: 'POST', body: JSON.stringify(verify ? { ...body, code: code.trim() } : body) })
      if (terms && (await enterMarket(body.email, terms))) return
      const next = new URLSearchParams({ signedUp: '1' })
      if (rememberOff) next.set('remember', '0')
      if (redirect !== APP_HOME) next.set('redirect', redirect)
      navigate(`/login?${next.toString()}`, { replace: true })
    } catch (err) {
      if (err.fields?.length || err.code?.startsWith('EMAIL_')) setStep('form') // 고칠 칸이 있는 화면으로
      const byField = {}
      for (const f of err.fields || []) byField[f.field] = f.reason
      setFieldErrors(byField)
      if (err.code?.startsWith('EMAIL_CODE_')) {
        setVerify(true) // 화면을 연 뒤에 인증이 켜졌을 수도 있어요
        setCodeNote({ ok: false, text: err.message })
      } else {
        setError(err.message)
      }
    } finally {
      setBusy(false)
    }
  }

  // 이미 로그인했으면 가입 화면 없이 바로 앱으로 (로그인 화면과 같아요).
  // 마켓 가입은 로그인한 다음 약관 동의를 저장해요. 그동안(busy)은 넘어가지 않아야 동의가 빠지지 않아요
  if (user && !busy) return <AlreadyLoggedIn redirect={redirect} />

  return (
    <AuthShell redirect={redirect} home="/">
        {step === 'terms' ? (
        <section className="auth-card mterm-card">
          <div className="auth-head">
            <h1>마켓 약관에 동의해 주세요</h1>
            <p>필수 약관에 동의하면 가입이 끝나고 바로 마켓으로 들어가요.</p>
          </div>
          <MarketTermsForm submitLabel="가입하기" busyLabel="가입하는 중…" busy={busy} error={error} onSubmit={signup}>
            <button type="button" className="btn btn-ghost auth-submit" onClick={() => setStep('form')} disabled={busy}>이전</button>
          </MarketTermsForm>
        </section>
        ) : (
        <section className="auth-card">
          <nav className="auth-tabs" aria-label="인증 방식">
            <Link
              className="auth-tab"
              to={redirect !== APP_HOME ? `/login?redirect=${encodeURIComponent(redirect)}${rememberOff ? '&remember=0' : ''}` : '/login'}
            >
              로그인
            </Link>
            <span className="auth-tab is-on" aria-current="page">회원가입</span>
          </nav>

          <div className="auth-head">
            <h1>{market ? 'Orbit 마켓 시작하기' : 'Orbit 시작하기'}</h1>
            <p>
              {market
                ? '오르빗 계정을 만들고 마켓 약관에 동의하면 바로 쓸 수 있어요.'
                : '계정을 만들면 바로 팀을 생성하거나 초대에 참여할 수 있어요.'}
            </p>
          </div>

          <form className="form" onSubmit={submit} noValidate>
            <label htmlFor="signup-email">이메일</label>
            <div className="row">
              <input
                id="signup-email"
                type="email"
                className="grow"
                autoComplete="email"
                autoFocus
                value={form.email}
                onChange={change('email')}
                onBlur={verify === false ? checkEmail : undefined}
                placeholder="name@example.com"
              />
              {verify === null ? (
                // 확인하는 동안 자리만 잡아 둬요 (화면이 덜 흔들리게)
                <button type="button" className="btn btn-secondary" disabled style={{ visibility: 'hidden' }}>
                  인증 코드 받기
                </button>
              ) : verify ? (
                <button
                  type="button"
                  className="btn btn-secondary"
                  onClick={sendCode}
                  disabled={sending || wait > 0 || !form.email.trim()}
                >
                  {sending ? '보내는 중…' : wait > 0 ? `${wait}초 뒤 다시` : '인증 코드 받기'}
                </button>
              ) : (
                <button type="button" className="btn btn-secondary" onClick={checkEmail}>
                  중복 확인
                </button>
              )}
            </div>
            {fieldErrors.email && <p className="hint bad">{fieldErrors.email}</p>}
            {!fieldErrors.email && emailCheck && (
              <p className={`hint ${emailCheck.ok ? 'good' : 'bad'}`}>{emailCheck.text}</p>
            )}

            {verify && (
              <>
                <label htmlFor="signup-code">인증 코드</label>
                <input
                  id="signup-code"
                  inputMode="numeric"
                  autoComplete="one-time-code"
                  maxLength={20}
                  value={code}
                  onChange={(e) => {
                    setCode(e.target.value)
                    setCodeNote(null)
                    setFieldErrors((errors) => ({ ...errors, code: undefined }))
                  }}
                  placeholder="메일로 받은 6자리"
                />
                {fieldErrors.code && <p className="hint bad">{fieldErrors.code}</p>}
                {codeNote && (
                  <p className={`hint ${codeNote.ok ? 'good' : 'bad'}`} role="status">{codeNote.text}</p>
                )}
              </>
            )}

            <label htmlFor="signup-name">이름</label>
            <input
              id="signup-name"
              autoComplete="name"
              value={form.name}
              onChange={change('name')}
              placeholder="팀원에게 표시될 이름"
            />
            {fieldErrors.name && <p className="hint bad">{fieldErrors.name}</p>}

            <label htmlFor="signup-password">비밀번호</label>
            <input
              id="signup-password"
              type="password"
              autoComplete="new-password"
              value={form.password}
              onChange={change('password')}
              placeholder="8~72자로 입력해 주세요"
            />
            {fieldErrors.password && <p className="hint bad">{fieldErrors.password}</p>}

            <label htmlFor="signup-password-again">비밀번호 확인</label>
            <input
              id="signup-password-again"
              type="password"
              autoComplete="new-password"
              value={again}
              onChange={(e) => {
                setAgain(e.target.value)
                setFieldErrors((errors) => ({ ...errors, again: undefined }))
              }}
              placeholder="비밀번호를 한 번 더 입력해 주세요"
            />
            {fieldErrors.again
              ? <p className="hint bad">{fieldErrors.again}</p>
              : again && (
                <p className={`hint ${again === form.password ? 'good' : 'bad'}`}>
                  {again === form.password ? '비밀번호가 같아요' : '비밀번호가 서로 달라요'}
                </p>
              )}

            {error && <p className="error-banner" role="alert">{error}</p>}
            <button type="submit" className="btn btn-primary auth-submit" disabled={busy}>
              {market ? (busy ? '확인하는 중…' : '다음') : busy ? '가입하는 중…' : '가입하기'}
            </button>
          </form>

          <SocialLoginButtons redirect={redirect} remember={remember} verb="시작하기" />
        </section>
        )}
    </AuthShell>
  )
}

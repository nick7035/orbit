import { useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../../api.js'
import { getLoginUser, saveLogin } from '../../auth.js'
import { changed as phonesChanged } from '../../phonePass.js'
import PasswordStrength from './PasswordStrength.jsx'

/** 메일을 받을 수 없는 대체 이메일 (서버의 UserService.isPlaceholderEmail 과 같은 규칙) */
const PLACEHOLDER_EMAIL = /@(users\.noreply\.github\.com|kakao\.orbit\.local)$/i

/** 소셜로만 가입한 회원: 바꿀 비밀번호가 없어요 */
export function NoPassword({ email, link = <Link className="button" to="/password-reset">비밀번호 찾기</Link> }) {
  if (PLACEHOLDER_EMAIL.test(email)) {
    return (
      <section className="card">
        <h2>비밀번호</h2>
        <p className="muted">소셜 로그인 계정이에요. 메일을 받을 수 있는 이메일이 없어 비밀번호 로그인은 만들 수 없어요.</p>
      </section>
    )
  }
  return (
    <section className="card">
      <h2>비밀번호</h2>
      <p className="muted">비밀번호가 아직 없어요. 비밀번호 찾기로 이메일 로그인을 만들 수 있어요.</p>
      {link}
    </section>
  )
}

/** 비밀번호를 바꿀 때 소셜 로그인 연결도 끊을지 (내 정보 · 비밀번호 찾기에서 같이 써요) */
export function UnlinkSocial({ checked, onChange, disabled }) {
  return (
    <div className="pw-unlink">
      <label className="check">
        <input type="checkbox" checked={checked} disabled={disabled} onChange={(e) => onChange(e.target.checked)} />
        연결된 카카오 · GitHub 로그인도 모두 끊기
      </label>
      <p className="muted small">모르는 사람이 내 계정에 로그인한 것 같을 때 골라요. GitHub 는 저장소 기능에도 쓰여서, 다시 쓰려면 새로 연결해야 해요.</p>
    </div>
  )
}

const EMPTY_PASSWORD = { currentPassword: '', newPassword: '', confirm: '' }

/**
 * 비밀번호 바꾸기 (두 단계).
 * 1) 현재 비밀번호를 서버에서 확인해요. 틀리면 새 비밀번호 칸으로 넘어가지 않아요.
 * 2) 맞으면 새 비밀번호(안전도 막대)와 확인 칸을 보여 줘요. 바꿀 때도 서버가 현재 비밀번호를 한 번 더 확인해요
 */
export function PasswordForm({ onUnlinked }) {
  const [form, setForm] = useState(EMPTY_PASSWORD)
  const [step, setStep] = useState('current') // 'current' | 'new'
  const [result, setResult] = useState(null)
  const [busy, setBusy] = useState(false)
  const [unlinkSocial, setUnlinkSocial] = useState(false)

  const change = (key) => (e) => {
    setForm({ ...form, [key]: e.target.value })
    setResult(null)
  }

  const restart = (message = null) => {
    setForm(EMPTY_PASSWORD)
    setStep('current')
    setUnlinkSocial(false)
    setResult(message)
  }

  const mismatch = form.confirm !== '' && form.newPassword !== form.confirm

  const checkCurrent = async (e) => {
    e.preventDefault()
    setBusy(true)
    setResult(null)
    try {
      await api('/api/users/me/password/check', {
        method: 'POST',
        body: JSON.stringify({ currentPassword: form.currentPassword }),
      })
      setStep('new')
    } catch (err) {
      setResult({ ok: false, text: err.fields?.[0]?.reason || err.message })
    } finally {
      setBusy(false)
    }
  }

  const submit = async (e) => {
    e.preventDefault()
    if (form.newPassword.length < 8 || form.newPassword.length > 72) {
      setResult({ ok: false, text: '새 비밀번호는 8~72자로 입력해 주세요' })
      return
    }
    if (form.newPassword !== form.confirm) {
      setResult({ ok: false, text: '새 비밀번호 확인이 맞지 않아요' })
      return
    }
    setBusy(true)
    try {
      const before = getLoginUser()
      const remember = before?.remember === true // 새 출입증도 지금 로그인과 같은 기간으로
      const data = await api('/api/users/me/password', {
        method: 'PATCH',
        body: JSON.stringify({ currentPassword: form.currentPassword, newPassword: form.newPassword, remember, unlinkSocial }),
      })
      // 답을 기다리는 사이 로그아웃했거나 다른 계정으로 로그인했으면, 옛 계정으로 되돌리지 않아요
      if (getLoginUser()?.token !== before?.token) return restart()
      saveLogin(data.token, { remember }) // 이 기기는 새 출입증으로 로그인을 이어 가요
      if (unlinkSocial) onUnlinked?.() // 아래 연결 카드도 새로 불러와요
      phonesChanged() // 다른 휴대폰의 등록이 풀렸어요
      restart({
        ok: true,
        text: [
          '비밀번호를 바꿨어요.',
          unlinkSocial && '연결된 카카오 · GitHub 도 끊었어요.',
          data.sessionsRevoked && '다른 기기에서는 다시 로그인해야 해요.',
        ].filter(Boolean).join(' '),
      })
    } catch (err) {
      if (err.code === 'WRONG_PASSWORD') {
        // 확인한 뒤 다른 곳에서 비밀번호가 바뀐 경우: 처음부터 다시
        restart({ ok: false, text: err.message })
      } else {
        setResult({ ok: false, text: err.fields?.[0]?.reason || err.message })
      }
    } finally {
      setBusy(false)
    }
  }

  if (step === 'current') {
    return (
      <section className="card">
        <h2>비밀번호 바꾸기</h2>
        <form className="form" onSubmit={checkCurrent} noValidate>
          <label htmlFor="pw-current">현재 비밀번호</label>
          <input id="pw-current" type="password" autoComplete="current-password"
            value={form.currentPassword} onChange={change('currentPassword')} />
          {result && <p className={`hint ${result.ok ? 'good' : 'bad'}`} role="status">{result.text}</p>}
          <button type="submit" disabled={busy || !form.currentPassword}>
            {busy ? '확인하는 중…' : '다음'}
          </button>
        </form>
      </section>
    )
  }

  return (
    <section className="card">
      <h2>비밀번호 바꾸기</h2>
      <form className="form" onSubmit={submit} noValidate>
        <div className="pw-checked">
          <span>✓ 현재 비밀번호를 확인했어요</span>
          <button type="button" className="secondary btn-sm" onClick={() => restart()} disabled={busy}>다시 입력</button>
        </div>

        <label htmlFor="pw-new">새 비밀번호 (8~72자)</label>
        <input id="pw-new" type="password" autoComplete="new-password" autoFocus
          value={form.newPassword} onChange={change('newPassword')} />
        <PasswordStrength password={form.newPassword} />

        <label htmlFor="pw-confirm">새 비밀번호 확인</label>
        <input id="pw-confirm" type="password" autoComplete="new-password"
          value={form.confirm} onChange={change('confirm')} />
        {mismatch && <p className="hint bad">새 비밀번호와 똑같이 입력해 주세요</p>}

        <UnlinkSocial checked={unlinkSocial} onChange={setUnlinkSocial} disabled={busy} />

        {result && <p className={`hint ${result.ok ? 'good' : 'bad'}`} role="status">{result.text}</p>}
        <button type="submit" disabled={busy || !form.newPassword || !form.confirm}>
          {busy ? '바꾸는 중…' : '비밀번호 바꾸기'}
        </button>
      </form>
    </section>
  )
}

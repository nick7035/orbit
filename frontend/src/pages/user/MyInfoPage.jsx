import { useEffect, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { api } from '../../api.js'
import { updateLoginUser, useLoginUser } from '../../auth.js'
import { adoptMyAvatar, setMyAvatar } from '../../avatars.js'
import PhotoCard from './PhotoCard.jsx'
import GitHubConnect from '../../features/github/GitHubConnect.jsx'
import KakaoConnect from '../../features/kakao/KakaoConnect.jsx'
import useCountdown from '../auth/useCountdown.js'
import { usePageMenu } from '../../components/AppContextMenu.jsx'
import { NoPassword, PasswordForm } from './PasswordCard.jsx'
import LeaveAccountCard from './LeaveAccount.jsx'
import { PhoneList, usePhonePasses } from '../../components/PhonePasses.jsx'
import { useAsk } from '../../components/AskDialog.jsx'

/** 내 정보 (/me): 보기, 별명 수정, 비밀번호 변경, GitHub 계정 연결, 회원 탈퇴. 이름은 가입할 때 정한 그대로예요 */
export default function MyInfoPage() {
  const user = useLoginUser()

  if (!user) {
    return (
      <main className="page">
        <section className="card">
          <h2>내 정보</h2>
          <p className="muted">로그인하면 내 정보를 보고 고칠 수 있어요.</p>
          <Link className="button" to={`/login?redirect=${encodeURIComponent('/me')}`}>로그인</Link>
        </section>
      </main>
    )
  }
  return <MyInfo key={user.id} />
}

function MyInfo() {
  const goTo = useNavigate()
  usePageMenu(() => ({
    title: '내 정보',
    items: [
      { key: 'me-teams', label: '내 팀 목록', icon: 'users', onSelect: () => goTo('/teams') },
      { key: 'me-noti', label: '알림 설정', icon: 'bell', onSelect: () => goTo('/notifications/settings') },
    ],
  }))
  const [me, setMe] = useState(null)
  const [error, setError] = useState('')
  const [links, setLinks] = useState(0) // 비밀번호를 바꾸며 소셜 연결을 끊으면 연결 카드를 새로 불러와요

  useEffect(() => {
    api('/api/users/me')
      .then((data) => {
        setMe(data)
        adoptMyAvatar(data.id, data.avatarUrl) // 저장소와 로그인 정보도 서버 값에 맞춰요
      })
      .catch((e) => setError(e.message))
  }, [])

  if (!me) {
    return (
      <main className="page">
        {error ? <p className="bad">{error}</p> : <p className="muted">불러오는 중…</p>}
      </main>
    )
  }

  return (
    <main className="page profile-desktop">
      <h1 className="title">내 정보</h1>
      <div className="profile-summary">
        <PhotoCard user={me} current={me.avatarUrl ?? null} endpoint="/api/users/me/avatar"
          onSaved={(next) => {
            setMe(next)
            updateLoginUser(next)
            setMyAvatar(next.id, next.avatarUrl)
          }} />
        <section className="card">
          <h2>계정 정보</h2>
          <dl className="info-list">
            <dt>이메일</dt>
            <dd>
              {me.email}
              {me.emailVerified === false && <span className="hint bad"> · 이메일 미인증</span>}
              {me.emailVerified === true && <span className="hint good"> · 인증됨</span>}
            </dd>
            <dt>이름</dt>
            <dd>{me.name}</dd>
            <dt>화면에 보이는 이름</dt>
            <dd>{me.displayName}</dd>
            <dt>가입일</dt>
            <dd>{new Date(me.createdAt).toLocaleDateString('ko-KR')}</dd>
          </dl>
        </section>
      </div>
      {me.emailVerified === false && (
        <EmailVerifyForm onVerified={() => setMe((m) => ({ ...m, emailVerified: true }))} />
      )}
      <ProfileForm me={me} onSaved={setMe} />
      {me.hasPassword === false ? <NoPassword email={me.email} /> : <PasswordForm onUnlinked={() => setLinks((n) => n + 1)} />}
      <OutsidePhones hasPassword={me.hasPassword !== false} />
      <GitHubConnect key={`g${links}`} />
      <KakaoConnect key={`k${links}`} />
      <LeaveAccountCard email={me.email} />
    </main>
  )
}

/** 밖에서 쓰는 휴대폰. 입구가 있고(gate) 등록한 휴대폰이 있을 때만 보여요 (등록은 휴대폰에서만 해요) */
function OutsidePhones({ hasPassword }) {
  const { data, failed, reload } = usePhonePasses()
  const dialog = useAsk()
  if (!failed && !(data?.gate && data.phones.length)) return null
  return (
    <section className="card">
      <h2>밖에서 쓰는 휴대폰</h2>
      {failed ? <>
        <p className="bad" role="alert">불러오지 못했어요</p>
        <button type="button" className="secondary" onClick={reload}>다시 시도</button>
      </> : <>
        <PhoneList phones={data.phones} confirm={dialog.confirm} />
        {hasPassword && <p className="muted">잃어버렸다면 비밀번호도 바꿔 주세요. 그래야 로그인과 알림도 끊겨요</p>}
      </>}
      {dialog.node}
    </section>
  )
}

/** 비밀번호로 가입한 이메일 인증. 인증해야 같은 이메일의 GitHub·카카오 로그인이 이 계정에 이어져요 */
function EmailVerifyForm({ onVerified }) {
  const [code, setCode] = useState('')
  const [result, setResult] = useState(null) // { ok, text }
  const [sending, setSending] = useState(false)
  const [busy, setBusy] = useState(false)
  const [wait, setWait] = useCountdown()

  const send = async () => {
    setSending(true)
    setResult(null)
    try {
      await api('/api/users/me/email-code', { method: 'POST' })
      setWait(60)
      setResult({ ok: true, text: '코드를 보냈어요. 메일함(스팸함도)을 확인해 주세요' })
    } catch (err) {
      setResult({ ok: false, text: err.message })
    } finally {
      setSending(false)
    }
  }

  const submit = async (e) => {
    e.preventDefault()
    setBusy(true)
    try {
      await api('/api/users/me/email-verify', { method: 'POST', body: JSON.stringify({ code }) })
      onVerified()
    } catch (err) {
      setResult({ ok: false, text: err.fields?.[0]?.reason || err.message })
    } finally {
      setBusy(false)
    }
  }

  return (
    <section className="card">
      <h2>이메일 인증</h2>
      <p className="muted">
        인증하면 같은 이메일의 GitHub·카카오 로그인을 이 계정으로 쓸 수 있어요.
      </p>
      <form className="form" onSubmit={submit} noValidate>
        <button type="button" onClick={send} disabled={sending || wait > 0}>
          {sending ? '보내는 중…' : wait > 0 ? `${wait}초 뒤 다시 받기` : '인증 코드 받기'}
        </button>
        <label htmlFor="me-email-code">인증 코드</label>
        <input id="me-email-code" inputMode="numeric" autoComplete="one-time-code" maxLength={20}
          value={code} onChange={(e) => { setCode(e.target.value); setResult(null) }} placeholder="메일로 받은 6자리" />
        {result && <p className={`hint ${result.ok ? 'good' : 'bad'}`} role="status">{result.text}</p>}
        <button type="submit" disabled={busy || !code.trim()}>
          {busy ? '확인하는 중…' : '인증하기'}
        </button>
      </form>
    </section>
  )
}

/** 별명 바꾸기. 이름은 바꾸지 않아요 (서버에는 지금 이름을 그대로 보내요) */
function ProfileForm({ me, onSaved }) {
  const [nickname, setNickname] = useState(me.nickname || '')
  const [result, setResult] = useState(null) // { ok, text }
  const [fieldError, setFieldError] = useState('')
  const [busy, setBusy] = useState(false)

  const unchanged = nickname.trim() === (me.nickname || '')

  const submit = async (e) => {
    e.preventDefault()
    setBusy(true)
    try {
      const saved = await api('/api/users/me', { method: 'PATCH', body: JSON.stringify({ name: me.name, nickname }) })
      onSaved(saved)
      updateLoginUser(saved)
      setNickname(saved.nickname || '')
      setResult({ ok: true, text: '저장했어요' })
    } catch (err) {
      setFieldError((err.fields || []).find((f) => f.field === 'nickname')?.reason || '')
      setResult({ ok: false, text: err.message })
    } finally {
      setBusy(false)
    }
  }

  return (
    <section className="card">
      <h2>별명 바꾸기</h2>
      <form className="form" onSubmit={submit} noValidate>
        <label htmlFor="me-nickname">별명 (선택)</label>
        <input id="me-nickname" value={nickname} maxLength={50} autoComplete="nickname"
          onChange={(e) => { setNickname(e.target.value); setFieldError(''); setResult(null) }}
          placeholder="비우면 이름이 보여요" />
        {fieldError && <p className="hint bad">{fieldError}</p>}

        {result && <p className={`hint ${result.ok ? 'good' : 'bad'}`} role="status">{result.text}</p>}
        <button type="submit" disabled={busy || unchanged}>
          {busy ? '저장하는 중…' : '저장'}
        </button>
      </form>
    </section>
  )
}

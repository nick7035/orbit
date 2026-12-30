import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../../../api.js'
import { updateLoginUser } from '../../../auth.js'
import { adoptMyAvatar, setMyAvatar } from '../../../avatars.js'
import PhotoCard from '../../../pages/user/PhotoCard.jsx'
import MarketShell from '../common/layout.jsx'
import './shop.css'

/**
 * 의뢰인의 내 프로필 (/market/me): 의뢰와 채팅에서 전문가에게 보이는 사진과 이름.
 * Orbit 계정의 사진·별명을 그대로 써서, 여기서 바꾸면 Orbit 에서도 같이 바뀌어요.
 * 일을 받을 때 보이는 소개(분야·기술)는 전문가 쪽 내 프로필(MyProfilePage)에 따로 있어요.
 */
export default function ClientProfilePage() {
  const [me, setMe] = useState(null)
  const [error, setError] = useState('')
  useEffect(() => {
    api('/api/users/me').then((data) => {
      setMe(data)
      adoptMyAvatar(data.id, data.avatarUrl)
    }).catch((e) => setError(e.message))
  }, [])

  return (
    <MarketShell title="내 프로필" description="일을 맡길 때 전문가에게 보이는 사진과 이름이에요.">
      {error && <p className="error-banner">{error}</p>}
      {!me && !error && <p className="muted mk-wait">불러오는 중…</p>}
      {me && (
        <div className="mk-page mk-me">
          <PhotoCard user={me} current={me.avatarUrl ?? null} endpoint="/api/users/me/avatar"
            onSaved={(next) => {
              setMe(next)
              updateLoginUser(next)
              setMyAvatar(next.id, next.avatarUrl)
            }} />
          <NameForm me={me} onSaved={setMe} />
          <p className="muted small">Orbit 계정과 같이 써서, 여기서 바꾸면 Orbit에서도 바뀌어요. 일을 받을 때 보이는 소개는 <Link to="/market/profile">전문가 프로필</Link>에서 고쳐요.</p>
        </div>
      )}
    </MarketShell>
  )
}

/** 보이는 이름 = 계정의 별명. 비우면 가입한 이름이 보여요 */
function NameForm({ me, onSaved }) {
  const [nickname, setNickname] = useState(me.nickname ?? '')
  const [msg, setMsg] = useState('')
  const [err, setErr] = useState('')
  const [saving, setSaving] = useState(false)
  const save = (e) => {
    e.preventDefault()
    setSaving(true)
    setMsg('')
    setErr('')
    api('/api/users/me', { method: 'PATCH', body: JSON.stringify({ name: me.name, nickname: nickname.trim() }) })
      .then((saved) => {
        onSaved(saved)
        updateLoginUser(saved)
        setNickname(saved.nickname ?? '')
        setMsg('이름을 저장했어요.')
      })
      .catch((e2) => setErr(e2.fields?.[0]?.reason || e2.message))
      .finally(() => setSaving(false))
  }
  return (
    <form className="card mk-form" onSubmit={save}>
      <h2>보이는 이름</h2>
      <label className="field">
        <span>별명 <em className="muted small">비워 두면 가입한 이름({me.name})이 보여요</em></span>
        <input value={nickname} maxLength={50} autoComplete="nickname" placeholder={me.name}
          onChange={(e) => { setNickname(e.target.value); setMsg(''); setErr('') }} />
      </label>
      {err && <p className="error-banner" role="alert">{err}</p>}
      {msg && <p className="ok-banner" role="status">{msg}</p>}
      <div className="mk-me-save">
        <button type="submit" className="btn btn-primary" disabled={saving || nickname.trim() === (me.nickname ?? '')}>{saving ? '저장 중…' : '저장'}</button>
      </div>
    </form>
  )
}

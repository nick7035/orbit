import { useEffect, useRef, useState } from 'react'
import { getLoginUser } from '../../../src/auth.js'
import { setAvatar, setNickname } from '../client.js'
import { avatars } from '../lib/avatars.js'
import { NICKNAME_CHANGED, problemOf } from './NicknameDialog.jsx'
import ProfileAvatar from './ProfileAvatar.jsx'

export const PROFILE_CHANGED = 'cm-profile-changed'

// 운영자 계정은 서버가 닉네임을 이렇게 고정해요. 다른 회원은 쓸 수 없는 이름이에요
const ADMIN_NICKNAME = /^운영자[0-9]*$/

export default function ProfileDialog({ current, onClose }) {
  const dialog = useRef(null)
  const input = useRef(null)
  const [saved, setSaved] = useState(() => ({ ...current, avatar: current.avatar ?? null }))
  const [value, setValue] = useState(current.nickname ?? '')
  const [avatar, choose] = useState(current.avatar ?? null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState(null)
  const name = value.trim().normalize('NFC')
  const fixed = ADMIN_NICKNAME.test(current.nickname ?? '')

  useEffect(() => {
    const el = dialog.current
    if (!el.open) el.showModal()
    input.current.select()
  }, [])

  const submit = async (e) => {
    e.preventDefault()
    if (busy) return
    const problem = fixed ? null : problemOf(name)
    if (problem) {
      setError(problem)
      input.current?.focus()
      return
    }
    setBusy(true)
    setError(null)
    const userId = getLoginUser()?.id
    const before = saved.nickname
    const changed = (me) => window.dispatchEvent(new CustomEvent(PROFILE_CHANGED, { detail: { ...me, before } }))
    let changingName = name !== before
    try {
      let me = saved
      if (changingName) {
        me = await setNickname(name)
        if (getLoginUser()?.id !== userId) return
        setSaved({ ...me, avatar: me.avatar ?? null })
        window.dispatchEvent(new CustomEvent(NICKNAME_CHANGED, { detail: me.nickname }))
        changed(me)
        changingName = false
      }
      if (avatar !== (me.avatar ?? null)) {
        me = await setAvatar(avatar)
        if (getLoginUser()?.id !== userId) return
        changed(me)
      }
      dialog.current?.close()
    } catch (err) {
      if (getLoginUser()?.id !== userId) return
      setBusy(false)
      const message = changingName ? '닉네임을 저장하지 못했어요.'
        : name !== saved.nickname ? '닉네임은 저장했지만 캐릭터를 저장하지 못했어요.' : '캐릭터를 저장하지 못했어요.'
      setError(`${message} ${err.fields?.[0]?.reason ?? err.message}`)
      if (changingName) input.current?.focus()
    }
  }

  const option = ([id, label]) => (
    <label key={id ?? 'letter'} title={label}>
      <input className="sr-only" type="radio" name="avatar" aria-label={label}
        checked={avatar === id} disabled={busy} onChange={() => choose(id)} />
      <ProfileAvatar avatar={id} nickname={name} size={48} />
      {!id && <small>글자로</small>}
    </label>
  )

  return (
    <dialog ref={dialog} className="cm-nickname cm-profile-dialog" aria-labelledby="cm-profile-title"
      onCancel={(e) => busy && e.preventDefault()} onClose={onClose}>
      <h2 id="cm-profile-title">프로필 꾸미기</h2>
      <form onSubmit={submit} noValidate>
        <div className="cm-profile-preview">
          <ProfileAvatar avatar={avatar} nickname={name} size={72} />
          <b>{name}</b>
        </div>
        <label htmlFor="cm-profile-name">닉네임</label>
        <input id="cm-profile-name" ref={input} value={value} autoComplete="off" readOnly={busy || fixed}
          aria-describedby="cm-profile-help" onChange={(e) => { setValue(e.target.value); setError(null) }} />
        <p id="cm-profile-help">
          {fixed ? '운영자 계정의 닉네임은 고정이에요. 캐릭터만 바꿀 수 있어요.' : '2~20자. 한글, 영어, 숫자와 . _ - 를 쓸 수 있어요.'}
        </p>
        <div className="cm-choices" role="radiogroup" aria-label="캐릭터">
          {option([null, '글자로'])}
          {['외계인', '우주비행사'].map((title, i) => (
            <div key={title} role="group" aria-label={title}>
              <p>{title}</p>
              <div>{avatars.slice(i * 8, i * 8 + 8).map(option)}</div>
            </div>
          ))}
        </div>
        {error && <p className="cm-nickname-error" role="alert">{error}</p>}
        <div className="cm-nickname-buttons">
          <button className="btn btn-secondary" type="button" disabled={busy} onClick={() => dialog.current?.close()}>취소</button>
          <button className="btn btn-primary" type="submit" disabled={busy}>{busy ? '저장하는 중…' : '저장'}</button>
        </div>
      </form>
    </dialog>
  )
}

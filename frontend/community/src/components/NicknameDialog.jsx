import { useEffect, useRef, useState } from 'react'
import { setNickname } from '../client.js'
import './NicknameDialog.css'

/** 닉네임이 바뀌면 window 로 알려요 (detail = 새 닉네임). 위쪽 메뉴의 이름표가 듣고 바로 바꿔요 */
export const NICKNAME_CHANGED = 'cm-nickname-changed'

// 대소문자와 . _ - 를 무시하고 견줘요 (O.r.b.i.t 도 안 돼요). 운영자 · 관리자는 들어 있기만 해도 안 돼요
const RESERVED = ['admin', 'orbit']
const RESERVED_PART = ['운영자', '관리자']

/** 서버 규칙(설계 4장)과 같아요. 괜찮으면 null */
export function problemOf(name) {
  if (!name) return '닉네임을 적어 주세요.'
  if (name.length < 2 || name.length > 20) return '2자에서 20자 사이로 적어 주세요.'
  if (!/^[가-힣a-zA-Z0-9._-]+$/.test(name)) return '한글, 영어, 숫자와 . _ - 만 쓸 수 있어요.'
  const key = name.toLowerCase().replace(/[._-]/g, '')
  if (key.startsWith('탈퇴회원') || RESERVED.includes(key) || RESERVED_PART.some((word) => key.includes(word))) return '쓸 수 없는 닉네임이에요.'
  return null
}

/**
 * 닉네임 정하기 · 바꾸기 창. 보여 줄 때만 그려요. <form> 안에는 넣지 마세요 (폼이 겹쳐요).
 *
 *   올리거나 질문했는데 e.code === 'COMMUNITY_NICKNAME_REQUIRED' 면 이 창을 띄우고,
 *   onDone 에서 창을 닫고 하던 일을 다시 하면 돼요.
 *
 *   {asking && <NicknameDialog onDone={() => { setAsking(false); send() }} onClose={() => setAsking(false)} />}
 *
 * @param current 지금 닉네임. 없으면 비워 둬요
 * @param onDone  정한 뒤 (새 닉네임을 넘겨요)
 * @param onClose 정하지 않고 닫을 때 (취소 · Esc)
 */
export default function NicknameDialog({ current = null, onDone, onClose }) {
  const dialog = useRef(null)
  const input = useRef(null)
  const [value, setValue] = useState(current ?? '')
  const [error, setError] = useState(null)
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    const el = dialog.current
    if (!el.open) el.showModal()
    input.current.select()
  }, [])

  const fail = (message) => {
    setError(message)
    input.current.focus()
  }

  const submit = async (e) => {
    e.preventDefault()
    if (busy) return
    const name = value.trim().normalize('NFC')
    const problem = problemOf(name)
    if (problem) return fail(problem)
    if (name === current) return onDone(name)

    setBusy(true)
    setError(null)
    try {
      const saved = await setNickname(name)
      window.dispatchEvent(new CustomEvent(NICKNAME_CHANGED, { detail: saved.nickname }))
      onDone(saved.nickname)
    } catch (err) {
      setBusy(false)
      fail(err.fields?.[0]?.reason ?? err.message)
    }
  }

  return (
    <dialog
      ref={dialog}
      className="cm-nickname"
      aria-labelledby="cm-nickname-title"
      onCancel={(e) => busy && e.preventDefault()}
      onClose={onClose}
    >
      <h2 id="cm-nickname-title">{current ? '닉네임 바꾸기' : '닉네임 정하기'}</h2>
      <p>커뮤니티에서는 실명 대신 이 이름만 보여요.</p>
      <form onSubmit={submit} noValidate>
        <label htmlFor="cm-nickname-input">닉네임</label>
        <input
          ref={input}
          id="cm-nickname-input"
          value={value}
          onChange={(e) => {
            setValue(e.target.value)
            setError(null)
          }}
          autoComplete="off"
          aria-invalid={!!error}
          aria-describedby="cm-nickname-help"
        />
        <p id="cm-nickname-help" className={error ? 'cm-nickname-error' : undefined} role={error ? 'alert' : undefined}>
          {error ?? '2~20자. 한글, 영어, 숫자와 . _ - 를 쓸 수 있어요.'}
        </p>
        <div className="cm-nickname-buttons">
          <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => dialog.current.close()}>취소</button>
          <button type="submit" className="btn btn-primary" disabled={busy}>{busy ? '저장하는 중…' : '저장'}</button>
        </div>
      </form>
    </dialog>
  )
}

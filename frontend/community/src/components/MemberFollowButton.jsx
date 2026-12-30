import { useState } from 'react'
import { setMemberFollow } from '../client.js'

/**
 * 사람 팔로우 단추 (설계도 발사 창 FollowDialog 와는 달라요).
 * following · followId(내 팔로우 번호)는 처음 상태이고, 누른 뒤에는 단추가 스스로 기억해요.
 * onChange({ on, count }): 바뀐 뒤의 상태와 그 사람의 팔로워 수
 */
export default function MemberFollowButton({ nickname, following, followId = null, onChange }) {
  const [{ on, id }, setNow] = useState({ on: following, id: followId })
  const [busy, setBusy] = useState(false)
  const [fail, setFail] = useState('')

  const toggle = async () => {
    setBusy(true)
    setFail('')
    try {
      const next = await setMemberFollow(nickname, !on, id)
      setNow({ on: next.on, id: next.followId })
      onChange?.(next)
    } catch (e) {
      // 로그인 안 했으면 needLogin 이 로그인 화면으로 보내요
      if (e.status !== 401) setFail(e.message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="cm-member-follow">
      <button type="button" className={on ? 'btn btn-secondary' : 'btn btn-primary'} disabled={busy} onClick={toggle}>
        {on ? '팔로잉' : '팔로우'}<span className="sr-only"> · {nickname}{on ? ', 누르면 취소해요' : ''}</span>
      </button>
      {fail && <p className="cm-error" role="alert">{fail}</p>}
    </div>
  )
}

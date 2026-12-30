import { useId, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import Icon from '../../components/Icon.jsx'
import { extractTeamSlug } from '../join/joinLink.js'
import './invite-strip.css'

/**
 * 팀 주소로 참여하기. 팀원에게 받은 팀 주소나 링크를 넣으면 가입 신청 화면(/join/{slug})으로 가요.
 * 내 팀 관리(/teams)와 새 팀 만들기(/teams/new) 맨 아래에 보여요.
 */
export default function InviteJoinStrip() {
  const navigate = useNavigate()
  const inputId = useId()
  const [value, setValue] = useState('')
  const [error, setError] = useState('')

  const submit = (e) => {
    e.preventDefault()
    const slug = extractTeamSlug(value)
    if (!slug) {
      setError('팀 주소를 다시 확인해 주세요')
      return
    }
    navigate(`/join/${slug}`)
  }

  return (
    <section className="sheet invite-strip">
      <div className="invite-strip-text">
        <span className="invite-strip-icon"><Icon name="link" size={16} /></span>
        <div>
          <strong>팀 주소로 참여하기</strong>
          <p className="muted small">팀원에게 받은 팀 주소나 링크를 입력하면 바로 가입 신청할 수 있어요.</p>
        </div>
      </div>
      <form className="invite-strip-form" onSubmit={submit}>
        <label className="sr-only" htmlFor={inputId}>팀 주소 또는 링크</label>
        <input
          id={inputId}
          placeholder="팀 주소 또는 링크"
          value={value}
          onChange={(e) => {
            setValue(e.target.value)
            setError('')
          }}
        />
        <button type="submit" className="btn btn-secondary">참여하기</button>
      </form>
      {error && <p className="hint bad invite-strip-err">{error}</p>}
    </section>
  )
}

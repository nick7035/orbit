import { useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { api } from '../../api.js'
import { notifyTeamsChanged } from '../../components/AppShell.jsx'
import Icon from '../../components/Icon.jsx'

/**
 * "개인 공간 만들기": 나만 쓰는 팀(한 사람에 하나)을 만들고 그 팀 보드로 가요.
 * 이미 있으면 서버가 새로 만들지 않고 그 팀을 돌려줘요. 커뮤니티 발사(따라 만들기)도 같은 개인 공간에 넣어요.
 * 부르는 쪽에서 내 팀 목록에 개인 공간(personal)이 없을 때만 보여 주세요.
 */
export default function PersonalSpaceButton({ className = 'btn btn-secondary', icon = true, onError }) {
  const navigate = useNavigate()
  const [busy, setBusy] = useState(false)

  const make = async () => {
    if (busy) return
    setBusy(true)
    try {
      const detail = await api('/api/teams/personal', { method: 'POST' })
      notifyTeamsChanged()
      navigate(`/teams/${detail.team.id}/board`)
    } catch (e) {
      if (onError) onError(e)
      else window.alert(e.message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <button type="button" className={className} disabled={busy} onClick={make}>
      {icon && <Icon name="user" size={15} />}
      {busy ? '만드는 중…' : '개인 공간 만들기'}
    </button>
  )
}

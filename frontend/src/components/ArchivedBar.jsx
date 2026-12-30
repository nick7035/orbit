import { useState } from 'react'
import { api } from '../api.js'
import Icon from './Icon.jsx'

/** 보관한 팀을 열었을 때 위에 뜨는 안내 띠. 보관해도 그대로 쓸 수 있어서 막지 않고, 팀장에게는 다시 꺼내기를 보여요 */
export default function ArchivedBar({ team, onRestored }) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  const restore = async () => {
    setBusy(true)
    setError('')
    try {
      await api(`/api/teams/${team.id}/unarchive`, { method: 'POST' })
      onRestored() // 팀 목록을 새로 받으면 띠가 사라져요
    } catch (e) {
      setError(e.message)
      setBusy(false)
    }
  }

  return (
    <div className="arc-bar">
      <div className="arc-bar-in" role="status">
        <Icon name="folder" size={16} />
        {error
          ? <span className="arc-bar-text bad" title={error}>다시 꺼내지 못했어요. {error}</span>
          : <span className="arc-bar-text"><b>보관한 팀이에요.</b> 팀 목록에서만 빠져 있고 그대로 쓸 수 있어요</span>}
        {team.myRole === 'LEADER' && (
          <button type="button" className="btn btn-surface btn-sm" disabled={busy} onClick={restore}>{busy ? '꺼내는 중…' : '다시 꺼내기'}</button>
        )}
      </div>
    </div>
  )
}

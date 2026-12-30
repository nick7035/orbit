import { useMemo, useState } from 'react'
import Avatar from '../../components/Avatar.jsx'
import Icon from '../../components/Icon.jsx'
import { roleLabel } from '../../pages/team/roles.js'

/**
 * 채팅방 참여 멤버 고르기 목록 (새 채팅방 만들기 · 지정 멤버 관리 공용).
 * 나(meId)는 항상 맨 위에서 선택된 상태로 고정돼요.
 */
export default function RoomMemberPicker({ teamMembers, travel = false, meId, selectedIds, onChange, disabled = false }) {
  const [query, setQuery] = useState('')

  const ordered = useMemo(() => {
    const me = []
    const others = []
    for (const m of teamMembers) {
      if (String(m.userId) === String(meId)) me.push(m)
      else others.push(m)
    }
    return [...me, ...others]
  }, [teamMembers, meId])

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase()
    if (!q) return ordered
    return ordered.filter((m) => (m.name ?? '').toLowerCase().includes(q))
  }, [ordered, query])

  const others = useMemo(
    () => ordered.filter((m) => String(m.userId) !== String(meId)),
    [ordered, meId],
  )
  const allSelected = others.length > 0 && others.every((m) => selectedIds.has(Number(m.userId)))

  const toggle = (uid) => {
    if (disabled || String(uid) === String(meId)) return
    const next = new Set(selectedIds)
    const id = Number(uid)
    if (next.has(id)) next.delete(id)
    else next.add(id)
    onChange(next)
  }

  const toggleAll = () => {
    if (disabled) return
    const next = new Set([Number(meId)])
    if (!allSelected) {
      for (const m of others) next.add(Number(m.userId))
    }
    onChange(next)
  }

  return (
    <div className="room-member-picker">
      <div className="room-member-head">
        <span className="room-member-title">
          참여할 팀원 <span className="muted num">{selectedIds.size}/{teamMembers.length}명</span>
        </span>
        {others.length > 0 && (
          <button type="button" className="link-button small" onClick={toggleAll} disabled={disabled}>
            {allSelected ? '나만 선택' : '모두 선택'}
          </button>
        )}
      </div>

      {teamMembers.length > 6 && (
        <div className="room-member-search">
          <Icon name="search" size={14} />
          <label htmlFor="room-member-filter" className="sr-only">팀원 이름 검색</label>
          <input
            id="room-member-filter"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="팀원 이름으로 찾기"
            disabled={disabled}
          />
          {query && (
            <button type="button" className="icon-btn" aria-label="검색어 지우기" onClick={() => setQuery('')}>
              <Icon name="close" size={13} />
            </button>
          )}
        </div>
      )}

      <div className="room-member-list" role="group" aria-label="참여할 팀원 선택">
        {filtered.length === 0 ? (
          <p className="muted small room-member-empty">'{query.trim()}'와 맞는 팀원이 없어요.</p>
        ) : (
          filtered.map((m) => {
            const id = Number(m.userId)
            const isMe = String(id) === String(meId)
            const checked = isMe || selectedIds.has(id)
            return (
              <button
                key={id}
                type="button"
                role="checkbox"
                aria-checked={checked}
                className={`room-member-row${checked ? ' is-picked' : ''}${isMe ? ' is-me' : ''}`}
                disabled={isMe || disabled}
                onClick={() => toggle(id)}
              >
                <span className={`room-member-check${checked ? ' is-on' : ''}`} aria-hidden="true">
                  {checked && <Icon name="check" size={12} filled />}
                </span>
                <Avatar user={{ id, name: m.name }} size="sm" />
                <span className="room-member-name">
                  <b>{m.name}</b>
                  {isMe && <span className="muted small"> (나)</span>}
                </span>
                {isMe ? (
                  <span className="room-member-tag">자동 참여</span>
                ) : m.role && m.role !== 'MEMBER' ? (
                  <span className={`badge role-${m.role.toLowerCase()}`}>{roleLabel(m.role, travel)}</span>
                ) : null}
              </button>
            )
          })
        )}
      </div>
    </div>
  )
}

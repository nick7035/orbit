import { useEffect, useMemo, useState } from 'react'
import { get, put } from '../../api.js'
import Avatar from '../../components/Avatar.jsx'
import { usePresence } from '../presence/presence.js'
import Icon from '../../components/Icon.jsx'
import Modal from '../../components/Modal.jsx'
import RoomMemberPicker from './RoomMemberPicker.jsx'
import { leaderText, roleLabel } from '../../pages/team/roles.js'

/**
 * 채팅방 참여 멤버 보기 · 관리 창.
 * - 팀원 전체 방: 현재 참여 중인 팀원 목록을 보여 줘요
 * - 지정 멤버 방: 만든 사람·팀장·관리자는 멤버를 추가·제외할 수 있고, 2명 이상이면 누구나 방을 나갈 수 있어요
 */
export default function RoomMembersDialog({ room, teamId, travel = false, me, initialMembers, onClose, onUpdated, onRequestLeave }) {
  const statusOf = usePresence(teamId)
  const [teamMembers, setTeamMembers] = useState(null)
  const [roomMembers, setRoomMembers] = useState(initialMembers ?? null)
  const [selectedIds, setSelectedIds] = useState(() => new Set([
    Number(me.id),
    ...(initialMembers ?? []).map((m) => Number(m.id)),
  ]))
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [loadFailed, setLoadFailed] = useState(false)

  useEffect(() => {
    let cancelled = false
    Promise.all([
      get(`/api/teams/${teamId}/members`),
      get(`/api/rooms/${room.id}/members`),
    ])
      .then(([teamList, roomList]) => {
        if (cancelled) return
        const teams = Array.isArray(teamList) ? teamList : []
        const inRoom = Array.isArray(roomList) ? roomList : []
        setTeamMembers(teams)
        setRoomMembers(inRoom)
        setSelectedIds(new Set([Number(me.id), ...inRoom.map((m) => Number(m.id))]))
      })
      .catch((e) => {
        if (cancelled) return
        setLoadFailed(true) // "불러오는 중…" 이 계속 남지 않게
        setError(e.message)
      })
    return () => { cancelled = true }
  }, [teamId, room.id, me.id])

  const initialIdSet = useMemo(
    () => new Set((roomMembers ?? []).map((m) => Number(m.id))),
    [roomMembers],
  )

  const dirty = useMemo(() => {
    if (!roomMembers) return false
    if (selectedIds.size !== initialIdSet.size) return true
    for (const id of selectedIds) {
      if (!initialIdSet.has(id)) return true
    }
    return false
  }, [selectedIds, initialIdSet, roomMembers])

  const roleById = useMemo(() => {
    const map = new Map()
    for (const m of teamMembers ?? []) map.set(Number(m.userId), m.role)
    return map
  }, [teamMembers])

  const canLeave = room.privateRoom && (roomMembers?.length ?? room.memberCount ?? 0) > 1

  const save = async (e) => {
    e.preventDefault()
    if (busy || !dirty) return
    setBusy(true)
    setError('')
    try {
      // 바꾼 사람만 보내요. 창을 연 사이 다른 사람이 바꾼 멤버를 되돌리지 않게
      const updated = await put(`/api/rooms/${room.id}/members`, {
        addUserIds: [...selectedIds].filter((id) => !initialIdSet.has(id)),
        removeUserIds: [...initialIdSet].filter((id) => !selectedIds.has(id)),
      })
      await onUpdated?.(room.id, updated)
      onClose()
    } catch (err) {
      setError(err.message)
      setBusy(false)
    }
  }

  const leave = () => {
    if (busy || !canLeave) return
    onRequestLeave?.(room)
  }

  const shownMembers = useMemo(() => {
    const list = roomMembers ?? []
    return [...list].sort((a, b) => {
      if (String(a.id) === String(me.id)) return -1
      if (String(b.id) === String(me.id)) return 1
      return 0
    })
  }, [roomMembers, me.id])

  return (
    <Modal
      title={`${room.name} · ${room.privateRoom ? '참여 멤버' : '팀원'}`}
      onClose={() => !busy && onClose()}
      width={460}
      footer={(
        <>
          {canLeave && (
            <button type="button" className="btn btn-danger room-member-leave" onClick={leave} disabled={busy}>
              <Icon name="leave" size={14} /> 방 나가기
            </button>
          )}
          {room.canManageMembers ? (
            <>
              <button type="button" className="btn btn-secondary" onClick={onClose} disabled={busy}>취소</button>
              <button type="submit" form="room-members-form" className="btn btn-primary" disabled={busy || !dirty || teamMembers === null}>
                {busy ? '저장 중…' : `저장 (${selectedIds.size}명)`}
              </button>
            </>
          ) : (
            <button type="button" className="btn btn-secondary" onClick={onClose} disabled={busy}>닫기</button>
          )}
        </>
      )}
    >
      {room.privateRoom && room.canManageMembers ? (
        <form id="room-members-form" className="room-form" onSubmit={save}>
          <p className="muted small">
            지정된 멤버만 이 방을 보고 대화해요. 멤버를 추가하거나 제외하면 바로 반영돼요.
          </p>
          {teamMembers === null ? (
            <p className="muted small">{loadFailed ? '팀원 목록을 불러오지 못했어요. 창을 닫았다가 다시 열어 주세요.' : '팀원 목록을 불러오는 중…'}</p>
          ) : (
            <RoomMemberPicker
              teamMembers={teamMembers}
              travel={travel}
              meId={me.id}
              selectedIds={selectedIds}
              onChange={setSelectedIds}
              disabled={busy}
            />
          )}
          {error && <p className="error-banner" role="alert">{error}</p>}
        </form>
      ) : (
        <div className="room-form">
          <p className="muted small">
            {room.privateRoom
              ? leaderText('지정된 멤버만 참여하는 방이에요. 멤버 변경은 방을 만든 사람이나 팀장·관리자만 할 수 있어요.', travel)
              : '팀원 전체가 함께 참여하는 방이에요.'}
          </p>
          {roomMembers === null ? (
            <p className="muted small">{loadFailed ? '참여 멤버를 불러오지 못했어요.' : '참여 멤버를 불러오는 중…'}</p>
          ) : (
            <ul className="room-member-list is-readonly" aria-label="참여 멤버 목록">
              {shownMembers.map((m) => {
                const isMe = String(m.id) === String(me.id)
                const r = roleById.get(Number(m.id))
                return (
                  <li key={m.id} className="room-member-row is-readonly">
                    <Avatar user={m} size="sm" status={statusOf(m.id)} />
                    <span className="room-member-name">
                      <b>{m.name}</b>
                      {isMe && <span className="muted small"> (나)</span>}
                    </span>
                    {r && r !== 'MEMBER' && (
                      <span className={`badge role-${r.toLowerCase()}`}>{roleLabel(r, travel)}</span>
                    )}
                  </li>
                )
              })}
            </ul>
          )}
          {error && <p className="error-banner" role="alert">{error}</p>}
        </div>
      )}
    </Modal>
  )
}

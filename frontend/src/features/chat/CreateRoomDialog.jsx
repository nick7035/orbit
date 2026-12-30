import { useEffect, useState } from 'react'
import { get, post } from '../../api.js'
import Icon from '../../components/Icon.jsx'
import Modal from '../../components/Modal.jsx'
import RoomMemberPicker from './RoomMemberPicker.jsx'

/**
 * 새 채팅방 만들기 창.
 * - 팀원 전체: 팀에 속한 모든 사람(나중에 들어온 팀원 포함)이 함께 참여해요
 * - 멤버 지정: 고른 팀원만 이 방을 보고 대화해요 (나 자신은 항상 포함)
 */
export default function CreateRoomDialog({ teamId, travel = false, me, onClose, onCreated }) {
  const [name, setName] = useState('')
  const [scope, setScope] = useState('all') // 'all' | 'selected'
  const [teamMembers, setTeamMembers] = useState(null)
  const [loadFailed, setLoadFailed] = useState(false)
  const [selectedIds, setSelectedIds] = useState(() => new Set([Number(me.id)]))
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  useEffect(() => {
    let cancelled = false
    get(`/api/teams/${teamId}/members`)
      .then((list) => {
        if (!cancelled) setTeamMembers(Array.isArray(list) ? list : [])
      })
      .catch((e) => {
        if (!cancelled) {
          // 빈 목록으로 두면 "나만 있는 방" 처럼 보여요. 못 불러왔다고 보여 주고 멤버 지정 방은 막아요
          setLoadFailed(true)
          setError(e.message)
        }
      })
    return () => { cancelled = true }
  }, [teamId])

  const trimmed = name.trim()
  // 팀원이 나뿐이면 고를 사람이 없어서 '멤버 지정' 을 숨기고 팀원 전체 방으로만 만들어요
  const solo = teamMembers !== null && teamMembers.length <= 1
  const isPrivate = scope === 'selected' && !solo
  const pickedCount = selectedIds.size
  const canSubmit = !!trimmed && !busy && (!isPrivate || teamMembers !== null)

  const submit = async (e) => {
    e.preventDefault()
    if (!canSubmit) return
    setBusy(true)
    setError('')
    try {
      const room = await post(`/api/teams/${teamId}/rooms`, {
        name: trimmed,
        privateRoom: isPrivate,
        memberUserIds: isPrivate ? [...selectedIds] : null,
      })
      await onCreated?.(room)
      onClose()
    } catch (err) {
      setError(err.message)
      setBusy(false)
    }
  }

  return (
    <Modal
      title="새 채팅방"
      onClose={() => !busy && onClose()}
      width={460}
      footer={(
        <>
          <button type="button" className="btn btn-secondary" onClick={onClose} disabled={busy}>취소</button>
          <button type="submit" form="create-room-form" className="btn btn-primary" disabled={!canSubmit}>
            {busy ? '만드는 중…' : isPrivate ? `만들기 (${pickedCount}명)` : '만들기'}
          </button>
        </>
      )}
    >
      <form id="create-room-form" className="room-form" onSubmit={submit}>
        <label className="field">
          <span>채팅방 이름</span>
          <input
            className="input"
            value={name}
            maxLength={30}
            onChange={(e) => setName(e.target.value)}
            placeholder="대화방 이름"
            autoComplete="off"
            disabled={busy}
          />
        </label>

        {solo ? (
          <p className="room-scope-note muted small">
            지금은 팀원이 나뿐이라 혼자 쓰는 방이 만들어져요. 팀원이 들어오면 함께 보이고, 그때부터 ‘멤버 지정’ 방도 만들 수 있어요.
          </p>
        ) : (<>
        <div className="field">
          <span>참여 멤버</span>
          <div className="seg room-scope" role="tablist" aria-label="채팅방 참여 범위">
            <button
              type="button"
              role="tab"
              aria-selected={!isPrivate}
              className={`seg-btn${!isPrivate ? ' is-on' : ''}`}
              onClick={() => setScope('all')}
              disabled={busy}
            >
              <Icon name="users" size={14} /> 팀원 전체
            </button>
            <button
              type="button"
              role="tab"
              aria-selected={isPrivate}
              className={`seg-btn${isPrivate ? ' is-on' : ''}`}
              onClick={() => setScope('selected')}
              disabled={busy}
            >
              <Icon name="lock" size={14} /> 멤버 지정
            </button>
          </div>
        </div>

        {!isPrivate ? (
          <p className="room-scope-note muted small">
            {teamMembers
              ? `팀원 ${teamMembers.length}명 모두가 함께 쓰는 방이 만들어져요. 나중에 들어온 팀원도 자동으로 참여해요.`
              : '팀원 모두가 함께 쓰는 방이 만들어져요. 특정 팀원만 초대하려면 ‘멤버 지정’을 골라 주세요.'}
          </p>
        ) : (
          <>
            {teamMembers === null ? (
              <p className="muted small">{loadFailed ? '팀원 목록을 불러오지 못했어요. 창을 닫았다가 다시 열어 주세요.' : '팀원 목록을 불러오는 중…'}</p>
            ) : (
              <>
                <RoomMemberPicker
                  teamMembers={teamMembers}
                  travel={travel}
                  meId={me.id}
                  selectedIds={selectedIds}
                  onChange={setSelectedIds}
                  disabled={busy}
                />
                {teamMembers.length <= 1 ? (
                  <p className="muted small">
                    아직 다른 팀원이 없어요. 나만 참여하는 방으로 만들어지고, 나중에 팀원을 추가할 수 있어요.
                  </p>
                ) : pickedCount === 1 ? (
                  <p className="muted small">
                    다른 팀원을 고르지 않으면 나만 참여하는 방으로 만들어져요. 만든 뒤에도 멤버를 바꿀 수 있어요.
                  </p>
                ) : (
                  <p className="muted small">
                    고른 <b className="num">{pickedCount}명</b>만 이 방을 보고 대화할 수 있어요.
                  </p>
                )}
              </>
            )}
          </>
        )}
        </>)}

        {error && <p className="error-banner" role="alert">{error}</p>}
      </form>
    </Modal>
  )
}

import { useEffect, useRef, useState } from 'react'
import { get, post } from '../../api.js'
import Icon from '../../components/Icon.jsx'
import Modal from '../../components/Modal.jsx'

/** 파일을 팀 채팅방에 공유해요 (채팅방에 파일 카드 메시지가 올라가요) */
export default function ShareDialog({ teamId, files, onClose, onShared }) {
  const [rooms, setRooms] = useState(null)
  const [busy, setBusy] = useState(null)
  const [error, setError] = useState('')
  const sent = useRef(new Set()) // 이미 보낸 `방:파일`. 중간에 실패해서 다시 눌러도 두 번 올리지 않아요

  useEffect(() => {
    get(`/api/teams/${teamId}/rooms`).then(setRooms).catch((e) => setError(e.message))
  }, [teamId])

  const share = async (room) => {
    setBusy(room.id)
    setError('')
    try {
      for (const f of files) {
        const key = `${room.id}:${f.id}`
        if (sent.current.has(key)) continue
        await post(`/api/rooms/${room.id}/files`, { fileId: f.id, newVersion: false })
        sent.current.add(key)
      }
      onShared(room.name, files.length)
    } catch (e) {
      const n = files.filter((f) => sent.current.has(`${room.id}:${f.id}`)).length
      setError(n ? `${files.length}개 중 ${n}개만 공유했어요. 같은 방을 다시 누르면 나머지만 보내요. (${e.message})` : e.message)
      setBusy(null)
    }
  }

  const title = files.length > 1 ? `파일 ${files.length}개를 채팅방에 공유` : `'${files[0]?.name}' 채팅방에 공유`
  return (
    <Modal title={title} onClose={() => !busy && onClose()} width={420}>
      {error && <p className="error-banner" role="alert">{error}</p>}
      {!rooms && !error && <p className="muted">채팅방을 불러오는 중…</p>}
      {rooms && rooms.length === 0 && <p className="muted">공유할 채팅방이 없어요.</p>}
      <div className="move-list">
        {rooms?.map((r) => (
          <button key={r.id} type="button" className="tree-btn" disabled={busy != null} onClick={() => share(r)}>
            <Icon name={r.privateRoom ? 'lock' : 'chat'} size={15} />
            <span className="grow" style={{ textAlign: 'left' }}>{r.name}{busy === r.id && ' · 공유 중…'}</span>
            {r.privateRoom && <span className="muted small num">멤버 {r.memberCount}명</span>}
          </button>
        ))}
      </div>
    </Modal>
  )
}

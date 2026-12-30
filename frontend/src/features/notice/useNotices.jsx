import { useEffect, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import Icon from '../../components/Icon.jsx'
import NoticeDialog from './NoticeDialog.jsx'
import useNoticeData from './useNoticeData.js'
import './notice.css'

/**
 * 팀 공지 (팀 대화·할 일 보드가 같이 써요)
 *   const notices = useNotices(teamId)
 *   {notices.button}  머리의 "공지" 버튼 (필독인데 아직 확인 안 한 수)
 *   {notices.bar}     고정된 최신 공지 띠
 *   {notices.dialog}  목록·쓰기 창
 *   notices.compose({ title, body, sourceMessageId })  채팅 메시지 → "공지로 올리기"
 * 주소에 ?notice=ID 가 있으면 그 공지를 열어요 (알림에서 눌렀을 때)
 */
export default function useNotices(teamId, { travel = false } = {}) {
  const { data, error, reload, markRead } = useNoticeData(teamId)
  const [open, setOpen] = useState(null) // { id } 보기, { compose: {...} } 쓰기
  const [searchParams, setSearchParams] = useSearchParams()

  const noticeParam = searchParams.get('notice')
  useEffect(() => {
    const id = Number(noticeParam)
    if (!id) return
    setOpen({ id })
    setSearchParams((sp) => {
      const next = new URLSearchParams(sp)
      next.delete('notice')
      return next
    }, { replace: true })
  }, [noticeParam, setSearchParams])

  // 목록을 못 받은 채로 열면 다시 받아 봐요
  const openDialog = (next) => {
    if (!data && error) reload()
    setOpen(next)
  }

  const notices = data?.notices ?? []
  const unreadMust = notices.filter((n) => n.mustRead && !n.readByMe).length

  return {
    notices,
    canWrite: !!data?.canWrite,
    compose: (draft) => openDialog({ compose: draft ?? {} }),
    open: (id) => openDialog({ id: id ?? null }),
    button: (
      <button type="button" className="btn btn-secondary btn-sm notice-btn" onClick={() => openDialog({ id: null })}
        data-tip={unreadMust ? `확인할 필독 공지 ${unreadMust}개` : '팀 공지'}>
        <Icon name="megaphone" size={14} /> <span className="chat-head-label">공지</span>
        {unreadMust > 0 && <span className="notice-btn-count num">{unreadMust}</span>}
      </button>
    ),
    bar: <NoticeBar teamId={teamId} notices={notices} onOpen={(id) => setOpen({ id })} onRead={markRead} />,
    dialog: open && (data || error) && (
      <NoticeDialog
        teamId={teamId}
        travel={travel}
        data={data ?? { available: true, canWrite: false, notices: [] }}
        loadFailed={!data}
        initialId={open.id}
        compose={open.compose}
        onRead={markRead}
        onChanged={reload}
        onClose={() => setOpen(null)}
      />
    ),
  }
}

const hideKey = (teamId) => `orbit.notice.hidden.${teamId}`

/** 고정된 최신 공지 한 줄. 필독인데 확인 안 했으면 "확인했어요", 확인했으면 접어 둘 수 있어요 (새 공지가 오면 다시 떠요) */
function NoticeBar({ teamId, notices, onOpen, onRead }) {
  const [hidden, setHidden] = useState(() => {
    try {
      return window.localStorage.getItem(hideKey(teamId))
    } catch {
      return null
    }
  })
  const [busy, setBusy] = useState(false)
  const [failed, setFailed] = useState('')
  const top = notices.find((n) => n.pinned)
  if (!top) return null
  const needsRead = top.mustRead && !top.readByMe
  if (!needsRead && hidden === String(top.id)) return null

  const hide = () => {
    setHidden(String(top.id))
    try {
      window.localStorage.setItem(hideKey(teamId), String(top.id))
    } catch {
      // 저장이 막힌 브라우저면 이번만 접어요
    }
  }
  const pinnedCount = notices.filter((n) => n.pinned).length

  return (
    <div className={`notice-bar${needsRead ? ' is-must' : ''}`} role="region" aria-label="팀 공지">
      <span className="notice-bar-icon" aria-hidden="true"><Icon name="megaphone" size={16} /></span>
      <button type="button" className="notice-bar-main" onClick={() => onOpen(top.id)}>
        {top.mustRead && <span className="notice-tag is-must">필독</span>}
        <b className="notice-bar-title">{top.title}</b>
        {top.body && <span className="notice-bar-body">{top.body.split('\n')[0]}</span>}
      </button>
      <div className="notice-bar-actions">
        {failed && <span className="hint bad" role="alert">확인하지 못했어요: {failed}</span>}
        {needsRead && (
          <button type="button" className="btn btn-primary btn-sm" disabled={busy}
            onClick={async () => {
              setBusy(true)
              setFailed('')
              try {
                await onRead(top.id)
              } catch (e) {
                setFailed(e.message)
              } finally {
                setBusy(false)
              }
            }}>
            <Icon name="check" size={13} /> 확인했어요
          </button>
        )}
        {pinnedCount > 1 && (
          <button type="button" className="link-button small" onClick={() => onOpen(null)}>공지 {pinnedCount}개</button>
        )}
        {!needsRead && (
          <button type="button" className="icon-btn" aria-label="공지 띠 접기" data-tip="접기 (새 공지가 오면 다시 떠요)" onClick={hide}>
            <Icon name="close" size={14} />
          </button>
        )}
      </div>
    </div>
  )
}

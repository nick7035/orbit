import { api } from '../../api.js'
import Icon from '../../components/Icon.jsx'
import { seoulParts } from './seoul.js'
import useCardResult from './useCardResult.js'
import { CALENDAR_CHANGED_EVENT, whenText } from './ActionCard.jsx'

/**
 * AI 가 제안한 지우기·취소 카드 (일정 지우기 DELETE_EVENT · 예약 회의 취소 CANCEL_MEETING).
 * 제목·시각은 서버가 DB 값으로 채운 거예요. 버튼을 눌러야 기존 API 로 지워요 (두 번 눌러도 한 번만).
 * 결과는 만들기 카드와 같이 대화에 저장해서, 창을 닫았다 열어도 그대로 보여요.
 */
export default function RemoveCard({ action, teamId, currentTeamId, onSettle }) {
  const meeting = action.kind === 'CANCEL_MEETING'
  const { status, error: message, lock, setStatus, setError: setMessage } = useCardResult(action.result, action, onSettle) // message: 막힘·실패 문구, 또는 done 때의 안내
  const wrongTeam = teamId !== currentTeamId
  const busy = status === 'busy'

  const remove = async () => {
    if (lock.current || wrongTeam) return
    lock.current = true
    setStatus('busy')
    setMessage('')
    try {
      if (meeting) {
        await api(`/api/meetings/${action.targetId}`, { method: 'DELETE' })
      } else {
        const day = seoulParts(action.startsAt).dateKey
        // version: 카드를 만든 뒤 누가 일정을 고쳤으면 서버가 막아요 (409)
        const seen = action.version ? `&version=${encodeURIComponent(action.version)}` : ''
        await api(`/api/teams/${teamId}/calendar/events/${action.targetId}?from=${day}&to=${day}${seen}`, { method: 'DELETE' })
      }
      setMessage('')
      setStatus('done')
      window.dispatchEvent(new CustomEvent(CALENDAR_CHANGED_EVENT, { detail: { teamId } }))
    } catch (e) {
      if (e.status === 404) {
        // 그 사이 누가 이미 지우거나 취소했어요: 한 것처럼 마무리해요
        setMessage(meeting ? '이미 취소됐어요' : '이미 삭제됐어요')
        setStatus('done')
        window.dispatchEvent(new CustomEvent(CALENDAR_CHANGED_EVENT, { detail: { teamId } }))
        return
      }
      if (e.status === 403 || e.status === 409) {
        // 권한이 없거나, 이미 시작한 회의거나, 그 사이 바뀐 일정이에요: 다시 눌러도 소용없어요
        setStatus('blocked')
        setMessage(e.message || '할 수 없어요')
        return
      }
      lock.current = false // 그 밖의 실패는 다시 시도할 수 있어요
      setStatus('idle')
      setMessage(e.message || (meeting ? '취소하지 못했어요' : '삭제하지 못했어요'))
    }
  }

  if (status === 'cancelled') {
    return <div className="as-card is-muted"><span>그대로 두었어요 · {action.title}</span></div>
  }
  if (status === 'blocked') {
    return (
      <div className="as-card is-muted">
        <div className="as-card-title">{action.title}</div>
        <div className="as-error" role="alert">{message}</div>
      </div>
    )
  }
  if (status === 'done') {
    return (
      <div className="as-card is-done">
        <div className="as-card-head as-done-head"><Icon name="check" size={15} /><b>{message || (meeting ? '예약을 취소했어요' : '삭제했어요')}</b></div>
        <div className="as-card-title">{action.title}</div>
        <div className="as-card-when">{whenText(action)}</div>
      </div>
    )
  }

  return (
    <div className="as-card as-card-remove" role="group" aria-label={`${meeting ? '회의 예약 취소' : '일정 삭제'}: ${action.title}`}>
      <div className="as-card-head as-remove-head">
        <Icon name={meeting ? 'video' : 'calendar'} size={15} />
        <span>{meeting ? '회의 예약 취소' : '일정 삭제'}</span>
      </div>
      <div className="as-card-title">{action.title}</div>
      <div className="as-card-when">{whenText(action)}</div>
      {!meeting && action.location && <div className="as-card-sub">장소 · {action.location}</div>}
      {meeting && <div className="as-card-sub">취소하면 팀원에게 알림이 가요</div>}
      {wrongTeam && <div className="as-warn">다른 팀에서 받은 제안이라 처리할 수 없어요</div>}
      {message && <div className="as-error" role="alert">{message}</div>}
      <div className="as-card-actions">
        <button type="button" className="btn btn-danger btn-sm" onClick={remove} disabled={busy || wrongTeam}>
          {busy ? (meeting ? '취소하는 중…' : '삭제하는 중…') : meeting ? '예약 취소' : '삭제'}
        </button>
        <button type="button" className="btn btn-sm" onClick={() => setStatus('cancelled')} disabled={busy}>
          {meeting ? '그대로 두기' : '취소'}
        </button>
      </div>
    </div>
  )
}

import { useState } from 'react'
import { Link } from 'react-router-dom'
import Icon from '../../components/Icon.jsx'
import { useUnsaved } from '../../unsaved.jsx'
import { keyOfDate, labelOf, timeOf } from './calUtil.js'

/**
 * 일정 창 아래 '준비할 일 만들기': 미팅·일정 전에 해 둘 일을 할 일 보드에 카드로 만들어요.
 *   제목은 '{일정} 준비', 마감일은 일정 날, 설명에 어떤 일정 때문인지 적어 둬요.
 *   팀장·관리자는 담당자를 바로 정할 수 있고, 팀원은 담당자 없이 '제안' 으로 올라가요 (보드 규칙과 같아요)
 */
export default function PrepTask({ event, teamId, me, members = [], canManage, onCreate }) {
  const start = new Date(event.startsAt)
  const eventDay = keyOfDate(start)
  const [open, setOpen] = useState(false)
  const [first] = useState(`${event.title.slice(0, 197)} 준비`) // 제목은 200자까지라 긴 일정 제목은 잘라요
  const [title, setTitle] = useState(first)
  useUnsaved(open && !!title.trim() && title !== first)
  const [dueDate, setDueDate] = useState(eventDay)
  const [assigneeId, setAssigneeId] = useState(canManage ? String(me.id) : '')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [made, setMade] = useState([]) // 이 창에서 만든 할 일들

  const submit = async () => {
    if (!title.trim()) return setError('할 일 제목을 입력해 주세요.')
    setBusy(true)
    setError('')
    const when = event.allDay ? `${labelOf(eventDay)} 종일` : `${labelOf(eventDay)} ${timeOf(start)}`
    const result = await onCreate({
      title: title.trim(),
      description: `📅 캘린더 일정 '${event.title}' (${when}) 준비${event.location ? `\n장소: ${event.location}` : ''}`,
      assigneeId: canManage && assigneeId ? Number(assigneeId) : null,
      dueDate: dueDate || null,
      startDate: null,
    })
    setBusy(false)
    if (typeof result === 'string') return setError(result)
    setMade((list) => [...list, result])
    setTitle('')
  }

  return (
    <section className="cal-prep" aria-label="준비할 일 만들기">
      {made.length > 0 && (
        <ul className="cal-prep-made">
          {made.map((t) => (
            <li key={t.id}>
              <Icon name="checkCircle" size={14} />
              <span><b>#{t.number} {t.title}</b> 을 할 일 보드에 만들었어요{canManage ? '' : ' (제안)'}</span>
              <Link to={`/teams/${teamId}/board?task=${t.id}`}>보드에서 보기</Link>
            </li>
          ))}
        </ul>
      )}
      {!open ? (
        <button type="button" className="cal-prep-open" onClick={() => setOpen(true)}>
          <Icon name="checklist" size={15} />
          <span>
            <b>준비할 일 만들기</b>
            <small className="muted">이 일정 전에 해 둘 일을 할 일 보드에 추가해요</small>
          </span>
          <Icon name="plus" size={15} />
        </button>
      ) : (
        <div className="cal-prep-form">
          <div className="cal-prep-head">
            <b><Icon name="checklist" size={14} /> 준비할 일 만들기</b>
            <button type="button" className="icon-btn" aria-label="접기" onClick={() => setOpen(false)}><Icon name="close" size={14} /></button>
          </div>
          <label className="field">
            <span>할 일</span>
            <input value={title} onChange={(e) => setTitle(e.target.value)} maxLength={200} placeholder="할 일 제목" autoFocus />
          </label>
          <div className="cal-prep-row">
            <label className="field">
              <span>마감일 <small className="muted">(기본: 일정 날)</small></span>
              <input type="date" value={dueDate} onChange={(e) => setDueDate(e.target.value)} />
            </label>
            {canManage ? (
              <label className="field">
                <span>담당자</span>
                <select value={assigneeId} onChange={(e) => setAssigneeId(e.target.value)}>
                  <option value="">담당자 없음</option>
                  {members.map((m) => <option key={m.userId} value={m.userId}>{m.name}{String(m.userId) === String(me.id) ? ' (나)' : ''}</option>)}
                </select>
              </label>
            ) : (
              <p className="hint muted cal-prep-note">팀원은 담당자 없이 '제안'으로 올라가요. 담당자는 팀장이 정해요.</p>
            )}
          </div>
          {error && <p className="hint bad" role="alert">{error}</p>}
          <div className="cal-prep-actions">
            <button type="button" className="btn btn-sm btn-primary" onClick={submit} disabled={busy}>
              {busy ? '만드는 중…' : '할 일 보드에 추가'}
            </button>
          </div>
        </div>
      )}
    </section>
  )
}

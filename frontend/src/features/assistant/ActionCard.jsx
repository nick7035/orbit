import { useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../../api.js'
import Icon from '../../components/Icon.jsx'
import { clock, dayShort, dayText, seoulParts, toSeoulInstant } from './seoul.js'
import useCardResult from './useCardResult.js'

export const CALENDAR_CHANGED_EVENT = 'orbit:calendar-changed'

const MAX_MS = 60 * 24 * 3600 * 1000
const DATE_RE = /^\d{4}-\d{2}-\d{2}$/
const TIME_RE = /^\d{2}:\d{2}$/

/** 카드에 보여 줄 날짜·시각 한 줄 (서울 기준) */
export function whenText(a) {
  const s = seoulParts(a.startsAt)
  if (!s) return ''
  if (a.kind === 'CREATE_MEETING' || a.kind === 'CANCEL_MEETING') return `${dayText(s)} ${clock(s)}`
  const e = seoulParts(a.endsAt) ?? s
  const same = s.dateKey === e.dateKey
  if (a.allDay) return same ? `${dayText(s)} · 종일` : `${dayShort(s)} ~ ${dayShort(e)} · 종일`
  if (same) return `${dayText(s)} ${clock(s)} ~ ${clock(e)}`
  return `${dayShort(s)} ${clock(s)} ~ ${dayShort(e)} ${clock(e)}`
}

function toForm(a) {
  const s = seoulParts(a.startsAt)
  const e = (a.endsAt && seoulParts(a.endsAt)) || s
  return {
    title: a.title,
    allDay: a.allDay,
    startDate: s.dateKey,
    startTime: s.time,
    endDate: e.dateKey,
    endTime: e.time,
  }
}

/** 고친 값 → 서버로 보낼 모양. 잘못되면 { error } */
function fromForm(a, f) {
  const meeting = a.kind === 'CREATE_MEETING'
  const title = f.title.trim()
  if (!title) return { error: '제목을 입력해 주세요' }
  if (title.length > (meeting ? 100 : 200)) return { error: `제목은 ${meeting ? 100 : 200}자까지예요` }
  const allDay = !meeting && f.allDay
  if (!DATE_RE.test(f.startDate) || (!allDay && !TIME_RE.test(f.startTime))) {
    return { error: '시작 날짜와 시각을 정해 주세요' }
  }
  const endDate = f.endDate || f.startDate
  if (!meeting && (!DATE_RE.test(endDate) || (!allDay && !TIME_RE.test(f.endTime || f.startTime)))) {
    return { error: '끝나는 날짜와 시각을 정해 주세요' }
  }
  const startsAt = allDay ? toSeoulInstant(f.startDate, '00:00') : toSeoulInstant(f.startDate, f.startTime)
  const endsAt = meeting ? null : allDay ? toSeoulInstant(endDate, '23:59') : toSeoulInstant(endDate, f.endTime || f.startTime)
  const s = Date.parse(startsAt)
  const en = endsAt ? Date.parse(endsAt) : s
  if (Number.isNaN(s) || Number.isNaN(en)) return { error: '없는 날짜예요' }
  if (Number(f.startDate.slice(0, 4)) < 1000 || Number(endDate.slice(0, 4)) < 1000) return { error: '연도는 네 자리로 입력해 주세요' }
  if (en < s) return { error: '끝나는 때가 시작보다 앞이에요' }
  if (en - s > MAX_MS) return { error: '일정은 60일까지만 만들 수 있어요' }
  return { title, startsAt, endsAt, allDay }
}

/**
 * AI 가 제안한 일 하나. [만들기] 를 눌러야 기존 API 로 만들어요 (카드를 두 번 눌러도 한 번만).
 * teamId 는 제안을 받을 때의 팀이에요. 지금 보는 팀(currentTeamId)과 다르면 만들지 않아요.
 */
// 만든 결과(status·shown·error)는 대화(useAssistant)에 저장해요.
// 창을 닫으면 카드가 사라졌다 다시 그려지는데, 그때 [만들기] 로 돌아가 두 번 만들지 않게요.
export default function ActionCard({ action, teamId, currentTeamId, onSettle }) {
  const meeting = action.kind === 'CREATE_MEETING'
  const { status, shown, error, lock, setStatus, setShown, setError } = useCardResult(action.result, action, onSettle)
  const [editing, setEditing] = useState(false)
  const [form, setForm] = useState(null)
  const wrongTeam = teamId !== currentTeamId
  const busy = status === 'busy'

  const create = async (a) => {
    if (lock.current || wrongTeam) return
    lock.current = true
    setStatus('busy')
    setError('')
    try {
      if (meeting) {
        await api(`/api/teams/${teamId}/meetings`, { method: 'POST', body: JSON.stringify({ title: a.title, scheduledAt: a.startsAt }) })
      } else {
        const day = seoulParts(a.startsAt).dateKey
        await api(`/api/teams/${teamId}/calendar/events?from=${day}&to=${day}`, {
          method: 'POST',
          body: JSON.stringify({
            title: a.title,
            type: 'ETC',
            startsAt: a.startsAt,
            endsAt: a.endsAt,
            allDay: a.allDay,
            location: a.location || null,
            description: a.description || null,
          }),
        })
      }
      setShown(a)
      setEditing(false)
      setForm(null)
      setStatus('done')
      window.dispatchEvent(new CustomEvent(CALENDAR_CHANGED_EVENT, { detail: { teamId } }))
    } catch (e) {
      if (e.status === 403 || e.status === 404) {
        // 권한이 없거나 팀·메뉴가 없어졌어요: 다시 눌러도 소용없으니 안내만 해요
        setEditing(false)
        setForm(null)
        setStatus('blocked')
        setError(e.message || '만들 수 없어요')
        return
      }
      lock.current = false // 그 밖의 실패는 다시 시도할 수 있어요
      setStatus('idle')
      setError(e.message || '만들지 못했어요')
    }
  }

  const openEdit = () => {
    setForm(toForm(shown))
    setError('')
    setEditing(true)
  }

  const closeEdit = () => {
    setEditing(false)
    setForm(null)
    setError('')
  }

  const submitEdit = (e) => {
    e.preventDefault()
    const r = fromForm(action, form)
    if (r.error) return setError(r.error)
    create({ ...shown, ...r, warning: null })
  }

  const set = (k) => (e) => setForm((f) => ({ ...f, [k]: e.target.type === 'checkbox' ? e.target.checked : e.target.value }))

  if (status === 'cancelled') {
    return <div className="as-card is-muted"><span>취소했어요 · {shown.title}</span></div>
  }
  if (status === 'blocked') {
    return (
      <div className="as-card is-muted">
        <div className="as-card-title">{shown.title}</div>
        <div className="as-error" role="alert">{error}</div>
      </div>
    )
  }
  if (status === 'done') {
    return (
      <div className="as-card is-done">
        <div className="as-card-head as-done-head"><Icon name="check" size={15} /><b>만들었어요</b></div>
        <div className="as-card-title">{shown.title}</div>
        <div className="as-card-when">{whenText(shown)}</div>
        <Link className="as-card-link" to={meeting ? `/teams/${teamId}/meeting` : `/teams/${teamId}/calendar`}>
          {meeting ? '회의실에서 보기' : '캘린더에서 보기'}
        </Link>
      </div>
    )
  }

  return (
    <div className="as-card">
      <div className="as-card-head">
        <Icon name={meeting ? 'video' : 'calendar'} size={15} />
        <span>{meeting ? '회의 예약' : '캘린더 일정'}</span>
      </div>
      {editing ? (
        <form className="as-edit" onSubmit={submitEdit}>
          <label>
            <span>제목</span>
            <input value={form.title} onChange={set('title')} maxLength={meeting ? 100 : 200} aria-label="제목" />
          </label>
          {!meeting && (
            <label className="as-check"><input type="checkbox" checked={form.allDay} onChange={set('allDay')} /> 종일</label>
          )}
          <div className="as-edit-row">
            <input type="date" value={form.startDate} onChange={set('startDate')} aria-label="시작 날짜" />
            {!form.allDay && <input type="time" value={form.startTime} onChange={set('startTime')} aria-label="시작 시각" />}
          </div>
          {!meeting && (
            <div className="as-edit-row">
              <input type="date" value={form.endDate} onChange={set('endDate')} aria-label="끝 날짜" />
              {!form.allDay && <input type="time" value={form.endTime} onChange={set('endTime')} aria-label="끝 시각" />}
            </div>
          )}
          {error && <div className="as-error" role="alert">{error}</div>}
          <div className="as-card-actions">
            <button type="submit" className="btn btn-primary btn-sm" disabled={busy || wrongTeam}>{busy ? '만드는 중…' : '만들기'}</button>
            <button type="button" className="btn btn-sm" onClick={closeEdit} disabled={busy}>수정 닫기</button>
          </div>
        </form>
      ) : (
        <>
          <div className="as-card-title">{shown.title}</div>
          <div className="as-card-when">{whenText(shown)}</div>
          {!meeting && shown.location && <div className="as-card-sub">장소 · {shown.location}</div>}
          {!meeting && shown.description && <div className="as-card-sub as-card-memo">메모 · {shown.description}</div>}
          {meeting && <div className="as-card-sub">예약하면 팀원에게 알림이 가요</div>}
          {shown.warning && <div className="as-warn">{shown.warning}</div>}
          {wrongTeam && <div className="as-warn">다른 팀에서 받은 제안이라 만들 수 없어요</div>}
          {error && <div className="as-error" role="alert">{error}</div>}
          <div className="as-card-actions">
            <button type="button" className="btn btn-primary btn-sm" onClick={() => create(shown)} disabled={busy || wrongTeam}>
              {busy ? '만드는 중…' : '만들기'}
            </button>
            <button type="button" className="btn btn-sm" onClick={openEdit} disabled={busy}>수정</button>
            <button type="button" className="btn btn-ghost btn-sm" onClick={() => setStatus('cancelled')} disabled={busy}>취소</button>
          </div>
        </>
      )}
    </div>
  )
}

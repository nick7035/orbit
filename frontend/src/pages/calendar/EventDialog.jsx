import { useRef, useState } from 'react'
import Modal from '../../components/Modal.jsx'
import TimeField from './TimeField.jsx'
import PrepTask from './PrepTask.jsx'
import { EVENT_TYPES, addDays, daysBetween, keyOfDate, labelOf, parseKst, timeOf, toInstant, typeOf } from './calUtil.js'
import { askConfirm } from '../../components/AskDialog.jsx'
import { DISCARD, UnsavedContext } from '../../unsaved.jsx'

/**
 * 일정 만들기·고치기 창.
 *   draft: { dayKey, startMin } 이면 새 일정, event 면 고치기 (고칠 수 없으면 읽기 전용으로 보여 줘요)
 *   onSave(payload, id?) · onDelete(id, version) 는 성공하면 true, 아니면 오류 문구
 *   그 사이 남이 고쳐서 막히면 event 가 새 내용으로 바뀌어 와요. 지금 내용을 보여 주고, 다시 누르면 내 글로 저장해요
 */
export default function EventDialog({ draft, event, onSave, onDelete, onClose, prep }) {
  const [opened] = useState(() => initial(draft, event))
  const [openedVersion] = useState(event?.version)
  const [form, setForm] = useState(opened)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const working = useRef(false) // 저장·삭제·확인 창이 떠 있는 동안 (busy 가 화면에 반영되기 전의 연타도 막아요)
  const unsaved = useRef(new Set()).current // 아래 '준비할 일' 칸에 쓰던 것
  const dirty = Object.keys(form).some((k) => form[k] !== opened[k])
  const close = async () => {
    if (working.current) return
    if (!dirty && !unsaved.size) return onClose()
    working.current = true
    const ok = await askConfirm(DISCARD)
    working.current = false
    if (ok) onClose()
  }
  const changed = event && event.version !== openedVersion
  const lastStart = useRef(form.startDate) // 날짜를 치는 중간값(연도 일부 등)은 빼고 마지막으로 온전했던 시작 날짜
  const readOnly = event && !event.editable
  const set = (k) => (e) => setForm((f) => ({ ...f, [k]: e.target.type === 'checkbox' ? e.target.checked : e.target.value }))

  if (readOnly) {
    const start = new Date(event.startsAt)
    const end = new Date(event.endsAt)
    return (
      <UnsavedContext value={unsaved}>
      <Modal title={event.title} onClose={close}>
        <dl className="cal-ev-view">
          <dt>종류</dt><dd>{event.source === 'MEETING' ? '예약 회의' : typeOf(event.type).label}</dd>
          <dt>시간</dt>
          <dd>
            {event.allDay
              ? `${labelOf(keyOfDate(start))} ~ ${labelOf(keyOfDate(end))} 종일`
              : `${labelOf(keyOfDate(start))} ${timeOf(start)} ~ ${keyOfDate(start) === keyOfDate(end) ? '' : `${labelOf(keyOfDate(end))} `}${timeOf(end)}`}
          </dd>
          {event.location && <><dt>장소</dt><dd>{event.location}</dd></>}
          {event.description && <><dt>메모</dt><dd className="cal-ev-memo">{event.description}</dd></>}
          {event.createdByName && <><dt>만든 사람</dt><dd>{event.createdByName}</dd></>}
        </dl>
        <p className="hint muted">
          {event.source === 'MEETING' ? '예약 회의는 회의실에서 고칠 수 있어요.' : '일정은 만든 사람이나 팀장·관리자만 고칠 수 있어요.'}
        </p>
        {prep && <PrepTask event={event} {...prep} />}
      </Modal>
      </UnsavedContext>
    )
  }

  const submit = async (e) => {
    e.preventDefault()
    if (working.current) return
    if (!form.title.trim()) return setError('일정 제목을 입력해 주세요.')
    let startsAt
    let endsAt
    try {
      startsAt = form.allDay ? toInstant(form.startDate, '00:00') : toInstant(form.startDate, form.startTime)
      endsAt = form.allDay ? toInstant(form.endDate, '23:59') : toInstant(form.endDate, form.endTime)
    } catch (err) {
      return setError(err.message)
    }
    if (endsAt < startsAt) return setError('끝나는 때가 시작보다 앞이에요.')
    working.current = true
    setBusy(true)
    setError('')
    const result = await onSave({
      title: form.title.trim(),
      type: form.type,
      startsAt,
      endsAt,
      allDay: form.allDay,
      location: form.location.trim() || null,
      description: form.description.trim() || null,
      version: event?.version ?? null,
    }, event?.id)
    working.current = false
    setBusy(false)
    if (result !== true) setError(result || '저장하지 못했어요.')
  }

  const remove = async () => {
    if (working.current) return
    working.current = true
    if (!(await askConfirm({ title: '일정 삭제', description: `'${event.title}' 일정을 삭제하시겠습니까?`, confirmText: '삭제', danger: true }))) {
      working.current = false
      return
    }
    setBusy(true)
    const result = await onDelete(event.id, event.version)
    working.current = false
    setBusy(false)
    if (result !== true) setError(result || '삭제하지 못했어요.')
  }

  // 시작을 옮기면 끝도 같은 길이만큼 따라가요
  const moveStart = (k) => (e) => {
    const value = e.target.value
    const whole = k === 'startDate' && /^(19[7-9]\d|[2-9]\d{3})-\d\d-\d\d$/.test(value)
    const from = lastStart.current
    if (whole) lastStart.current = value
    setForm((f) => {
      const next = { ...f, [k]: value }
      // 시작 날짜를 바꾸면 끝 날짜도 같은 날수만큼 옮겨요. 끝이 시작보다 앞이 되면 시작 + 1시간
      if (k === 'startDate') {
        if (!whole) return next
        next.endDate = f.endDate && from ? addDays(f.endDate, daysBetween(from, value)) : value
        if (next.endDate < value) next.endDate = value
        if (!f.allDay && next.endDate === value && next.endTime <= next.startTime) {
          const end = new Date(parseKst(value, next.startTime) + 60 * 60 * 1000)
          if (Number.isFinite(end.getTime())) {
            next.endDate = keyOfDate(end)
            next.endTime = timeOf(end)
          }
        }
        return next
      }
      const before = parseKst(f.startDate, f.startTime)
      const after = parseKst(next.startDate, next.startTime)
      const end = parseKst(f.endDate, f.endTime)
      if (Number.isFinite(before) && Number.isFinite(after) && Number.isFinite(end)) {
        const moved = new Date(end + (after - before))
        next.endDate = keyOfDate(moved)
        next.endTime = timeOf(moved)
      }
      return next
    })
  }

  return (
    <UnsavedContext value={unsaved}>
    <Modal
      title={event ? '일정 수정' : '새 일정'}
      onClose={close}
      footer={(
        <>
          {event && <button type="button" className="btn btn-danger-solid cal-ev-delete" onClick={remove} disabled={busy}>삭제</button>}
          <button type="button" className="btn btn-secondary" onClick={close} disabled={busy}>취소</button>
          <button type="submit" form="cal-event-form" className="btn btn-primary" disabled={busy}>
            {busy ? '저장 중…' : event ? '저장' : '추가'}
          </button>
        </>
      )}
    >
      <form id="cal-event-form" className="cal-ev-form" onSubmit={submit}>
        <label className="field">
          <span>제목</span>
          <input value={form.title} onChange={set('title')} maxLength={200} placeholder="일정 제목" autoFocus />
        </label>
        <div className="cal-ev-types" role="radiogroup" aria-label="종류">
          {EVENT_TYPES.map((t) => (
            <label key={t.key} className={`cal-ev-type ${t.tone}${form.type === t.key ? ' is-on' : ''}`}>
              <input type="radio" name="cal-ev-type" value={t.key} checked={form.type === t.key} onChange={set('type')} />
              <i className="cal-swatch" aria-hidden="true" /> {t.label}
            </label>
          ))}
        </div>
        <label className="cal-ev-allday">
          <input type="checkbox" checked={form.allDay} onChange={set('allDay')} /> 종일
        </label>
        <div className={`cal-ev-when${form.allDay ? ' is-allday' : ''}`}>
          <span className="cal-ev-when-label">시작</span>
          <input type="date" className="cal-date-field" onClick={openPicker} value={form.startDate} onChange={moveStart('startDate')} aria-label="시작 날짜" required />
          {!form.allDay && <TimeField value={form.startTime} onChange={(value) => moveStart('startTime')({ target: { value } })} label="시작 시각" />}
          <span className="cal-ev-when-label">끝</span>
          <input type="date" className="cal-date-field" onClick={openPicker} value={form.endDate} onChange={set('endDate')} aria-label="끝 날짜" min={form.startDate} required />
          {!form.allDay && <TimeField value={form.endTime} onChange={(value) => setForm((f) => ({ ...f, endTime: value }))} label="끝 시각" />}
        </div>
        <label className="field">
          <span>장소 <small className="muted">(선택)</small></span>
          <input value={form.location} onChange={set('location')} maxLength={200} placeholder="장소" />
        </label>
        <label className="field">
          <span>메모 <small className="muted">(선택)</small></span>
          <textarea value={form.description} onChange={set('description')} maxLength={2000} rows={3}
            placeholder="메모" />
        </label>
        {error && <p className="hint bad" role="alert">{error}</p>}
        {changed && <p className="hint">지금 저장된 내용: {summary(event)}. 다시 저장하면 내가 쓴 내용으로 바뀌어요</p>}
      </form>
      {event && prep && <PrepTask event={event} {...prep} />}
    </Modal>
    </UnsavedContext>
  )
}

/** 일정 한 줄: 제목 · 12월 5일 09:00 ~ 10:00 · 장소 */
function summary(event) {
  const f = initial(null, event)
  const from = `${labelOf(f.startDate)}${f.allDay ? '' : ` ${f.startTime}`}`
  const to = [f.endDate !== f.startDate && labelOf(f.endDate), !f.allDay && f.endTime].filter(Boolean).join(' ')
  return [f.title, to ? `${from} ~ ${to}` : from, f.location].filter(Boolean).join(' · ')
}

/** 날짜 칸 어디를 눌러도 달력이 열려요 (달력 아이콘만이 아니라) */
function openPicker(e) {
  try {
    e.currentTarget.showPicker?.()
  } catch {
    // 이미 열려 있거나 지원하지 않는 브라우저면 원래대로 (아이콘을 누르거나 직접 입력)
  }
}

function initial(draft, event) {
  if (event) {
    const start = new Date(event.startsAt)
    const end = new Date(event.endsAt)
    return {
      title: event.title,
      type: event.type ?? 'ETC',
      allDay: event.allDay,
      startDate: keyOfDate(start),
      startTime: timeOf(start),
      endDate: keyOfDate(end),
      endTime: timeOf(end),
      location: event.location ?? '',
      description: event.description ?? '',
    }
  }
  const startMin = draft.startMin ?? 9 * 60
  const endMin = Math.min(startMin + 60, 23 * 60 + 59)
  const hm = (m) => `${String(Math.floor(m / 60)).padStart(2, '0')}:${String(m % 60).padStart(2, '0')}`
  return {
    title: '',
    type: draft.type ?? 'ETC',
    allDay: Boolean(draft.allDay),
    startDate: draft.dayKey,
    startTime: hm(startMin),
    endDate: draft.allDay ? addDays(draft.dayKey, 0) : draft.dayKey,
    endTime: hm(endMin),
    location: '',
    description: '',
  }
}

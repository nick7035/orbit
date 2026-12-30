import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../../api.js'
import Icon from '../../components/Icon.jsx'
import Modal from '../../components/Modal.jsx'
import { useAsk } from '../../components/AskDialog.jsx'
import { TripError } from './TripPage.jsx'
import ScheduleGrid from './ScheduleGrid.jsx'
import TripTimeField from './TripTimeField.jsx'
import TripKindField from './TripKindField.jsx'
import DayWeather, { useDayWeather } from './DayWeather.jsx'
import DurationField from './DurationField.jsx'
import {
  SCHEDULE_CHANGED, durationError, endTime, findOverlap, formatDateLabel, formatDuration, hhmm, kindText, nextStartTime,
  overlapMessage, sortDay, timeRange, todayKey, tripDays,
} from './tripCodes.js'
import { schedulePatch, undoPatch } from './planner/plannerLib.js'
import { menuScope, usePageMenu } from '../../components/AppContextMenu.jsx'
import { josa } from '../../josa.js'

/**
 * 여행 일정: 이 여행의 날짜별 동선과 시간표 (캘린더와 따로예요).
 * 보기 두 가지: 표(여행 날짜 × 30분 칸, ScheduleGrid — 빈 칸을 눌러 추가) / 목록(날짜 탭 + 타임라인). 고른 보기는 기억해요.
 * 모드 두 가지 (고른 모드도 기억해요):
 *   - 일정 보기: 일정을 누르면 장소·메모 같은 정보를 봐요. 완료 체크만 할 수 있어요 (여행 중에 하나씩 체크)
 *   - 일정 편집: 추가·수정·삭제, 표에서 끌어서 옮기기, 완료 체크
 * 여행 날짜(1일차~)와, 일정이 남아 있는 "기간 밖" 날짜를 보여요. 고른 일차(표에서는 누른 칸의 날)에 일정을 넣어요.
 * 순서는 시작 시간 순이에요 (시작 시간은 꼭 넣어요. 표의 "시간 미정" 줄에서 넣은 일정만 비워 둘 수 있어요). 시간 지나면 자동 완료를 켤 수 있어요.
 * 같은 시간대에 일정을 겹쳐 넣을 수 없어요 (체크인·체크아웃은 예외). 예전에 겹쳐 넣은 일정에는 "시간 겹침" 표시가 붙어요.
 */
const VIEW_KEY = 'orbit.trip.scheduleView'
/** 자동 완료가 켜져 있으면 화면을 켜 둔 동안 이 간격으로 다시 불러요 (서버가 끝난 일정을 완료로 바꿔요) */
const AUTO_REFRESH_MS = 60_000

function remember(key, value) {
  try {
    localStorage.setItem(key, value)
  } catch {
    // 기억하지 못해도 이번에는 바뀌어요
  }
}

/** 저장한 보기. 없으면 넓은 화면은 표, 좁은 화면(휴대폰)은 목록 */
function savedView() {
  try {
    const v = localStorage.getItem(VIEW_KEY)
    if (v === 'grid' || v === 'list') return v
  } catch {
    // 저장소를 못 쓰면 기본값
  }
  return window.matchMedia?.('(max-width: 720px)').matches ? 'list' : 'grid'
}

export default function ItineraryPage({ teamId, info }) {
  const [view, setViewState] = useState(savedView)
  const setView = (v) => {
    setViewState(v)
    remember(VIEW_KEY, v)
  }
  // 편집은 "일정 편집"을 눌렀을 때만 (다시 열면 보기부터)
  const [mode, setMode] = useState('view')
  const canEdit = mode === 'edit'
  const [viewing, setViewing] = useState(null) // 일정 보기 모드에서 누른 일정
  const [items, setItems] = useState(null)
  // 날짜 옆 날씨 아이콘 (예보가 있는 날만)
  const weather = useDayWeather(teamId)
  const [error, setError] = useState('')
  const [actionError, setActionError] = useState('')
  const [editing, setEditing] = useState(null) // null | {} (새 일정) | item
  const [autoDone, setAutoDone] = useState(!!info.autoDone)
  const [autoSaving, setAutoSaving] = useState(false)
  const dialog = useAsk()

  // 불러오기는 가장 늦게 시작한 요청의 응답만 받아요 (60초 새로고침 응답이 방금 한 수정을 덮지 않게)
  const seq = useRef(0)
  const loaded = useRef(false)
  const fetchItems = useCallback((quiet) => {
    const mine = ++seq.current
    api(`/api/teams/${teamId}/trip/schedule`)
      .then((list) => {
        if (mine !== seq.current) return
        loaded.current = true
        setItems(list)
      })
      .catch((e) => {
        if (mine !== seq.current || quiet) return
        // 이미 일정이 떠 있으면 화면을 지우지 말고 알림만 띄워요
        if (loaded.current) setActionError(e.message)
        else setError(e.message)
      })
  }, [teamId])
  const load = useCallback(() => {
    setError('')
    fetchItems(false)
  }, [fetchItems])
  useEffect(load, [load])
  // 지도·AI 추천에서 일정을 넣거나 고치면 다시 불러요
  useEffect(() => {
    window.addEventListener(SCHEDULE_CHANGED, load)
    return () => window.removeEventListener(SCHEDULE_CHANGED, load)
  }, [load])

  // 자동 완료: 1분마다, 그리고 다른 탭에 있다가 돌아왔을 때 다시 불러요 (조용히: 실패해도 화면은 그대로)
  useEffect(() => {
    if (!autoDone) return undefined
    const quiet = () => fetchItems(true)
    const timer = window.setInterval(() => { if (!document.hidden) quiet() }, AUTO_REFRESH_MS)
    const onVisible = () => { if (!document.hidden) quiet() }
    document.addEventListener('visibilitychange', onVisible)
    return () => {
      window.clearInterval(timer)
      document.removeEventListener('visibilitychange', onVisible)
    }
  }, [autoDone, fetchItems])

  const toggleAuto = () => {
    const next = !autoDone
    setAutoSaving(true)
    setActionError('')
    api(`/api/teams/${teamId}/trip/auto-done`, { method: 'PUT', body: JSON.stringify({ enabled: next }) })
      .then((i) => {
        setAutoDone(!!i.autoDone)
        load()
      })
      .catch((e) => setActionError(e.message))
      .finally(() => setAutoSaving(false))
  }

  // 여행 날짜 + 일정이 남아 있는 기간 밖 날짜 (옮기거나 지울 수 있게). 여행 날짜가 없으면 일정이 있는 날짜로
  const trip = useMemo(() => tripDays(info), [info])
  const days = useMemo(() => [...new Set([...trip, ...(items ?? []).map((i) => i.day)])].sort(), [trip, items])
  const isOutside = (d) => trip.length > 0 && !trip.includes(d)

  const [day, setDay] = useState(null)
  const selected = day && days.includes(day) ? day : pickDefaultDay(days, trip)
  const dayItems = useMemo(() => sortDay((items ?? []).filter((i) => i.day === selected)), [items, selected])
  // 시간이 겹친 일정 (예전에 넣은 것). 모든 날짜를 봐요 (표 보기는 여러 날을 한 번에 보여서)
  const clashIds = useMemo(() => {
    const all = items ?? []
    return new Set(all.filter((i) => findOverlap(all.filter((o) => o.day === i.day), i)).map((i) => i.id))
  }, [items])

  const run = async (promise) => {
    setActionError('')
    try {
      await promise
      load()
      return true
    } catch (e) {
      load()
      setActionError(e.message)
      return false
    }
  }
  /** 화면은 바로 바꾸고, 저장에 실패하면 되돌려요 (먼저 나간 불러오기 응답이 되돌리지 않게 무효로 해요) */
  const change = async (item, patch, request) => {
    seq.current += 1
    setItems((prev) => prev.map((i) => (i.id === item.id ? { ...i, ...patch } : i)))
    if (!(await run(request))) setItems((prev) => undoPatch(prev, item, patch))
  }

  /** 표에서 끌어 옮기기: 날짜·시작 시간만 바꿔요 (겹치면 되돌려요) */
  const moveTo = (item, newDay, startTime) => {
    const moved = { ...item, day: newDay, startTime }
    const clash = findOverlap((items ?? []).filter((i) => i.day === newDay), moved)
    if (clash) {
      setActionError(`옮기지 못했어요. ${overlapMessage(moved, clash)}`)
      return
    }
    const patch = { day: newDay, startTime }
    change(item, patch, api(`/api/teams/${teamId}/trip/schedule/${item.id}`, { method: 'PATCH', body: JSON.stringify(schedulePatch(item, patch)) }))
  }

  const toggleDone = (item) => {
    const patch = { done: !item.done }
    change(item, patch, api(`/api/teams/${teamId}/trip/schedule/${item.id}/done`, { method: 'PATCH', body: JSON.stringify(patch) }))
  }

  /** 지웠으면(확인을 눌렀으면) true */
  const remove = async (item) => {
    const description = info?.favoriteReady && item.placeId
      ? `"${item.title}" 일정이 사라져요. 지도에서도 빠지지만, 즐겨찾기했거나 다른 일정에 넣은 장소는 남아요.`
      : `"${item.title}" 일정이 사라져요.`
    const ok = await dialog.confirm({ title: '일정을 지울까요?', description, danger: true, confirmText: '지우기' })
    if (ok) run(api(`/api/teams/${teamId}/trip/schedule/${item.id}`, { method: 'DELETE' }))
    return ok
  }

  // 새 일정은 기간 밖에 만들지 않아요
  const addOn = (d) => setEditing({ day: (isOutside(d) ? pickDefaultDay(trip, trip) : d) ?? todayKey() })
  usePageMenu(() => {
    if (!items) return null
    const at = days.indexOf(selected)
    return {
      title: '여행 일정',
      items: [
        canEdit
          ? { key: 'it-add', label: '일정 추가', icon: 'plus', onSelect: () => addOn(selected) }
          : { key: 'it-edit', label: '일정 편집 모드로', icon: 'edit', onSelect: () => setMode('edit') },
        days.length > 1 && { key: 'it-prev', label: '이전 날 보기', icon: 'chevronLeft', disabled: at <= 0, onSelect: () => setDay(days[at - 1]) },
        days.length > 1 && { key: 'it-next', label: '다음 날 보기', icon: 'chevron', disabled: at >= days.length - 1, onSelect: () => setDay(days[at + 1]) },
      ],
    }
  })

  if (error) return <TripError message={error} onRetry={load} />
  if (!items) return <p className="muted">일정을 불러오는 중…</p>

  const doneCount = dayItems.filter((i) => i.done).length

  return (
    <>
      <header className="trip-head">
        <div>
          <Link className="link-button" to={`/teams/${teamId}/itinerary`}><Icon name="arrowLeft" size={13} /> 여행 계획으로</Link>
          <h1 className="title">시간표</h1>
          <p className="muted small">
            {info.destination ? `${info.destination} · ` : ''}
            {info.startDate ? `${formatDateLabel(info.startDate)} ~ ${formatDateLabel(info.endDate ?? info.startDate)}` : '여행 날짜를 정하면 날짜별로 나눠 보여요'}
          </p>
        </div>
        <div className="trip-head-actions">
          {info.autoDoneReady && (
            <label className={`trip-switch${info.canEdit ? '' : ' is-locked'}`}
              title={info.canEdit
                ? '일정 끝 시간(시작 + 소요 시간)이 지나면 완료로 바꿔요. 시간이 없는 일정은 그날이 지나면. 직접 푼 일정은 다시 체크하지 않아요.'
                : '리더·관리자만 바꿀 수 있어요'}>
              <input type="checkbox" role="switch" checked={autoDone} disabled={!info.canEdit || autoSaving} onChange={toggleAuto} />
              <span className="trip-switch-track" aria-hidden="true"><span /></span>
              <span className="trip-switch-text">시간 지나면 자동 완료</span>
            </label>
          )}
          <button type="button" className={`btn ${canEdit ? 'btn-primary trip-edit-on' : 'btn-secondary'}`} aria-pressed={canEdit}
            onClick={() => setMode(canEdit ? 'view' : 'edit')}
            title={canEdit ? '편집을 마치고 보기로 돌아가요' : '추가·수정·삭제, 끌어서 옮기기'}>
            <Icon name={canEdit ? 'check' : 'edit'} size={14} /> {canEdit ? '편집 마치기' : '일정 편집'}
          </button>
          <div className="seg" role="tablist" aria-label="보기">
            <button type="button" role="tab" className={`seg-btn${view === 'grid' ? ' is-on' : ''}`} aria-selected={view === 'grid'}
              onClick={() => setView('grid')}>
              <Icon name="grid" size={14} /> 표
            </button>
            <button type="button" role="tab" className={`seg-btn${view === 'list' ? ' is-on' : ''}`} aria-selected={view === 'list'}
              onClick={() => setView('list')}>
              <Icon name="timeline" size={14} /> 목록
            </button>
          </div>
          {canEdit && (
            <button type="button" className="btn btn-primary" onClick={() => addOn(selected)}>
              <Icon name="plus" size={15} /> 일정 추가
            </button>
          )}
        </div>
      </header>

      {!info.startDate && (
        <p className="trip-note">
          여행 날짜가 없어요. {info.canEdit && <Link to={`/teams/${teamId}/settings?tab=trip`}>여행 날짜 설정</Link>}
        </p>
      )}

      {actionError && view === 'grid' && <p className="error-banner" role="alert">{actionError}</p>}

      {view === 'grid' && days.length > 0 && (
        <section className="sheet trip-grid-sheet">
          <ScheduleGrid info={info} items={items} days={days} clashIds={clashIds} mode={mode}
            rememberKey={`orbit.trip.openDay.${teamId}`} weather={weather}
            onOpen={setViewing}
            onAdd={(d, time) => setEditing({ day: d, startTime: time, presetTime: true })}
            onEdit={setEditing} onMove={moveTo} onToggleDone={toggleDone} onRemove={remove} />
          <p className="muted small trip-grid-hint">
            {canEdit
              ? '빈 칸을 누르면 그 시간에 일정을 넣어요. 일정을 누르면 고치고, 끌면 다른 시간·다른 날로 옮겨요.'
              : days.length >= 5
                ? '날짜나 일정을 누르면 그날이 펼쳐져요. 펼친 날의 일정을 누르면 장소와 시간을 볼 수 있어요.'
                : '일정을 누르면 장소와 시간을 볼 수 있어요. 추가하거나 고치려면 위에서 "일정 편집"을 눌러 주세요.'}
          </p>
        </section>
      )}

      {view === 'list' && days.length > 0 && (
        <nav className="trip-days" aria-label="날짜">
          {days.map((d) => {
            const count = items.filter((it) => it.day === d).length
            const inTrip = trip.indexOf(d)
            return (
              <button key={d} type="button" className={`trip-day${d === selected ? ' is-on' : ''}`}
                aria-pressed={d === selected} onClick={() => setDay(d)}
                ref={menuScope(() => ({
                  title: formatDateLabel(d),
                  items: [
                    { key: 'day-open', label: '이 날 보기', icon: 'eye', disabled: d === selected, onSelect: () => setDay(d) },
                    canEdit && !isOutside(d) && { key: 'day-add', label: '이 날에 일정 추가', icon: 'plus', onSelect: () => addOn(d) },
                  ],
                }))}>
                {inTrip >= 0 && <span className="trip-day-n">{inTrip + 1}일차</span>}
                {isOutside(d) && <span className="trip-day-n">기간 밖</span>}
                <span className="trip-day-date">{formatDateLabel(d)} <DayWeather forecast={weather.get(d)} /></span>
                <span className="trip-day-count num">{count ? `${count}개` : '비어 있음'}</span>
              </button>
            )
          })}
        </nav>
      )}

      {actionError && view === 'list' && <p className="error-banner" role="alert">{actionError}</p>}

      {(view === 'list' || days.length === 0) && (
      <section className="sheet trip-timeline-sheet">
        {selected && (
          <div className="trip-sheet-head">
            <h2>{formatDateLabel(selected)} <DayWeather forecast={weather.get(selected)} size={22} /></h2>
            {dayItems.length > 0 && <span className="pill num">{doneCount}/{dayItems.length} 완료</span>}
          </div>
        )}
        {dayItems.length === 0 ? (
          <div className="trip-empty">
            <p>{selected ? '이 날은 아직 일정이 없어요' : '아직 일정이 없어요'}</p>
            <button type="button" className="btn btn-secondary btn-sm" onClick={() => {
              setMode('edit')
              addOn(selected)
            }}>
              <Icon name="plus" size={14} /> 첫 일정 넣기
            </button>
          </div>
        ) : (
          <ol className="trip-timeline">
            {dayItems.map((item) => {
              return (
              <li key={item.id} className={`trip-stop${item.done ? ' is-done' : ''}${canEdit ? '' : ' is-readonly'}`}
                ref={menuScope(() => ({
                  title: item.title,
                  items: !canEdit ? [
                    { key: 'stop-done', label: item.done ? '완료 취소' : '완료로 표시', icon: 'checkCircle', onSelect: () => toggleDone(item) },
                    { key: 'stop-edit-mode', label: '일정 편집 모드로', icon: 'edit', onSelect: () => setMode('edit') },
                  ] : [
                    { key: 'stop-edit', label: '일정 수정', icon: 'edit', onSelect: () => setEditing(item) },
                    { key: 'stop-done', label: item.done ? '완료 취소' : '완료로 표시', icon: 'checkCircle', onSelect: () => toggleDone(item) },
                    { divider: true },
                    !isOutside(selected) && { key: 'stop-add', label: '이 날에 일정 추가', icon: 'plus', onSelect: () => addOn(selected) },
                    { key: 'stop-del', label: '일정 지우기', icon: 'trash', danger: true, onSelect: () => remove(item) },
                  ],
                }))}>
                <div className="trip-stop-time num">
                  <strong>{hhmm(item.startTime) || '—'}</strong>
                  {item.durationMinutes > 0 && item.startTime && <span>~{endTime(hhmm(item.startTime), item.durationMinutes)}</span>}
                </div>
                <div className="trip-stop-rail" aria-hidden="true"><span /></div>
                <div className="trip-stop-body">
                  <div className="trip-stop-title">
                    <label className="trip-check">
                      <input type="checkbox" checked={item.done} onChange={() => toggleDone(item)} aria-label={`${item.title} 완료`} />
                    </label>
                    <strong>{item.title}</strong>
                    {kindText(item) && <span className={`pill${item.kind !== 'NORMAL' ? ' accent' : ''}`}>{kindText(item)}</span>}
                    {item.done && item.autoChecked && <span className="pill trip-auto-pill" title="시간이 지나서 자동으로 완료됐어요">자동 완료</span>}
                    {clashIds.has(item.id) && (
                      <span className="pill warn" title="같은 시간대에 다른 일정이 있어요. 시간을 바꾸거나 한 일정으로 합쳐 주세요">시간 겹침</span>
                    )}
                  </div>
                  <div className="trip-stop-meta">
                    {item.placeName && <span><Icon name="pin" size={13} /> {item.placeName}</span>}
                    {item.durationMinutes > 0 && <span><Icon name="clock" size={13} /> {formatDuration(item.durationMinutes)}</span>}
                  </div>
                  {item.memo && <p className="trip-stop-memo">{item.memo}</p>}
                </div>
                {canEdit && (
                <div className="trip-stop-actions">
                  <button type="button" className="icon-btn" aria-label="수정" title="수정" onClick={() => setEditing(item)}>
                    <Icon name="edit" size={15} />
                  </button>
                  <button type="button" className="icon-btn" aria-label="삭제" title="삭제" onClick={() => remove(item)}>
                    <Icon name="trash" size={15} />
                  </button>
                </div>
                )}
              </li>
              )
            })}
          </ol>
        )}
      </section>
      )}

      {viewing && (
        <ScheduleInfo item={items.find((i) => i.id === viewing.id) ?? viewing} info={info} clash={clashIds.has(viewing.id)}
          onClose={() => setViewing(null)}
          onToggleDone={toggleDone}
          onEditMode={() => {
            setViewing(null)
            setMode('edit')
            setEditing(items.find((i) => i.id === viewing.id) ?? viewing) // 열어 둔 사이 바뀐 값으로
          }} />
      )}

      {editing && (
        <ScheduleDialog
          teamId={teamId}
          item={editing}
          days={tripDays(info)}
          items={items}
          onClose={() => setEditing(null)}
          onDelete={async (item) => {
            if (await remove(item)) setEditing(null)
          }}
          onSaved={(saved) => {
            setEditing(null)
            setDay(saved.day)
            load()
          }}
          onAdded={(saved) => {
            setDay(saved.day)
            load()
          }}
        />
      )}
      {dialog.node}
    </>
  )
}

/** "1일차 · 12월 20일 (토)" (여행 날짜가 없으면 날짜만) */
function dayName(day, days) {
  const i = days.indexOf(day)
  return i >= 0 ? `${i + 1}일차 · ${formatDateLabel(day)}` : formatDateLabel(day)
}

/** 직접 입력한 종류 → 서버 kind (숙소 체크인·체크아웃만 따로, 나머지는 보통 일정) */
function kindOf(label, before) {
  const text = label.trim()
  if (text === '숙소 체크인') return 'CHECK_IN'
  if (text === '숙소 체크아웃') return 'CHECK_OUT'
  return before && before !== 'NORMAL' && text === kindText({ kind: before }) ? before : 'NORMAL'
}

function pickDefaultDay(days, trip) {
  if (!days.length) return null
  const today = todayKey()
  return days.includes(today) ? today : (trip[0] ?? days[0])
}

/**
 * 일정 추가·수정 창.
 * - 새 일정의 시작 시간은 그날 마지막 일정이 끝나는 시각으로 미리 채워요 (직접 바꾸면 그대로 둬요)
 * - 소요 시간은 버튼으로 골라요 (안 정함 · 30분 ~ 3시간 · 직접 입력)
 * - 일정 이름·종류·시작 시간·장소는 꼭 넣어요. 종류는 직접 적거나 ▾ 에서 골라요 (메모 칸은 없어요. 예전 메모는 그대로 둬요)
 * - 새 일정은 고른 일차(표에서는 누른 칸의 날)에 넣어요. 날짜는 바꿀 수 없어요
 * - "저장하고 하나 더": 창을 닫지 않고 다음 일정을 이어서 넣어요 (시작 시간은 방금 넣은 일정 뒤로)
 * 지도 화면의 동선 목록에서도 이 창으로 고쳐요 (items·onAdded·onDelete 는 없어도 돼요)
 */
export function ScheduleDialog({ teamId, item, days, items, onClose, onSaved, onAdded, onDelete }) {
  const isNew = !item.id
  // 이 창에서 "하나 더"로 넣은 일정 (목록을 다시 받기 전에도 시간 제안·겹침 확인에 써요)
  const [added, setAdded] = useState([])
  const sameDay = (d, extra = added) => {
    const all = [...(items ?? []), ...extra.filter((a) => !(items ?? []).some((i) => i.id === a.id))]
    return all.filter((i) => i.day === d)
  }
  const blank = (d, extra) => ({
    day: d,
    startTime: nextStartTime(sameDay(d, extra)),
    durationMinutes: 60,
    title: '',
    placeName: '',
    kindLabel: '',
    memo: '',
  })
  const [first, setFirst] = useState(() => (isNew ? {
    ...blank(item.day ?? ''),
    // 이름을 적고 연 창이면 그 이름으로 (여행 계획의 "그대로 넣기")
    ...(item.title ? { title: item.title, placeName: item.placeName ?? '', kindLabel: item.kindLabel ?? '' } : {}),
    // 표에서 칸을 눌러 열었으면 그 시간 (시간 미정 칸이면 비워요)
    ...(item.presetTime ? { startTime: item.startTime ?? '' } : {}),
  } : {
    day: item.day ?? '',
    startTime: hhmm(item.startTime),
    durationMinutes: item.durationMinutes ?? null,
    title: item.title ?? '',
    placeName: item.placeName ?? '',
    kindLabel: kindText(item) ?? '',
    memo: item.memo ?? '',
  }))
  const [form, setForm] = useState(first)
  // 처음 값과 다른 칸: 고칠 때는 이 칸만 보내고, 하나라도 있으면 닫기 전에 물어봐요
  const changedKeys = Object.keys(form).filter((k) => String(form[k] ?? '').trim() !== String(first[k] ?? '').trim())
  // 시작 시간을 직접 고쳤는지 (고쳤으면 날짜를 바꿔도 제안 시간으로 덮지 않아요)
  const [timeTouched, setTimeTouched] = useState(!isNew || !!item.presetTime)
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const titleRef = useRef(null)

  const set = (key) => (e) => setForm({ ...form, [key]: e.target.value })
  const changeDay = (e) => {
    const d = e.target.value
    setForm({ ...form, day: d, startTime: isNew && !timeTouched ? nextStartTime(sameDay(d)) : form.startTime })
  }
  const changeTime = (v) => {
    setTimeTouched(true)
    setForm((f) => ({ ...f, startTime: v }))
  }
  // 새 일정은 고른 날에 넣어요 (여행 날짜 안일 때)
  const fixedDay = isNew && days.includes(form.day)
  // 표의 "시간 미정" 줄에서 열었거나 원래 시간 없는 일정이면 시작 시간을 비워 둘 수 있어요
  const untimedOk = isNew ? !!item.presetTime && !item.startTime : !item.startTime

  const missing = [
    !form.title.trim() && '일정 이름',
    !form.kindLabel.trim() && '종류',
    !form.day && '날짜',
    !form.startTime && !untimedOk && '시작 시간',
    !form.placeName.trim() && '장소',
  ].filter(Boolean)
  const badDuration = durationError(form.durationMinutes)

  const save = async (keepOpen) => {
    if (saving || missing.length || badDuration) return
    setError('')
    setNotice('')
    const body = {
      ...form,
      kindLabel: form.kindLabel.trim(),
      kind: kindOf(form.kindLabel, item.kind),
      startTime: form.startTime || null,
      durationMinutes: form.durationMinutes === '' || form.durationMinutes == null ? null : Number(form.durationMinutes),
      // 장소 이름을 고쳤으면 예전 장소 연결은 끊어요 (지도·삭제 연동이 엉뚱한 장소를 가리키지 않게)
      placeId: item.placeId && form.placeName.trim() === (item.placeName ?? '').trim() ? item.placeId : null,
    }
    if (!isNew && !changedKeys.length) {
      onSaved(item)
      return
    }
    // 겹치는지 먼저 봐요 (서버도 한 번 더 막아요). 예전부터 겹쳐 있던 일정도 이름·장소는 고칠 수 있어요
    const timing = isNew || changedKeys.some((k) => ['day', 'startTime', 'durationMinutes', 'kindLabel'].includes(k))
    const clash = timing && findOverlap(sameDay(body.day), { ...body, id: item.id })
    if (clash) {
      setError(overlapMessage(body, clash))
      return
    }
    setSaving(true)
    try {
      // 고칠 때는 바꾼 칸만 보내요. 창을 연 사이 팀원이 바꾼 다른 칸을 옛 값으로 덮지 않게
      const patch = Object.fromEntries(changedKeys.map((k) => [k, body[k]]))
      if ('placeName' in patch) patch.placeId = body.placeId
      if ('kindLabel' in patch) patch.kind = body.kind
      const saved = await (isNew
        ? api(`/api/teams/${teamId}/trip/schedule`, { method: 'POST', body: JSON.stringify(body) })
        : api(`/api/teams/${teamId}/trip/schedule/${item.id}`, { method: 'PATCH', body: JSON.stringify(schedulePatch(item, patch)) }))
      if (!keepOpen) {
        onSaved(saved)
        return
      }
      const nextAdded = [...added, saved]
      setAdded(nextAdded)
      // 날짜와 소요 시간은 그대로, 시작 시간은 방금 넣은 일정이 끝나는 시각 (시간 없이 넣었으면 그날 마지막 일정 뒤)
      const next = { ...blank(saved.day, nextAdded), startTime: afterOf(saved) ?? nextStartTime(sameDay(saved.day, nextAdded)),
        durationMinutes: form.durationMinutes, kindLabel: form.kindLabel }
      setFirst(next)
      setForm(next)
      setTimeTouched(false)
      setNotice(`${josa(`"${saved.title}"`, '을', '를')} 넣었어요. 다음 일정을 이어서 넣어 주세요.`)
      onAdded?.(saved)
      titleRef.current?.focus()
    } catch (err) {
      setError(err.message)
    } finally {
      setSaving(false)
    }
  }

  const submit = (e) => {
    e.preventDefault()
    save(false)
  }

  const canSave = !saving && missing.length === 0 && !badDuration

  return (
    <Modal title={isNew ? '일정 추가' : '일정 수정'} onClose={onClose} width={520} dirty={changedKeys.length > 0}
      footer={(
        <>
          {missing.length > 0 && <span className="muted small trip-dialog-hint">{josa(missing.join('·'), '을', '를')} 넣어 주세요</span>}
          {!isNew && onDelete && (
            <button type="button" className="btn btn-danger-solid trip-dialog-delete" disabled={saving} onClick={() => onDelete(item)}>
              <Icon name="trash" size={14} /> 삭제
            </button>
          )}
          <button type="button" className="btn btn-secondary" onClick={onClose}>{added.length ? '닫기' : '취소'}</button>
          {isNew && (
            <button type="button" className="btn btn-secondary" disabled={!canSave} onClick={() => save(true)}>
              저장하고 하나 더
            </button>
          )}
          <button type="submit" form="trip-schedule-form" className="btn btn-primary" disabled={!canSave}>
            {saving ? '저장하는 중…' : '저장'}
          </button>
        </>
      )}>
      <form id="trip-schedule-form" className="trip-form" onSubmit={submit}>
        {notice && <p className="good small trip-wide" aria-live="polite">{notice}</p>}
        <label className="field trip-wide">
          <span>일정 이름 <em className="trip-req">필수</em></span>
          <input ref={titleRef} value={form.title} onChange={set('title')} maxLength={100} placeholder="일정 이름" required />
        </label>
        <label className="field">
          <span>날짜{!fixedDay && <> <em className="trip-req">필수</em></>}</span>
          {fixedDay ? (
            <span className="trip-fixed-day">{dayName(form.day, days)}</span>
          ) : days.length ? (
            <select value={form.day} onChange={changeDay}>
              {!days.includes(form.day) && form.day && <option value={form.day}>{formatDateLabel(form.day)} (기간 밖)</option>}
              {days.map((d, i) => <option key={d} value={d}>{i + 1}일차 · {formatDateLabel(d)}</option>)}
            </select>
          ) : (
            <input type="date" value={form.day} onChange={changeDay} required />
          )}
        </label>
        <div className="field">
          <span>시작 시간 {untimedOk ? <span className="muted small">(비우면 시간 미정)</span> : <em className="trip-req">필수</em>}</span>
          <TripTimeField label="시작 시간" value={form.startTime} onChange={changeTime} optional={untimedOk} />
        </div>
        <div className="field">
          <span>종류 <em className="trip-req">필수</em></span>
          <TripKindField value={form.kindLabel} onChange={(v) => setForm((f) => ({ ...f, kindLabel: v }))} />
        </div>
        <DurationField value={form.durationMinutes} startTime={form.startTime} onChange={(v) => setForm((f) => ({ ...f, durationMinutes: v }))} />
        <label className="field trip-wide">
          <span>장소 <em className="trip-req">필수</em></span>
          <input value={form.placeName} onChange={set('placeName')} maxLength={120} placeholder="장소 이름" />
        </label>
        {error && <p className="bad small trip-wide" role="alert">{error}</p>}
      </form>
    </Modal>
  )
}

/** 이 일정이 끝나는 시각 'HH:MM' (소요 시간이 없으면 시작 + 1시간). 시간이 없거나 자정을 넘기면 null */
function afterOf(saved) {
  if (!saved.startTime) return null
  const end = endTime(hhmm(saved.startTime), saved.durationMinutes > 0 ? saved.durationMinutes : 60)
  return end && end !== '다음 날' ? end : null
}

/** 일정 보기 모드에서 누른 일정의 정보 (읽기만) */
function ScheduleInfo({ item, info, clash, onClose, onEditMode, onToggleDone }) {
  const n = tripDays(info).indexOf(item.day)
  return (
    <Modal title={item.title} onClose={onClose} width={440}
      footer={(
        <>
          <button type="button" className="btn btn-secondary" onClick={onEditMode}>
            <Icon name="edit" size={14} /> 고치기
          </button>
          <button type="button" className="btn btn-secondary" onClick={() => onToggleDone(item)}>
            <Icon name="checkCircle" size={14} /> {item.done ? '완료 취소' : '완료로 표시'}
          </button>
          <button type="button" className="btn btn-primary" onClick={onClose}>닫기</button>
        </>
      )}>
      <dl className="trip-info">
        <dt>날짜</dt>
        <dd>{n >= 0 ? `${n + 1}일차 · ` : ''}{formatDateLabel(item.day)}</dd>
        <dt>시간</dt>
        <dd className="num">
          {item.startTime ? timeRange(item) : '시간 미정'}
          {item.durationMinutes > 0 && <span className="muted"> ({formatDuration(item.durationMinutes)})</span>}
          {clash && <span className="pill warn">시간 겹침</span>}
        </dd>
        {kindText(item) && (
          <>
            <dt>종류</dt>
            <dd>{kindText(item)}</dd>
          </>
        )}
        {item.placeName && (
          <>
            <dt>장소</dt>
            <dd><Icon name="pin" size={13} /> {item.placeName}</dd>
          </>
        )}
        {item.memo && (
          <>
            <dt>메모</dt>
            <dd className="trip-info-memo">{item.memo}</dd>
          </>
        )}
        {item.done && (
          <>
            <dt>상태</dt>
            <dd><span className="pill good">완료</span></dd>
          </>
        )}
      </dl>
    </Modal>
  )
}

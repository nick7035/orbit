import { useEffect, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { api } from '../../api.js'
import Avatar from '../../components/Avatar.jsx'
import Icon from '../../components/Icon.jsx'
import { visibleMenus } from '../../teamMenus.js'
import { TripError, useTripBase } from './TripPage.jsx'
import { DEFAULT_LAYOUT, TRIP_WIDGETS, WIDTHS, useTripDashLayout } from './tripDashLayout.js'
import { BudgetSheet } from './ExpensesPage.jsx'
import TripWeatherCard from './TripWeatherCard.jsx'
import { SCHEDULE_CHANGED, SCHEDULE_KINDS, endTime, formatDateLabel, formatWon, hhmm, labelOf } from './tripCodes.js'
import './trip.css'
import { menuScope, usePageMenu } from '../../components/AppContextMenu.jsx'

/**
 * 여행 팀의 "팀 현황" 자리 (홈 대시보드). 위젯으로 나뉘어 있고, 사람마다 "대시보드 꾸미기"로 순서·크기·숨기기를 바꿀 수 있어요.
 * 보여 주는 숫자는 모두 팀이 직접 넣은 값이에요.
 */
export default function TripDashboard({ team }) {
  const { data, error, reload } = useTripBase(team.id)
  const navigate = useNavigate()
  // 다른 화면(지도·AI 추천)에서 일정을 바꾸면 가까운 일정도 다시 불러요
  useEffect(() => {
    window.addEventListener(SCHEDULE_CHANGED, reload)
    return () => window.removeEventListener(SCHEDULE_CHANGED, reload)
  }, [reload])
  usePageMenu(() => {
    const shown = new Set(visibleMenus(team).map((m) => m.key))
    const go = (key, label, icon) => shown.has(key) && { key: `td-${key}`, label, icon, onSelect: () => navigate(`/teams/${team.id}/${key}`) }
    return {
      title: team.name,
      items: [
        go('itinerary', '여행 일정', 'calendar'),
        go('places', '장소 찾기', 'search'),
        go('map', '지도', 'map-pin'),
        go('expenses', '여행 경비', 'chart'),
        go('packing', '준비물', 'checklist'),
        go('favorites', '즐겨찾기', 'star'),
        { divider: true },
        data?.info.canEdit && { key: 'td-info', label: '여행 정보 고치기', icon: 'edit', onSelect: () => navigate(`/teams/${team.id}/settings?tab=trip`) },
        !team.archivedAt && { key: 'td-invite', label: '친구 초대하기', icon: 'users', onSelect: () => navigate(`/teams/${team.id}/settings?tab=invites`) },
      ],
    }
  })

  const [layout, saveLayout, resetLayout] = useTripDashLayout(team.id)
  const [draft, setDraft] = useState(null) // 꾸미는 중인 배치 (완료를 눌러야 저장돼요)
  const [dragId, setDragId] = useState(null)
  const [overId, setOverId] = useState(null)
  const editing = draft != null

  if (error) return <TripError message={error} onRetry={reload} />
  if (!data) return <p className="muted">여행 정보를 불러오는 중…</p>

  const { info } = data
  const base = `/teams/${team.id}`
  const on = new Set(visibleMenus(team).map((m) => m.key))
  const budget = { budget: info.budget, total: data.spent, remaining: info.budget - data.spent }

  // 이 팀에서 쓸 수 있는 위젯 (메뉴를 끈 기능은 빼요)
  const available = (id) => id !== 'photos' || on.has('photos')

  const render = {
    hero: () => (
      <section className={`trip-hero${info.coverUrl ? ' has-photo' : ''}`}
        style={info.coverUrl ? { backgroundImage: `url(${info.coverUrl})` } : undefined}>
        <div className="trip-hero-inner">
          <span className="trip-hero-team">{team.name}</span>
          <h1>{info.destination || '여행지를 정해 주세요'}</h1>
          <p className="trip-hero-dates num">
            {info.startDate
              ? `${formatDateLabel(info.startDate)} – ${formatDateLabel(info.endDate ?? info.startDate)}${data.tripDays ? ` · ${data.tripDays - 1}박 ${data.tripDays}일` : ''}`
              : '여행 날짜 미정'}
            {info.regionLabel && ` · ${info.regionLabel}`}
          </p>
          <div className="trip-hero-row">
            <PhaseBadge phase={data.phase} days={data.days} />
            <span className="trip-hero-line">{phaseLine(data.phase, data.days)}</span>
            {info.canEdit && (
              <Link className="btn btn-sm trip-hero-btn" to={`${base}/settings?tab=trip`}>
                <Icon name="edit" size={14} /> 여행 정보
              </Link>
            )}
          </div>
        </div>
      </section>
    ),
    ready: () => <ReadyCard data={data} base={base} on={on} archived={!!team.archivedAt} />,
    statPlan: () => (
      <Stat tone="sky" to={on.has('itinerary') && `${base}/itinerary`} label="일정" value={`${data.scheduleCount}개`}
        sub={data.scheduleCount ? `${data.scheduleDone}개 완료` : '아직 없어요'} icon="timeline"
        pct={data.scheduleCount ? data.scheduleDone / data.scheduleCount : null} />
    ),
    statPlace: () => (
      <Stat tone="sun" to={on.has('favorites') && `${base}/favorites`} label="저장한 장소" value={`${data.placeCount}곳`}
        sub={data.placeCount ? '즐겨찾기에서 보기' : '장소 찾기에서 저장해요'} icon="star" />
    ),
    statMoney: () => (
      <Stat tone="mint" to={on.has('expenses') && `${base}/expenses`} label="쓴 돈" value={formatWon(data.spent)}
        sub={info.budget ? `예산 ${formatWon(info.budget)}` : '예산 미정'} icon="chart"
        pct={info.budget ? data.spent / info.budget : null} over={info.budget > 0 && data.spent > info.budget} />
    ),
    statPack: () => (
      <Stat tone="rose" to={on.has('packing') && `${base}/packing`} label="준비물" value={`${data.packingDone}/${data.packingTotal}`}
        sub={data.packingTotal ? `${Math.round((data.packingDone / data.packingTotal) * 100)}% 챙김` : '목록 없음'} icon="checklist"
        pct={data.packingTotal ? data.packingDone / data.packingTotal : null} />
    ),
    upcoming: () => (
      <section className="sheet trip-upcoming">
        <div className="trip-sheet-head">
          <h2>{data.upcomingDay ? `${data.phase === 'DURING' ? '오늘' : '다가오는'} 일정 · ${formatDateLabel(data.upcomingDay)}` : '일정'}</h2>
          {on.has('itinerary') && <Link className="link-button" to={`${base}/itinerary`}>전체 보기</Link>}
        </div>
        {data.upcoming.length === 0 ? (
          <div className="trip-empty">
            <p>아직 짠 일정이 없어요</p>
            {on.has('itinerary') && <Link className="btn btn-secondary btn-sm" to={`${base}/itinerary`}>일정 짜기</Link>}
          </div>
        ) : (
          <ol className="trip-mini-list">
            {data.upcoming.map((s) => (
              <li key={s.id} className={s.done ? 'is-done' : ''}
                ref={menuScope(() => ({
                  title: s.title,
                  items: [{ key: 'td-stop', label: '여행 일정에서 보기', icon: 'calendar', onSelect: () => navigate(`${base}/itinerary`) }],
                }))}>
                <span className="num trip-mini-time">{hhmm(s.startTime) || '—'}</span>
                <span className="trip-mini-main">
                  <strong>{s.title}</strong>
                  <small className="muted">
                    {[s.placeName, s.durationMinutes > 0 && s.startTime ? `~${endTime(hhmm(s.startTime), s.durationMinutes)}` : null]
                      .filter(Boolean).join(' · ')}
                  </small>
                </span>
                {s.kind !== 'NORMAL' && <span className="pill accent">{labelOf(SCHEDULE_KINDS, s.kind)}</span>}
                {s.done && <Icon name="check" size={15} className="good" />}
              </li>
            ))}
          </ol>
        )}
      </section>
    ),
    weather: () => <TripWeatherCard key={info.regionCode ?? 'none'} teamId={team.id} canEdit={info.canEdit} info={info} onInfoSaved={reload} />,
    photos: () => <PhotoStrip teamId={team.id} base={base} />,
    budget: () => <BudgetSheet summary={budget} canEdit={info.canEdit} teamId={team.id} />,
    members: () => (
      <section className="sheet">
        <div className="trip-sheet-head">
          <h2>함께 가는 사람</h2>
          <span className="pill num">{data.members.length}명</span>
        </div>
        <ul className="trip-members">
          {data.members.map((m) => (
            <li key={m.id}><Avatar user={m} size="sm" /> <span>{m.name}</span></li>
          ))}
        </ul>
        {!team.archivedAt && <Link className="link-button" to={`${base}/settings?tab=invites`}>친구 초대하기</Link>}
      </section>
    ),
  }

  const shown = (draft ?? layout).filter((it) => available(it.id))
  const hidden = Object.keys(TRIP_WIDGETS).filter((id) => available(id) && !shown.some((it) => it.id === id))

  const edit = (fn) => setDraft((d) => fn(d ?? layout))
  const move = (id, step) => edit((d) => {
    const i = d.findIndex((it) => it.id === id)
    const j = i + step
    if (i < 0 || j < 0 || j >= d.length) return d
    const next = [...d]
    ;[next[i], next[j]] = [next[j], next[i]]
    return next
  })
  const dropOn = (targetId) => edit((d) => {
    if (!dragId || dragId === targetId) return d
    const item = d.find((it) => it.id === dragId)
    const rest = d.filter((it) => it.id !== dragId)
    const at = targetId ? rest.findIndex((it) => it.id === targetId) : rest.length
    rest.splice(at < 0 ? rest.length : at, 0, item)
    return rest
  })
  const resize = (id, w) => edit((d) => d.map((it) => (it.id === id ? { ...it, w } : it)))
  const removeW = (id) => edit((d) => d.filter((it) => it.id !== id))
  const addW = (id) => edit((d) => [...d, { id, w: TRIP_WIDGETS[id].w }])
  const finish = () => {
    saveLayout(draft)
    setDraft(null)
  }

  return (
    <div className={`trip-dash${editing ? ' is-editing' : ''}`}>
      <div className="trip-dash-bar">
        {editing ? (
          <>
            <span className="muted small trip-dash-hint">
              <Icon name="grip" size={14} /> 위젯을 끌어서 옮기고, 위젯 위쪽에서 너비를 고르거나 빼요. ‘완료’를 눌러야 저장돼요.
            </span>
            <button type="button" className="btn btn-ghost btn-sm" onClick={() => setDraft(DEFAULT_LAYOUT)}>처음 모양으로</button>
            <button type="button" className="btn btn-ghost btn-sm" onClick={() => setDraft(null)}>취소</button>
            <button type="button" className="btn btn-primary btn-sm" onClick={finish}>완료</button>
          </>
        ) : (
          <button type="button" className="btn btn-ghost btn-sm" onClick={() => setDraft(layout)}>
            <Icon name="sliders" size={14} /> 대시보드 꾸미기
          </button>
        )}
      </div>

      {editing && hidden.length > 0 && (
        <div className="trip-dash-tray" aria-label="숨긴 위젯">
          <span className="muted small">숨긴 위젯</span>
          {hidden.map((id) => (
            <button key={id} type="button" className="trip-dash-add" onClick={() => addW(id)}>
              <Icon name="plus" size={13} /> {TRIP_WIDGETS[id].label}
            </button>
          ))}
        </div>
      )}

      <div className="trip-dash-grid"
        onDragOver={editing ? (e) => e.preventDefault() : undefined}
        onDrop={editing ? (e) => { e.preventDefault(); if (!overId) dropOn(null); setDragId(null); setOverId(null) } : undefined}>
        {shown.map((it, i) => {
          const body = render[it.id]()
          if (!body) return null
          return (
            <div key={it.id} className={`trip-dash-cell is-w${it.w}${it.id.startsWith('stat') ? ' is-stat' : ''}${dragId === it.id ? ' is-dragging' : ''}${overId === it.id && dragId !== it.id ? ' is-over' : ''}`}
              style={{ '--span': it.w }}
              draggable={editing}
              onDragStart={editing ? (e) => { setDragId(it.id); e.dataTransfer.effectAllowed = 'move'; e.dataTransfer.setData('text/plain', it.id) } : undefined}
              onDragEnter={editing ? () => setOverId(it.id) : undefined}
              onDrop={editing ? (e) => { e.preventDefault(); e.stopPropagation(); dropOn(it.id); setDragId(null); setOverId(null) } : undefined}
              onDragEnd={editing ? () => { setDragId(null); setOverId(null) } : undefined}>
              {editing && (
                <div className="trip-dash-tools">
                  <span className="trip-dash-name"><Icon name="grip" size={14} /> {TRIP_WIDGETS[it.id].label}</span>
                  <select className="trip-dash-size" value={it.w} aria-label={`${TRIP_WIDGETS[it.id].label} 너비`}
                    onChange={(e) => resize(it.id, Number(e.target.value))}>
                    {WIDTHS.map((o) => <option key={o.w} value={o.w}>{o.label}</option>)}
                  </select>
                  <button type="button" className="icon-btn" aria-label="앞으로" disabled={i === 0} onClick={() => move(it.id, -1)}>
                    <Icon name="chevronLeft" size={14} />
                  </button>
                  <button type="button" className="icon-btn" aria-label="뒤로" disabled={i === shown.length - 1} onClick={() => move(it.id, 1)}>
                    <Icon name="chevron" size={14} />
                  </button>
                  <button type="button" className="icon-btn" aria-label={`${TRIP_WIDGETS[it.id].label} 빼기`} onClick={() => removeW(it.id)}>
                    <Icon name="close" size={14} />
                  </button>
                </div>
              )}
              <div className="trip-dash-body" inert={editing}>{body}</div>
            </div>
          )
        })}
        {shown.length === 0 && (
          <div className="sheet trip-dash-empty">
            <p className="muted">보이는 위젯이 없어요. {editing ? '위의 숨긴 위젯을 눌러 넣어 보세요.' : ''}</p>
            {!editing && <button type="button" className="btn btn-secondary btn-sm" onClick={resetLayout}>처음 모양으로</button>}
          </div>
        )}
      </div>
    </div>
  )
}

function PhaseBadge({ phase, days }) {
  if (phase === 'BEFORE') return <span className="trip-phase num">{days === 0 ? '오늘 출발' : `D-${days}`}</span>
  if (phase === 'DURING') return <span className="trip-phase is-live num">여행 {days}일째</span>
  if (phase === 'AFTER') return <span className="trip-phase is-past">다녀온 여행</span>
  return <span className="trip-phase is-past">날짜 미정</span>
}

/** 히어로 아래 한 줄: 지금 무엇을 하면 좋은지 */
function phaseLine(phase, days) {
  if (phase === 'BEFORE') return days === 0 ? '오늘 떠나요! 준비물 마지막으로 확인해요' : days <= 7 ? '곧 떠나요. 준비물과 일정을 확인해요' : '설레는 여행을 함께 준비해요'
  if (phase === 'DURING') return '즐거운 여행 중! 사진과 쓴 돈을 바로바로 남겨요'
  if (phase === 'AFTER') return '다녀온 여행이에요. 사진과 정산을 마무리해요'
  return '날짜를 정하면 남은 날을 세어 드려요'
}

function Stat({ to, label, value, sub, icon, tone, pct, over }) {
  const width = pct == null ? null : Math.min(100, Math.round(pct * 100))
  const body = (
    <>
      <span className="trip-stat-top"><span className="trip-stat-icon"><Icon name={icon} size={15} /></span> {label}</span>
      <strong className="num">{value}</strong>
      <small className="muted">{sub}</small>
      {width != null && (
        <span className="trip-stat-meter" aria-hidden="true"><span className={over ? 'is-over' : ''} style={{ width: `${width}%` }} /></span>
      )}
    </>
  )
  const cls = `sheet trip-stat is-${tone}`
  return to ? <Link className={cls} to={to}>{body}</Link> : <div className={cls}>{body}</div>
}

/**
 * 여행 준비 체크: 팀이 지금 무엇을 해 두었고, 다음에 무엇을 하면 되는지 (대시보드가 있는 이유)
 * 누르면 그 화면으로 가요
 */
function ReadyCard({ data, base, on, archived }) {
  const { info } = data
  const steps = [
    { key: 'dest', label: '여행지 설정', done: !!info.destination, to: `${base}/settings?tab=trip`, show: info.canEdit || !!info.destination },
    { key: 'date', label: '여행 날짜 설정', done: !!info.startDate, to: `${base}/settings?tab=trip`, show: info.canEdit || !!info.startDate },
    { key: 'invite', label: '친구 초대하기', done: data.members.length > 1, to: `${base}/settings?tab=invites`, show: !archived },
    { key: 'plan', label: '일정 짜기', done: data.scheduleCount > 0, to: `${base}/itinerary`, show: on.has('itinerary') },
    { key: 'budget', label: '예산 설정', done: info.budget > 0, to: `${base}/settings?tab=trip`, show: on.has('expenses') && (info.canEdit || info.budget > 0) }, // 예산은 리더·관리자만 정해요
    { key: 'pack', label: '준비물 챙기기', done: data.packingTotal > 0 && data.packingDone === data.packingTotal, to: `${base}/packing`, show: on.has('packing') },
  ].filter((s) => s.show)
  const done = steps.filter((s) => s.done).length
  if (!steps.length) return null
  const next = steps.find((s) => !s.done)
  return (
    <section className="sheet trip-ready" aria-label="여행 준비">
      <div className="trip-ready-head">
        <div>
          <h2>여행 준비</h2>
          <p className="muted small">{next ? <>다음 할 일: <b>{next.label}</b></> : '준비를 모두 마쳤어요. 즐거운 여행 되세요!'}</p>
        </div>
        <span className="trip-ready-count num">{done}<small> / {steps.length}</small></span>
      </div>
      <ol className="trip-ready-steps">
        {steps.map((s) => (
          <li key={s.key} className={`${s.done ? 'is-done' : ''}${s === next ? ' is-next' : ''}`}>
            <Link to={s.to}>
              <span className="trip-ready-dot">{s.done ? <Icon name="check" size={13} /> : null}</span>
              <span>{s.label}</span>
            </Link>
          </li>
        ))}
      </ol>
    </section>
  )
}

/** 최근 사진 몇 장 (사진첩으로 가는 길) */
function PhotoStrip({ teamId, base }) {
  const [photos, setPhotos] = useState(null)
  useEffect(() => {
    let alive = true
    api(`/api/teams/${teamId}/trip/photos`)
      .then((album) => {
        if (!alive) return
        const list = album?.ready ? [...album.photos] : []
        list.sort((a, b) => String(b.createdAt ?? '').localeCompare(String(a.createdAt ?? '')) || b.id - a.id)
        setPhotos(list)
      })
      .catch(() => alive && setPhotos([]))
    return () => {
      alive = false
    }
  }, [teamId])
  if (!photos) return null
  return (
    <section className="sheet trip-photo-strip">
      <div className="trip-sheet-head">
        <h2>사진첩</h2>
        <Link className="link-button" to={`${base}/photos`}>{photos.length ? `${photos.length}장 모두 보기` : '사진 올리기'}</Link>
      </div>
      {photos.length === 0 ? (
        <Link className="trip-photo-strip-empty" to={`${base}/photos`}>
          <Icon name="image" size={20} />
          <span className="muted small">여행 사진을 함께 모아 보세요</span>
        </Link>
      ) : (
        <ul>
          {photos.slice(0, 6).map((p) => (
            <li key={p.id}>
              <Link to={`${base}/photos`} aria-label={p.caption || '사진첩에서 보기'}>
                <img src={p.url} alt="" loading="lazy" decoding="async" />
              </Link>
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}

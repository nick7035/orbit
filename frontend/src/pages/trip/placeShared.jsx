import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../../api.js'
import Icon from '../../components/Icon.jsx'
import Modal from '../../components/Modal.jsx'
import { durationError, formatDateLabel, parseDate, toDateKey, todayKey, tripDays } from './tripCodes.js'
import TripTimeField from './TripTimeField.jsx'
import DurationField from './DurationField.jsx'
import { josa, particle } from '../../josa.js'

/** 장소 종류 (서버 PlaceService.CATEGORIES 와 같은 키). glyph 는 지도 표시에 같이 써서 색만으로 구분하지 않게 */
export const PLACE_KINDS = [
  { key: 'FOOD', label: '맛집', glyph: '맛' },
  { key: 'SIGHT', label: '관광 명소', glyph: '관' },
  { key: 'STAY', label: '숙소', glyph: '숙' },
  { key: 'TRANSPORT', label: '교통', glyph: '교' }, // 공항·기차역·버스터미널·여객선터미널
]

/** 모든 종류를 한 번에 찾을 때 쓰는 조건. 액티비티(사격장·요트 등)는 관광 명소의 세부 분류라 따로 한 번 더 찾아요 */
export const ALL_SEARCHES = [...PLACE_KINDS.map((k) => ({ kind: k.key })), { kind: 'SIGHT', code: 'ACT' }]

/** 공항·역·터미널을 찾는 말인지 */
export const TRANSPORT_QUERY = /공항|역(\s|$)|터미널|ktx|srt|기차|버스|여객선/i

/** 장소 종류 → 일정 종류 글자 */
const KIND_LABEL = { FOOD: '식사', SIGHT: '관광', STAY: '숙소', TRANSPORT: '이동' }

export const kindOf = (key) => PLACE_KINDS.find((k) => k.key === key) ?? PLACE_KINDS[0]

/** "음식점 > 한식 > 순두부" → "순두부" */
export const lastCategory = (c) => (c ? c.split('>').pop().trim() : '')

export function formatDistance(m) {
  if (m == null) return ''
  return m < 1000 ? `${m}m` : `${(m / 1000).toFixed(1)}km`
}

/** 키가 없을 때 */
export function KeyNeeded({ name, what, where }) {
  return (
    <section className="sheet trip-setup">
      <div className="trip-setup-icon" aria-hidden="true"><Icon name="lock" size={22} /></div>
      <h2>설정이 필요해요</h2>
      <p className="muted">{what} 키 <code className="trip-code">{name}</code> 를 {where}에 넣고 다시 켜면 열려요.</p>
    </section>
  )
}

/** 외부 API 상태(state) → 안내. READY 면 null */
export function ApiState({ state, message, onRetry }) {
  if (!state || state === 'READY') return null
  if (state === 'NO_KEY') return <KeyNeeded name="KAKAO_REST_KEY" what="카카오 로컬" where="서버 .env" />
  const failed = state === 'KEY_REJECTED' || state === 'LIMIT' || state === 'ERROR'
  return (
    <section className="sheet trip-state" role={failed ? 'alert' : undefined}>
      {failed && <strong>불러오지 못했어요</strong>}
      <p className="muted small">{message}</p>
      {failed && onRetry && <button type="button" className="btn btn-secondary btn-sm" onClick={onRetry}>다시 시도</button>}
    </section>
  )
}

/** 외부 링크 (카카오맵 · 숙소는 예약 검색) */
export function PlaceLinks({ place }) {
  return (
    <span className="trip-place-links">
      {place.placeUrl && (
        <a href={place.placeUrl} target="_blank" rel="noopener noreferrer" className="link-button">
          카카오맵 <Icon name="arrowRight" size={12} />
        </a>
      )}
      {place.kind === 'STAY' && (
        <a href={`https://search.naver.com/search.naver?query=${encodeURIComponent(`${place.name} 예약`)}`}
          target="_blank" rel="noopener noreferrer" className="link-button">
          예약·가격 검색 <Icon name="arrowRight" size={12} />
        </a>
      )}
    </span>
  )
}

/** 장소 찾기 결과 → 저장 요청 (받은 값 그대로) */
export function toSaveBody(p) {
  return {
    source: p.source ?? 'KAKAO', externalId: p.externalId, kind: p.kind, name: p.name, category: p.category,
    phone: p.phone, address: p.address, roadAddress: p.roadAddress, lat: p.lat, lng: p.lng, placeUrl: p.placeUrl,
    imageUrl: p.imageUrl ?? null,
  }
}

/** 저장하고 즐겨찾기 id 를 돌려줘요 (이미 있으면 그 id) */
export async function savePlace(teamId, place) {
  // savedId 가 있어도 그사이 즐겨찾기에서 지웠을 수 있어요. 서버는 이미 있으면 그대로 두니 매번 저장하고 지금 id 를 받아요
  if (!place.externalId) return place.savedId
  const list = await api(`/api/teams/${teamId}/trip/places`, { method: 'POST', body: JSON.stringify(toSaveBody(place)) })
  return list.find((s) => s.source === (place.source ?? 'KAKAO') && s.externalId === place.externalId)?.id ?? place.savedId
}

/** 장소 상세: 카카오 값 + 한국관광공사 보강 (관광공사가 준 칸만) */
export function PlaceDetailModal({ teamId, place, onClose, onToggleSave, onAddSchedule, saved }) {
  const [detail, setDetail] = useState(null)
  const [error, setError] = useState('')

  const transport = place.kind === 'TRANSPORT' // 공항·역은 관광 정보가 없어서 찾지 않아요
  useEffect(() => {
    if (transport) return
    const q = new URLSearchParams({ name: place.name })
    if (place.lat != null) {
      q.set('lat', place.lat)
      q.set('lng', place.lng)
    }
    api(`/api/teams/${teamId}/trip/places/detail?${q}`).then(setDetail).catch((e) => setError(e.message))
  }, [teamId, transport, place.name, place.lat, place.lng]) // 즐겨찾기만 바뀌었을 땐 다시 받지 않아요

  const k = kindOf(place.kind)
  return (
    <Modal title={place.name} onClose={onClose} width={560}
      footer={(
        <>
          {onToggleSave && (
            <button type="button" className="btn btn-secondary" onClick={onToggleSave}>
              <Icon name="star" size={15} /> {saved ? '즐겨찾기 빼기' : '즐겨찾기'}
            </button>
          )}
          {onAddSchedule && (
            <button type="button" className="btn btn-primary" onClick={onAddSchedule}>
              <Icon name="plus" size={15} /> 일정에 추가
            </button>
          )}
        </>
      )}>
      <div className="trip-detail">
        {detail?.state === 'READY' && detail.image && (
          <figure className="trip-detail-photo">
            <img src={detail.image} alt={`${place.name} 사진`} loading="lazy" referrerPolicy="no-referrer" />
            <figcaption>사진 · 한국관광공사</figcaption>
          </figure>
        )}
        <div className="trip-detail-head">
          <span className={`trip-kind trip-kind-${place.kind}`}>{k.label}</span>
          {place.category && <span className="muted small">{place.category}</span>}
        </div>
        <dl className="trip-facts">
          {(place.roadAddress || place.address) && (<div><dt>주소</dt><dd>{place.roadAddress || place.address}</dd></div>)}
          {place.phone && (<div><dt>전화</dt><dd><a href={`tel:${place.phone}`}>{place.phone}</a></dd></div>)}
        </dl>
        <PlaceLinks place={place} />

        {!transport && <section className="trip-detail-tour">
          <h3>관광 정보 <span className="trip-source">한국관광공사</span></h3>
          {error && <p className="muted small">불러오지 못했어요: {error}</p>}
          {!detail && !error && <p className="muted small">불러오는 중…</p>}
          {detail && detail.state !== 'READY' && <p className="muted small">{detail.message}</p>}
          {detail?.state === 'READY' && (
            <>
              {detail.facts.length > 0 && (
                <dl className="trip-facts">
                  {detail.facts.map((f) => (<div key={f.label}><dt>{f.label}</dt><dd>{f.value}</dd></div>))}
                </dl>
              )}
              {detail.overview && <p className="trip-overview">{detail.overview}</p>}
              {!detail.facts.length && !detail.overview && <p className="muted small">관광공사가 준 소개·이용 정보가 없어요.</p>}
            </>
          )}
        </section>}
        <p className="muted small">{transport ? '시간표·운행 정보는 보여 주지 않아요. 예매한 곳에서 확인해 주세요.' : '별점·리뷰·가격은 보여 주지 않아요. 카카오맵이나 예약 사이트에서 확인해 주세요.'}</p>
      </div>
    </Modal>
  )
}

const TITLE_MAX = 100 // 서버 일정 이름 제한
/** 다음 날 'YYYY-MM-DD' */
function nextDay(key) {
  const d = parseDate(key)
  d.setDate(d.getDate() + 1)
  return toDateKey(d)
}
/** 장소 이름이 길면 이름 쪽을 잘라서 접미사는 남겨요 */
const withSuffix = (name, suffix) => `${name.slice(0, TITLE_MAX - suffix.length)}${suffix}`

/**
 * 장소를 일정에 넣기. 숙소는 체크인·체크아웃 두 줄을 한 번에 넣을 수 있어요.
 * 장소는 일정과 함께 보내면 서버가 저장해요 (지도에는 나오고 즐겨찾기에는 안 넣어요. DB 업데이트 전에는 즐겨찾기에도 들어가요).
 */
/**
 * initial: { day, startTime, durationMinutes } 로 미리 채울 수 있어요 (여행 도우미의 추천 시간). 여행 기간 밖 날짜는 무시해요.
 * startOn(day): 날짜를 바꾸면 그날에 맞는 시작 시간으로 다시 채워요 (시간을 직접 고른 뒤에는 그대로 둬요)
 */
export function AddScheduleDialog({ teamId, place, info, onClose, onDone, initial, startOn }) {
  const days = tripDays(info)
  const suggested = initial?.day && (days.length ? days.includes(initial.day) : true) ? initial.day : null
  const firstDay = suggested ?? (days.includes(todayKey()) ? todayKey() : days[0] ?? todayKey())
  const lastDay = days[days.length - 1] ?? nextDay(firstDay)
  // 마지막 날로 골라 넣은 숙소는 전날 체크인해서 그날 체크아웃하는 걸로 채워요
  const firstIn = days.length > 1 && firstDay === lastDay ? days[days.length - 2] : firstDay
  const stay = place.kind === 'STAY'
  const [mode, setMode] = useState(stay && days.length !== 1 ? 'STAY' : 'ONE') // 당일치기면 체크아웃할 날이 없어요
  const [typed, setForm] = useState({
    day: firstDay, startTime: initial?.startTime ?? '',
    durationMinutes: initial?.durationMinutes ?? null, title: place.name.slice(0, TITLE_MAX),
    // 체크아웃은 기본으로 여행 마지막 날
    inDay: firstIn, inTime: '15:00', outDay: lastDay, outTime: '11:00',
    inMinutes: null, outMinutes: null, // 체크인·체크아웃 소요 시간 (안 정함)
  })
  // 여행 날짜를 늦게 받거나 그 사이 바뀌어서 고른 날이 목록에 없으면, 화면에 보이는 날과 보내는 날이 다르지 않게 맞춰요
  const inTrip = (day, instead) => (!days.length || days.includes(day) ? day : instead)
  const form = { ...typed, day: inTrip(typed.day, firstDay), inDay: inTrip(typed.inDay, firstIn), outDay: inTrip(typed.outDay, lastDay) }
  const [touched, setTouched] = useState(false) // 직접 고친 것이 있으면 닫기 전에 물어봐요
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  const lock = useRef(false) // 연달아 눌러도 두 번 넣지 않게
  const set = (key) => (e) => {
    const value = e.target.value
    setTouched(true)
    setForm((f) => ({ ...f, [key]: value }))
  }
  const change = (patch) => {
    setTouched(true)
    setForm((f) => ({ ...f, ...patch }))
  }
  const timePicked = useRef(false)
  const pickDay = (key) => (e) => {
    const day = e.target.value
    setTouched(true)
    setForm((f) => ({ ...f, [key]: day, ...(key === 'day' && startOn && !timePicked.current ? { startTime: startOn(day) ?? '' } : {}) }))
  }

  const dayInput = (key) => (days.length ? (
    <select value={form[key]} onChange={pickDay(key)}>
      {days.map((d, i) => <option key={d} value={d}>{i + 1}일차 · {formatDateLabel(d)}</option>)}
    </select>
  ) : <input type="date" value={form[key]} onChange={pickDay(key)} required />)

  const missing = mode === 'STAY'
    ? [!form.inTime && '체크인 시간', !form.outTime && '체크아웃 시간'].filter(Boolean)
    : [!form.title.trim() && '일정 이름', !form.startTime && '시작 시간'].filter(Boolean)

  const stayError = mode === 'STAY' && !missing.length
    && (form.outDay < form.inDay || (form.outDay === form.inDay && form.outTime <= form.inTime))
    ? '체크아웃은 체크인보다 뒤여야 해요' : ''
  const badDuration = mode === 'STAY' ? durationError(form.inMinutes) || durationError(form.outMinutes) : durationError(form.durationMinutes)

  const submit = async (e) => {
    e.preventDefault()
    if (lock.current || missing.length || badDuration || stayError) return
    lock.current = true
    setSaving(true)
    setError('')
    try {
      const target = place.externalId ? { place: toSaveBody(place) } : { placeId: place.savedId }
      const base = { ...target, placeName: place.name }
      const send = (path, body) => api(`/api/teams/${teamId}/trip/${path}`, { method: 'POST', body: JSON.stringify(body) })
      if (mode === 'STAY') {
        // 체크인·체크아웃은 한 번에 보내요. 하나라도 안 되면 둘 다 안 들어가요
        await send('schedule/stay', {
          checkIn: { ...base, day: form.inDay, startTime: form.inTime, durationMinutes: form.inMinutes, title: withSuffix(place.name, ' 체크인'), kind: 'CHECK_IN' },
          checkOut: { ...base, day: form.outDay, startTime: form.outTime, durationMinutes: form.outMinutes, title: withSuffix(place.name, ' 체크아웃'), kind: 'CHECK_OUT' },
        })
      } else {
        await send('schedule', {
          ...base,
          day: form.day, startTime: form.startTime || null, title: form.title,
          // 종류: AI 추천이 준 값, 없으면 장소 종류로 (맛집→식사, 관광 명소→관광, 숙소→숙소)
          kindLabel: initial?.kindLabel || KIND_LABEL[place.kind] || '관광',
          durationMinutes: form.durationMinutes, kind: 'NORMAL',
        })
      }
      onDone(mode === 'STAY' ? form.inDay : form.day)
    } catch (err) {
      setError(err.message)
    } finally {
      lock.current = false
      setSaving(false)
    }
  }

  return (
    <Modal title="일정에 추가" onClose={onClose} width={520} dirty={touched}
      footer={(
        <>
          {missing.length > 0 && <span className="muted small trip-dialog-hint">{josa(missing.join('·'), '을', '를')} 넣어 주세요</span>}
          <button type="button" className="btn btn-secondary" onClick={onClose}>취소</button>
          <button type="submit" form="trip-place-schedule" className="btn btn-primary" disabled={saving || missing.length > 0 || !!badDuration || !!stayError}>
            {saving ? '넣는 중…' : '넣기'}
          </button>
        </>
      )}>
      <form id="trip-place-schedule" className="trip-form" onSubmit={submit}>
        <p className="trip-wide muted small"><b>{place.name}</b>{particle(place.name, '을', '를')} 일정에 넣어요.{!info?.favoriteReady && ' 즐겨찾기에도 저장돼요.'}</p>
        {stay && (
          <div className="trip-wide seg" role="tablist" aria-label="넣는 방법">
            <button type="button" className={`seg-btn${mode === 'STAY' ? ' is-on' : ''}`} onClick={() => setMode('STAY')}>체크인·체크아웃</button>
            <button type="button" className={`seg-btn${mode === 'ONE' ? ' is-on' : ''}`} onClick={() => setMode('ONE')}>일정 하나</button>
          </div>
        )}
        {mode === 'STAY' ? (
          <>
            <label className="field"><span>체크인 날</span>{dayInput('inDay')}</label>
            <div className="field"><span>체크인 시간 <em className="trip-req">필수</em></span><TripTimeField label="체크인 시간" optional={false} value={form.inTime} onChange={(v) => change({ inTime: v })} /></div>
            <DurationField label="체크인 소요 시간" value={form.inMinutes} startTime={form.inTime} onChange={(v) => change({ inMinutes: v })} />
            <label className="field"><span>체크아웃 날</span>{dayInput('outDay')}</label>
            <div className="field"><span>체크아웃 시간 <em className="trip-req">필수</em></span><TripTimeField label="체크아웃 시간" optional={false} value={form.outTime} onChange={(v) => change({ outTime: v })} /></div>
            <DurationField label="체크아웃 소요 시간" value={form.outMinutes} startTime={form.outTime} onChange={(v) => change({ outMinutes: v })} />
            <p className="trip-wide muted small">체크인·체크아웃 시간은 숙소마다 달라요. 예약 확인서를 보고 고쳐 주세요.</p>
          </>
        ) : (
          <>
            <label className="field trip-wide"><span>일정 이름</span><input value={form.title} onChange={set('title')} maxLength={100} required /></label>
            <label className="field"><span>날짜</span>{dayInput('day')}</label>
            <div className="field"><span>시작 시간 <em className="trip-req">필수</em></span><TripTimeField label="시작 시간" optional={false} value={form.startTime} onChange={(v) => { timePicked.current = true; change({ startTime: v }) }} /></div>
            <DurationField value={form.durationMinutes} startTime={form.startTime} onChange={(v) => change({ durationMinutes: v })} />
          </>
        )}
        {(stayError || error) && <p className="bad small trip-wide" role="alert">{stayError || error}</p>}
        {!days.length && (
          <p className="trip-wide muted small">여행 날짜를 정하면 일차로 고를 수 있어요. <Link to={`/teams/${teamId}/settings?tab=trip`}>여행 정보</Link></p>
        )}
      </form>
    </Modal>
  )
}

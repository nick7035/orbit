import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { api, put } from '../../api.js'
import Icon from '../../components/Icon.jsx'
import Modal from '../../components/Modal.jsx'
import HourlyTable from './HourlyTable.jsx'
import { useKstDay } from '../../useKstDay.js'
import { daysBetween, kstDayKey, kstParts, weekdayOfKey } from '../../format.js'
import './weather-widget.css'

/**
 * 대시보드를 볼 때 위 막대에 글자로 띄우는 오늘 날씨와, 누르면 열리는 자세한 날씨 창 (기상청, 팀 지역의 오늘~10일 뒤)
 * - GET /api/teams/:id/weather          : 일별·시간대별 예보 (docs/날씨.md)
 * - GET /api/weather/regions            : 지역 목록 (팀장·관리자만 불러요)
 * - PUT /api/teams/:id/weather/region   : 지역 바꾸기 (팀장·관리자)
 * 창에서 날짜 탭을 누르면 그날 기온·설명과 시간대별 표(HourlyTable)로 바뀌어요.
 */

const WEEKDAY = ['일', '월', '화', '수', '목', '금', '토']

/**
 * "오늘·내일" 은 목록 순서가 아니라 날짜로 정해요 (한국 날짜 기준).
 * 단기예보가 빠지면 목록이 3~4일 뒤부터 시작해서, 순서로 붙이면 그날을 "오늘" 이라고 보여요
 */
function relDay(day) {
  const n = daysBetween(kstDayKey(), day.date)
  return n === 0 ? '오늘' : n === 1 ? '내일' : null
}

function shortLabel(day) {
  return relDay(day) ?? WEEKDAY[weekdayOfKey(day.date)]
}

function longLabel(day) {
  const [, m, d] = day.date.split('-').map(Number)
  const base = `${m}월 ${d}일 ${WEEKDAY[weekdayOfKey(day.date)]}요일`
  const rel = relDay(day)
  return rel ? `${rel} · ${base}` : base
}

function issuedLabel(iso) {
  if (!iso) return null
  const d = kstParts(iso)
  return `${d.m}/${d.d} ${d.h}시 발표`
}

const temp = (v) => (v == null ? '–' : `${v}°`)

/** 위 막대에 띄우는 오늘 날씨 한 줄. 누르면 자세한 날씨 창이 열려요 */
export default function WeatherBrief({ teamId }) {
  const [data, setData] = useState(null)
  const [error, setError] = useState('')
  const [open, setOpen] = useState(false)

  // 지역을 연달아 바꾸면 요청이 겹쳐요. 마지막 요청의 응답만 써요
  const seq = useRef(0)
  const load = useCallback(() => {
    const mine = ++seq.current
    const alive = () => mine === seq.current
    api(`/api/teams/${teamId}/weather`)
      .then((d) => {
        if (!alive()) return
        setData(d)
        setError('')
      })
      .catch((e) => alive() && setError(e.message))
    return () => {
      if (alive()) seq.current++
    }
  }, [teamId])

  // 켜 둔 채 자정을 넘기면 "오늘" 이 어제 예보로 남아요. 날이 바뀌면 새로 받아요 (받는 동안은 앞 예보 그대로)
  const today = useKstDay()
  useEffect(() => load(), [today, load])

  const day = data?.available ? data.days?.find((d) => d.date === today) : null
  const high = day?.maxTemp ?? day?.minTemp
  const low = day?.maxTemp != null ? day.minTemp : null
  const spoken = day
    ? `오늘 ${data.region.label} 날씨 ${day.text ?? '정보 없음'}${day.maxTemp != null ? `, 최고 ${day.maxTemp}도` : ''}${day.minTemp != null ? `, 최저 ${day.minTemp}도` : ''}. 자세히 보기`
    : '날씨 자세히 보기'

  return (
    <>
      <button type="button" className="hd-top-wx" aria-haspopup="dialog" aria-label={spoken} title="날씨 자세히 보기" onClick={() => setOpen(true)}>
        <WxIcon sky={day?.sky ?? 'CLOUDY'} size={20} />
        {day ? (
          <>
            <span className="hd-top-wx-text">{day.text ?? '오늘 날씨'}</span>
            {high != null && <span className="num">{high}°{low != null && <span className="hd-top-wx-low"> / {low}°</span>}</span>}
          </>
        ) : <span className="hd-top-wx-low">날씨</span>}
      </button>
      {open && <WeatherModal teamId={teamId} data={data} error={error} today={today} onReload={load} onClose={() => setOpen(false)} />}
    </>
  )
}

/** 자세한 날씨 창: 고른 날 요약 · 10일 날짜 탭 · 그날 시간대별 예보 */
function WeatherModal({ teamId, data, error, today, onReload, onClose }) {
  const [regionError, setRegionError] = useState('') // 지역 바꾸기 실패
  const [picked, setPicked] = useState(today)

  const days = data?.days ?? []
  const index = Math.max(days.findIndex((d) => d.date === picked), 0)
  const day = data?.available ? days[index] : null
  const place = data && (data.region.label === data.region.city ? data.region.label : `${data.region.label} · ${data.region.city}`)
  const issued = day ? issuedLabel(day.source === 'MID' ? data.midIssuedAt : data.shortIssuedAt) : null

  // 위 막대 안에서 열리므로, 창은 body 로 빼야 화면 전체에 떠요
  return createPortal(
    <Modal title="날씨" onClose={onClose} width={680}>
      <div className="wx">
        {regionError && <p className="hint bad" role="alert">지역을 바꾸지 못했어요. {regionError}</p>}
        {error && (
          <p className="muted small" role="alert">
            {data ? '새로 불러오지 못해서 이전 날씨예요' : '날씨를 불러오지 못했어요'}: {error}{' '}
            <button type="button" className="link-button" onClick={onReload}>다시 시도</button>
          </p>
        )}
        {!data && !error && <p className="muted small">불러오는 중…</p>}

        {data && !day && (
          <div className="wx-empty">
            <WxIcon sky="CLOUDY" size={28} />
            <p className="muted small">{data.message ?? '날씨를 아직 받지 못했어요.'}</p>
          </div>
        )}

        {day && (
          <>
            <div className="wx-main">
              <div className="wx-now wx-swap" key={day.date}>
                <WxIcon sky={day.sky} size={46} className="wx-now-icon" />
                <div className="wx-now-main">
                  <div className="wx-now-top">
                    <strong className="wx-temp num">{temp(day.maxTemp)}</strong>
                    <span className="wx-text">{day.text ?? '날씨 정보 없음'}</span>
                  </div>
                  <span className="muted small wx-date">{longLabel(day)}</span>
                  <span className="muted small num wx-meta">
                    최고 {temp(day.maxTemp)} · 최저 {temp(day.minTemp)}{day.pop != null && ` · 강수 ${day.pop}%`}
                  </span>
                </div>
              </div>
              {(day.am || day.pm) && (
                <div className="wx-halves wx-swap" key={`h-${day.date}`}>
                  {day.am && <Half label="오전" half={day.am} />}
                  {day.pm && <Half label="오후" half={day.pm} />}
                </div>
              )}
            </div>
            <DayTabs days={days} index={index} onPick={(i) => setPicked(days[i].date)} />
            <HourlyTable hours={data.hours ?? []} date={day.date} label={longLabel(day)} />
          </>
        )}

        {data && (
          <div className="wx-foot muted">
            {data.canEdit
              ? <RegionPicker teamId={teamId} region={data.region} onError={setRegionError} onChanged={onReload} />
              : <span className="wx-place"><Icon name="map-pin" size={13} /><span>{place}</span></span>}
            {!data.regionSaved && data.canEdit && <span className="wx-hint">팀 지역을 골라 주세요</span>}
            <span className="wx-issued">기상청{issued && ` · ${issued}`}</span>
            {data.available && data.message && <span className="hd-due-pill is-soon" title={data.message}>일부만 받았어요</span>}
          </div>
        )}
      </div>
    </Modal>,
    document.body,
  )
}

function Half({ label, half }) {
  return (
    <span className="wx-half">
      <WxIcon sky={half.sky} size={15} />
      <b>{label}</b>
      <span>{half.text}</span>
      {half.pop != null && <span className="num wx-pop">{half.pop}%</span>}
    </span>
  )
}

/** 날짜 탭: 좁은 화면에서는 두 줄로 나눠서 끝 날짜가 잘리지 않아요. 누르면 그날로, ←→·Home·End 로도 옮겨요. 고른 탭 뒤 흰 판이 미끄러지듯 따라가요 */
function DayTabs({ days, index, onPick }) {
  const listRef = useRef(null)
  const tabRefs = useRef([])
  const [pill, setPill] = useState(null)

  useLayoutEffect(() => {
    const el = tabRefs.current[index]
    const list = listRef.current
    if (!el || !list) return undefined
    const place = () => setPill({ x: el.offsetLeft, w: el.offsetWidth, h: el.offsetHeight, y: el.offsetTop })
    place()
    const ro = new ResizeObserver(place)
    ro.observe(list)
    return () => ro.disconnect()
  }, [index, days.length])

  useEffect(() => {
    // 고른 탭이 가려져 있으면 탭 목록 안에서만 넘겨요 (페이지는 안 움직여요).
    // 가로 띠일 때는 옆으로, 세로 목록(좁고 긴 위젯)일 때는 위아래로
    const el = tabRefs.current[index]
    const list = listRef.current
    if (!el || !list) return undefined
    const vertical = list.scrollHeight > list.clientHeight + 1
    const pos = vertical ? el.offsetTop : el.offsetLeft
    const size = vertical ? el.offsetHeight : el.offsetWidth
    const scroll = vertical ? list.scrollTop : list.scrollLeft
    const view = vertical ? list.clientHeight : list.clientWidth
    let target = null
    if (pos - 6 < scroll) target = Math.max(0, pos - 6)
    else if (pos + size + 6 > scroll + view) target = pos + size + 6 - view
    if (target == null) return undefined
    const reduce = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches
    list.scrollTo({ [vertical ? 'top' : 'left']: target, behavior: reduce ? 'auto' : 'smooth' })
    // 부드러운 넘기기가 멈춘 환경(백그라운드 창 등)에서도 고른 날짜가 보이게 마지막엔 바로 옮겨요
    const t = window.setTimeout(() => {
      const now = vertical ? list.scrollTop : list.scrollLeft
      if (Math.abs(now - target) > 2) list[vertical ? 'scrollTop' : 'scrollLeft'] = target
    }, 450)
    return () => window.clearTimeout(t)
  }, [index])

  const onKeyDown = (e) => {
    let next = null
    if (e.key === 'ArrowRight' || e.key === 'ArrowDown') next = Math.min(days.length - 1, index + 1)
    else if (e.key === 'ArrowLeft' || e.key === 'ArrowUp') next = Math.max(0, index - 1)
    else if (e.key === 'Home') next = 0
    else if (e.key === 'End') next = days.length - 1
    if (next == null) return
    e.preventDefault()
    onPick(next)
    tabRefs.current[next]?.focus({ preventScroll: true })
  }

  return (
    <div className="wx-days" role="tablist" aria-label="날짜 고르기" ref={listRef} onKeyDown={onKeyDown}
      style={{ '--wx-cols': days.length > 6 ? Math.ceil(days.length / 2) : days.length }}>
      {pill && (
        <span className="wx-pill" aria-hidden="true"
          style={{ width: pill.w, height: pill.h, transform: `translate(${pill.x}px, ${pill.y}px)` }} />
      )}
      {days.map((d, i) => (
        <button
          key={d.date}
          ref={(el) => { tabRefs.current[i] = el }}
          type="button"
          role="tab"
          aria-selected={i === index}
          tabIndex={i === index ? 0 : -1}
          className={`wx-tab${i === index ? ' is-on' : ''}`}
          onClick={() => onPick(i)}
          aria-label={`${longLabel(d)}, ${d.text ?? '정보 없음'}, 최고 ${temp(d.maxTemp)} 최저 ${temp(d.minTemp)}`}
        >
          <span className="wx-tab-day">{shortLabel(d)}</span>
          <WxIcon sky={d.sky} size={18} />
          {/* 넓은 창에서만 보여요 (CSS) */}
          <span className="wx-tab-pop num">{d.pop != null ? `${d.pop}%` : ''}</span>
          <span className="wx-tab-temp num">{temp(d.maxTemp)}<small>{temp(d.minTemp)}</small></span>
        </button>
      ))}
    </div>
  )
}

/** 팀 지역 고르기 (팀장·관리자). 위젯의 정렬 칸과 같은 모양 */
function RegionPicker({ teamId, region, onChanged, onError }) {
  const [regions, setRegions] = useState(null)
  const [busy, setBusy] = useState(false)
  const [failed, setFailed] = useState(false)
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    let alive = true
    setFailed(false)
    api('/api/weather/regions').then((list) => alive && setRegions(list)).catch(() => alive && setFailed(true))
    return () => {
      alive = false
    }
  }, [attempt])

  const change = async (code) => {
    if (!code || code === region.code || busy) return
    setBusy(true)
    onError('')
    try {
      await put(`/api/teams/${teamId}/weather/region`, { region: code })
      onChanged()
    } catch (e) {
      onError(e.message)
    } finally {
      setBusy(false)
    }
  }

  if (failed) {
    return (
      <button type="button" className="wx-more" title="지역 목록을 불러오지 못했어요" onClick={() => setAttempt((n) => n + 1)}>
        <Icon name="refresh" size={13} /> 지역 다시 받기
      </button>
    )
  }
  return (
    <label className="hd-sort wx-region" data-tip="팀 날씨 지역 (팀장·관리자가 바꿔요)">
      <Icon name="map-pin" size={13} />
      <select aria-label="팀 날씨 지역" value={region.code} disabled={busy || !regions?.length} onChange={(e) => change(e.target.value)}>
        {!regions?.length && <option value={region.code}>{region.label}</option>}
        {regions?.map((r) => (
          <option key={r.code} value={r.code}>{r.label === r.city ? r.label : `${r.label} (${r.city})`}</option>
        ))}
      </select>
    </label>
  )
}

/** 날씨 아이콘 (선 아이콘. 해는 주황, 빗방울·눈은 파랑, 구름은 회색) */
export function WxIcon({ sky, size = 20, className = '' }) {
  const cloud = 'M7 18a4.5 4.5 0 0 1-.6-9 6 6 0 0 1 11.5 1.6A3.8 3.8 0 0 1 17.5 18z'
  const highCloud = 'M7 15a4.5 4.5 0 0 1-.6-9 6 6 0 0 1 11.5 1.6A3.8 3.8 0 0 1 17.5 15z'
  const smallCloud = 'M8.5 19a3.6 3.6 0 0 1-.5-7.2 4.8 4.8 0 0 1 9.2 1.3A3 3 0 0 1 17 19z'
  const common = { width: size, height: size, viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor', strokeWidth: 1.8, strokeLinecap: 'round', strokeLinejoin: 'round', className: `wx-icon ${className}`, 'aria-hidden': true }

  if (sky === 'CLEAR') {
    return (
      <svg {...common}>
        <g className="wx-sun">
          <circle cx="12" cy="12" r="4.2" />
          <path d="M12 2.5v2.2M12 19.3v2.2M2.5 12h2.2M19.3 12h2.2M5.3 5.3l1.6 1.6M17.1 17.1l1.6 1.6M5.3 18.7l1.6-1.6M17.1 6.9l1.6-1.6" />
        </g>
      </svg>
    )
  }
  if (sky === 'PARTLY_CLOUDY') {
    return (
      <svg {...common}>
        <g className="wx-sun">
          <circle cx="9" cy="9" r="3.2" />
          <path d="M9 2.8v1.4M2.8 9h1.4M4.6 4.6l1 1M13.4 4.6l-1 1" />
        </g>
        <path d={smallCloud} className="wx-cloud-fill" />
      </svg>
    )
  }
  if (sky === 'RAIN' || sky === 'SHOWER') {
    return (
      <svg {...common}>
        <path d={highCloud} />
        <path d={sky === 'SHOWER' ? 'M9 18l-1 2.5M15 18l-1 2.5' : 'M8.5 18l-1 2.5M12.5 18l-1 2.5M16.5 18l-1 2.5'} className="wx-drops" />
      </svg>
    )
  }
  if (sky === 'SNOW') {
    return (
      <svg {...common}>
        <path d={highCloud} />
        <path d="M8.5 19h.01M12 20.5h.01M15.5 19h.01" strokeWidth="2.6" className="wx-drops" />
      </svg>
    )
  }
  if (sky === 'RAIN_SNOW') {
    return (
      <svg {...common}>
        <path d={highCloud} />
        <path d="M9 18l-1 2.5M14.5 19.5h.01" className="wx-drops" />
      </svg>
    )
  }
  if (sky === 'CLOUDY') {
    return (
      <svg {...common}>
        <path d="M5 13.5a3.4 3.4 0 0 1 1.5-6.4 4.6 4.6 0 0 1 8.3-1" opacity=".55" />
        <path d={cloud} />
      </svg>
    )
  }
  return (
    <svg {...common} opacity=".6">
      <path d={cloud} />
    </svg>
  )
}

import { useEffect, useRef, useState } from 'react'
import { api } from '../../../api.js'
import Icon from '../../../components/Icon.jsx'
import { JS_KEY, loadKakaoMaps } from '../kakaoMap.js'
import { distanceM } from './plannerLib.js'
import { KeyNeeded, PLACE_KINDS, PlaceLinks, kindOf, lastCategory } from '../placeShared.jsx'

const FAR_M = 60000

/** 처음 보여 줄 범위에 넣을 곳. 출발지 공항·역처럼 여행지에서 먼 교통은 빼서 지도가 전국 크기로 작아지지 않게 해요 */
function framed(places, home) {
  const main = places.filter((p) => p.kind !== 'TRANSPORT')
  const near = main.length ? main : home ? [home] : []
  if (!near.length) return places
  return places.filter((p) => p.kind !== 'TRANSPORT' || near.some((m) => distanceM(m, p) < FAR_M))
}

/**
 * 여행 계획 옆에 붙어 있는 지도. 일차마다 색이 다른 번호 표시와 동선, 아직 일정에 안 넣은 "가고 싶은 곳"은 별 표시.
 * days: [{ day, label, short, color, stops: [{ item, place, no }] }], saved: 일정에 없는 저장한 장소
 * area: 여행지. 표시할 장소가 아직 없으면 이곳을 보여 줘요
 * focusDay 가 있으면 그날만 그려요. selectedId(장소 id)를 고르면 그 자리로 옮기고 정보 카드를 띄워요.
 */
export default function PlannerMap({ teamId, area, days, saved, focusDay, onFocusDay, selectedId, onSelect, onOpen, onRemovePlace, wide, onWide, onClose }) {
  const boxRef = useRef(null)
  const mapRef = useRef(null)
  const layersRef = useRef([])
  const pinsRef = useRef([]) // 지금 지도에 표시한 장소
  const dayOnlyRef = useRef(false)
  const homeRef = useRef(null) // 여행지 위치
  const [ready, setReady] = useState(false)
  const [error, setError] = useState('')
  const [attempt, setAttempt] = useState(0) // "다시 시도" 를 누른 횟수
  const selectedRef = useRef(null) // 고른 장소
  const [kinds, setKinds] = useState(() => new Set(PLACE_KINDS.map((k) => k.key)))

  useEffect(() => {
    if (!JS_KEY) return undefined
    let alive = true
    const box = boxRef.current
    loadKakaoMaps()
      .then((kakao) => {
        if (!alive || !boxRef.current) return
        mapRef.current = new kakao.maps.Map(boxRef.current, { center: new kakao.maps.LatLng(36.3, 127.8), level: 13 })
        setReady(true)
      })
      .catch((e) => alive && setError(e.message))
    return () => {
      alive = false
      layersRef.current.forEach((l) => l.setMap(null))
      layersRef.current = []
      mapRef.current = null
      box?.replaceChildren()
      setReady(false)
    }
  }, [attempt])

  const fit = () => {
    if (!mapRef.current) return
    const inView = framed(pinsRef.current, homeRef.current)
    // 그날만 볼 때 먼 역·공항뿐이면 그곳이라도 보여 줘요
    const show = inView.length || !dayOnlyRef.current ? inView : pinsRef.current
    if (show.length) {
      const bounds = new window.kakao.maps.LatLngBounds()
      show.forEach((p) => bounds.extend(new window.kakao.maps.LatLng(p.lat, p.lng)))
      mapRef.current.setBounds(bounds, 80, 50, 60, 50)
      if (mapRef.current.getLevel() < 5) mapRef.current.setLevel(5) // 한 곳뿐이면 너무 가까워져서 동네가 보이게
    } else if (homeRef.current) {
      mapRef.current.setLevel(9)
      mapRef.current.setCenter(new window.kakao.maps.LatLng(homeRef.current.lat, homeRef.current.lng))
    }
  }

  // 여행지 위치를 찾아 두고, 표시할 장소가 없으면 그곳으로 옮겨요
  useEffect(() => {
    homeRef.current = null
    if (!ready || !area) return undefined
    let alive = true
    api(`/api/teams/${teamId}/trip/places/centers?area=${encodeURIComponent(area)}`)
      .then((r) => {
        const home = r.centers.find((c) => c.type !== 'SAVED')
        if (!alive || !home) return
        homeRef.current = home
        if (pinsRef.current.every((p) => p.kind === 'TRANSPORT')) fit()
      })
      .catch(() => {}) // 못 찾으면 전국 지도로 둬요
    return () => {
      alive = false
    }
  }, [ready, teamId, area])

  // 지도 칸 크기가 바뀌면(창 크기, 넓게 보기) 다시 맞춰요
  useEffect(() => {
    if (!ready || typeof ResizeObserver === 'undefined') return undefined
    const ro = new ResizeObserver(() => {
      mapRef.current?.relayout()
      fit()
      // 좁은 화면에서 장소를 골라 지도를 띄웠으면 그곳이 가운데 오게
      const p = selectedRef.current
      if (p) mapRef.current?.setCenter(new window.kakao.maps.LatLng(p.lat, p.lng))
    })
    ro.observe(boxRef.current)
    return () => ro.disconnect()
  }, [ready])

  const shownDays = focusDay ? days.filter((d) => d.day === focusDay) : days
  const shownSaved = focusDay ? [] : saved
  const stops = shownDays.flatMap((d) => d.stops.map((s) => ({ ...s, color: d.color, label: d.label })))

  const picked = [...stops.map((s) => s.place), ...shownSaved].find((p) => p.id === selectedId) ?? null
  const place = picked && kinds.has(picked.kind) ? picked : null // 숨긴 종류면 정보 카드도 안 보여요
  selectedRef.current = place

  // 표시·동선 그리기
  useEffect(() => {
    const kakao = window.kakao
    const map = mapRef.current
    if (!ready || !map) return
    layersRef.current.forEach((l) => l.setMap(null))
    layersRef.current = []
    const pins = []
    const pin = (p, className, text, label, color, z, on = p.id === selectedId) => {
      const pos = new kakao.maps.LatLng(p.lat, p.lng)
      const el = document.createElement('button')
      el.type = 'button'
      el.className = `pl-pin ${className}${on ? ' is-on' : ''}`
      el.textContent = text
      el.title = label
      el.setAttribute('aria-label', label)
      if (color) el.style.setProperty('--pin', color)
      el.addEventListener('click', () => onSelect(p.id))
      const o = new kakao.maps.CustomOverlay({ position: pos, content: el, yAnchor: 1, zIndex: on ? 9 : z })
      o.setMap(map)
      layersRef.current.push(o)
      pins.push(p)
    }
    // 같은 자리에 여러 번 들르면 표시가 포개져서 하나만 보여요. 번호를 모아 하나로 그려요 (예: 1·3)
    const spots = new Map()
    shownDays.forEach((d) => {
      const seen = d.stops.filter((s) => kinds.has(s.place.kind))
      const path = seen.map((s) => new kakao.maps.LatLng(s.place.lat, s.place.lng))
      if (path.length > 1) {
        const line = new kakao.maps.Polyline({ path, strokeWeight: 3, strokeColor: d.color, strokeOpacity: 0.75, strokeStyle: 'solid' })
        line.setMap(map)
        layersRef.current.push(line)
      }
      seen.forEach((s) => {
        const key = `${s.place.lat.toFixed(5)},${s.place.lng.toFixed(5)}`
        if (!spots.has(key)) spots.set(key, [])
        spots.get(key).push({ ...s, color: d.color, label: d.label })
      })
    })
    spots.forEach((list) => {
      const nos = [...new Set(list.map((s) => s.no))]
      const text = nos.length > 3 ? `${nos.slice(0, 2).join('·')}·…` : nos.join('·')
      const main = list.find((s) => s.place.id === selectedId) ?? list[0]
      pin(main.place, `is-stop${text.length > 2 ? ' is-many' : ''}`, text, list.map((s) => `${s.label} ${s.no}번째 ${s.item.title}`).join(', '), main.color, 4)
    })
    shownSaved.filter((p) => kinds.has(p.kind)).forEach((p) => pin(p, `is-saved trip-kind-${p.kind}`, '★', `가고 싶은 곳 ${p.name}`, null, 2))
    pinsRef.current = pins
    dayOnlyRef.current = !!focusDay
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [ready, kinds, days, saved, focusDay, selectedId])

  // 보이는 장소가 달라질 때만 전체가 보이게 맞춰요 (표시를 누를 때는 그대로)
  const fitKey = [...stops.map((s) => s.place.id), ...shownSaved.map((p) => p.id)].join(',')
  useEffect(() => {
    if (ready) fit()
  }, [ready, fitKey])

  useEffect(() => {
    if (!picked) return
    // 숨긴 종류의 장소를 목록에서 골랐으면 그 종류를 다시 보여 줘요
    if (!kinds.has(picked.kind)) setKinds((prev) => new Set(prev).add(picked.kind))
    if (ready) mapRef.current.panTo(new window.kakao.maps.LatLng(picked.lat, picked.lng))
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [ready, selectedId])

  const toggleKind = (k) => setKinds((prev) => {
    const next = new Set(prev)
    if (!next.delete(k)) next.add(k)
    return next
  })

  const back = <button type="button" className="btn btn-secondary btn-sm pl-map-close" onClick={onClose}><Icon name="close" size={14} /> 계획 보기</button>
  if (!JS_KEY) {
    return <div className="pl-map-fail"><KeyNeeded name="VITE_KAKAO_JS_KEY" what="카카오맵 JavaScript" where="frontend/.env.local" />{back}</div>
  }
  if (error) {
    return (
      <div className="pl-map-fail" role="alert">
        <strong>지도를 불러오지 못했어요</strong>
        <p className="muted small">
          {error}. 카카오 디벨로퍼스에서 두 가지를 확인해 주세요. ① 지도 키가 REST API 키가 아니라 JavaScript 키인지
          ② JavaScript 키의 ‘JavaScript SDK 도메인’에 {window.location.origin} 이 있는지
        </p>
        <span className="pl-map-fail-tools">
          <button type="button" className="btn btn-primary btn-sm" onClick={() => { setError(''); setAttempt((n) => n + 1) }}>다시 시도</button>
          {back}
        </span>
      </div>
    )
  }

  // 같은 날 두 번 들러도 날짜는 한 번만 보여요
  const when = place ? stops.filter((s, i) => s.place.id === place.id && i === stops.findIndex((o) => o.place.id === place.id && o.label === s.label)) : []
  return (
    <>
      <div ref={boxRef} className="pl-map-box" role="application" aria-label="여행 지도" />
      <div className="pl-map-top">
        <div className="pl-map-days" role="group" aria-label="지도에 보일 날">
          <button type="button" className={`pl-map-chip${focusDay ? '' : ' is-on'}`} aria-pressed={!focusDay} onClick={() => onFocusDay(null)}>전체</button>
          {days.filter((d) => d.stops.length > 0).map((d) => (
            <button key={d.day} type="button" className={`pl-map-chip${focusDay === d.day ? ' is-on' : ''}`} aria-pressed={focusDay === d.day}
              onClick={() => onFocusDay(focusDay === d.day ? null : d.day)}>
              <span className="pl-dot" style={{ background: d.color }} aria-hidden="true" /> {d.short}
            </button>
          ))}
        </div>
        <button type="button" className="icon-btn pl-map-btn pl-map-wide" onClick={() => onWide(!wide)}
          aria-label={wide ? '지도 작게 보기' : '지도 넓게 보기'} title={wide ? '지도 작게 보기' : '지도 넓게 보기'}>
          <Icon name={wide ? 'minimize' : 'maximize'} size={16} />
        </button>
        {back}
      </div>
      <div className="pl-map-kinds" role="group" aria-label="종류 거르기">
        {PLACE_KINDS.map((k) => (
          <button key={k.key} type="button" aria-pressed={kinds.has(k.key)} className={`pl-map-chip${kinds.has(k.key) ? '' : ' is-off'}`} onClick={() => toggleKind(k.key)}>
            {k.label}
          </button>
        ))}
      </div>
      {ready && stops.length === 0 && shownSaved.length === 0 && (
        <p className="pl-map-empty">장소를 넣으면 여기에 표시돼요</p>
      )}
      {place && (
        <section className="pl-map-card" aria-label={`${place.name} 정보`}>
          <div className="trip-place-top">
            <button type="button" className="trip-place-name" onClick={() => onOpen(place)}>{place.name}</button>
            <button type="button" className="icon-btn" aria-label="정보 닫기" onClick={() => onSelect(null)}><Icon name="close" size={15} /></button>
          </div>
          <p className="trip-place-meta">
            <span className={`trip-kind trip-kind-${place.kind}`}>{kindOf(place.kind).label}</span> {lastCategory(place.category)}
            {when.map((s) => <span key={s.item.id} className="pl-when"><span className="pl-dot" style={{ background: s.color }} /> {s.label}</span>)}
          </p>
          {(place.roadAddress || place.address) && <p className="trip-place-addr">{place.roadAddress || place.address}</p>}
          <div className="pl-map-card-foot">
            <PlaceLinks place={place} />
            <button type="button" className="icon-btn" aria-label={`${place.name} 지우기`} title="지도에서 지우기" onClick={() => onRemovePlace(place)}>
              <Icon name="trash" size={15} />
            </button>
          </div>
        </section>
      )}
    </>
  )
}

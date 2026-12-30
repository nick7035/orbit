import { useEffect, useRef, useState } from 'react'
import { api } from '../../api.js'
import Icon from '../../components/Icon.jsx'
import { loadKakaoMaps } from './kakaoMap.js'

/** 장소 찾기 반경 (카카오 최대) */
export const RADIUS_KM = 20

export const CENTER_TYPES = {
  HALL: '시·군청',
  AREA: '지역 대표 위치',
  PLACE: '이름으로 찾은 곳',
  SAVED: '저장한 장소',
  PICKED: '직접 고른 곳',
}

/**
 * 장소 찾기 결과 위의 기준점 줄: 어디에서 20km 안을 찾았는지 이름·주소로 보여 주고,
 * 지도에서 원으로 확인하거나 기준점을 바꿀 수 있어요.
 */
export function CenterBar({ teamId, area, center: found, places, picked, sortLabel, onPick }) {
  const [mapOpen, setMapOpen] = useState(false)
  const [pickOpen, setPickOpen] = useState(false)
  if (!found) return null
  // 직접 고른 곳은 서버가 주소를 모르니 고를 때 본 주소를 붙여요
  const center = found.type === 'PICKED' && picked?.address && !found.address ? { ...found, address: picked.address } : found
  return (
    <section className="sheet trip-center" aria-label="찾기 기준점">
      <div className="trip-center-row">
        <span className="trip-center-pin" aria-hidden="true"><Icon name="pin" size={16} /></span>
        <div className="trip-center-main">
          <p className="trip-center-title">
            <b>{center.name}</b>에서 반경 <b className="num">{RADIUS_KM}km</b> 안을 찾았어요
            <span className="pill">{CENTER_TYPES[center.type] ?? '기준점'}</span>
          </p>
          <p className="muted small">
            {center.address ? `${center.address} · ` : ''}{sortLabel} · {places.length}곳 · 장소 옆 거리는 이 기준점에서 잰 거리예요
          </p>
        </div>
        <div className="trip-center-actions">
          <button type="button" className={`btn btn-sm ${mapOpen ? 'btn-secondary' : 'btn-ghost'}`} aria-expanded={mapOpen}
            onClick={() => setMapOpen((v) => !v)}>
            <Icon name="pin" size={14} /> {mapOpen ? '지도 닫기' : '지도에서 보기'}
          </button>
          <button type="button" className={`btn btn-sm ${pickOpen ? 'btn-secondary' : 'btn-ghost'}`} aria-expanded={pickOpen}
            onClick={() => setPickOpen((v) => !v)}>
            <Icon name="sliders" size={14} /> 기준점 바꾸기
          </button>
          {!!picked && (
            <button type="button" className="btn btn-ghost btn-sm" onClick={() => onPick(null)}>지역 기본으로</button>
          )}
        </div>
      </div>
      {pickOpen && (
        <CenterPicker key={area} teamId={teamId} area={area} current={center}
          onPick={(c) => { setPickOpen(false); onPick(c) }} />
      )}
      {mapOpen && <CenterMap center={center} places={places} />}
    </section>
  )
}

/** 기준점 후보 목록: 지역의 기본 기준점, 이름으로 찾은 곳, 팀이 저장한 장소 */
function CenterPicker({ teamId, area, current, onPick }) {
  const [data, setData] = useState(null)
  const [error, setError] = useState('')
  const [text, setText] = useState('')
  const [query, setQuery] = useState(area)

  useEffect(() => {
    let alive = true
    setData(null)
    setError('')
    const q = new URLSearchParams()
    if (query.trim()) q.set('area', query.trim())
    api(`/api/teams/${teamId}/trip/places/centers?${q}`)
      .then((r) => alive && setData(r))
      .catch((e) => alive && setError(e.message))
    return () => {
      alive = false
    }
  }, [teamId, query])

  const same = (c) => Math.abs(c.lat - current.lat) < 0.0005 && Math.abs(c.lng - current.lng) < 0.0005
  return (
    <div className="trip-center-pick">
      <form className="trip-center-search" onSubmit={(e) => { e.preventDefault(); setQuery(text.trim() || area) }}>
        <input value={text} onChange={(e) => setText(e.target.value)} maxLength={40}
          placeholder="기준점 이름" aria-label="기준점 찾기" />
        <button type="submit" className="btn btn-secondary btn-sm"><Icon name="search" size={14} /> 찾기</button>
      </form>
      {error && <p className="bad small">{error}</p>}
      {!data && !error && <p className="muted small">후보를 불러오는 중…</p>}
      {data?.message && <p className="muted small">{data.message}</p>}
      {data && data.centers.length === 0 && !data.message && <p className="muted small">맞는 곳이 없어요. 다른 이름으로 찾아 보세요</p>}
      {data && data.centers.length > 0 && (
        <ul className="trip-center-list">
          {data.centers.map((c) => (
            <li key={`${c.name}@${c.lat},${c.lng}`}>
              <button type="button" className={same(c) ? 'is-on' : ''} aria-pressed={same(c)} onClick={() => onPick(c)}>
                <span className="trip-center-list-name"><b>{c.name}</b><span className="pill">{CENTER_TYPES[c.type] ?? ''}</span></span>
                {c.address && <span className="muted small">{c.address}</span>}
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}

/** 기준점 + 반경 원 + 찾은 장소 점 */
function CenterMap({ center, places }) {
  const boxRef = useRef(null)
  const [error, setError] = useState('')
  const [map, setMap] = useState(null)

  // 지도는 한 번만 만들고, 기준점과 장소 표시만 갈아 끼워요 (검색할 때마다 지도가 겹쳐 쌓이지 않게)
  useEffect(() => {
    let alive = true
    const box = boxRef.current
    if (!import.meta.env.VITE_KAKAO_JS_KEY) {
      setError('지도를 보려면 frontend/.env.local 에 카카오맵 JavaScript 키(VITE_KAKAO_JS_KEY)가 필요해요.')
      return undefined
    }
    loadKakaoMaps()
      .then((kakao) => {
        if (alive && box) setMap(new kakao.maps.Map(box, { center: new kakao.maps.LatLng(36.3, 127.8), level: 11 }))
      })
      .catch((e) => alive && setError(e.message))
    return () => {
      alive = false
      setMap(null)
      box?.replaceChildren()
    }
  }, [])

  // 기준점과 반경 원
  const { lat, lng, name } = center
  useEffect(() => {
    if (!map) return undefined
    const kakao = window.kakao
    let alive = true
    const extras = []
    const pos = new kakao.maps.LatLng(lat, lng)
    const circle = new kakao.maps.Circle({
      center: pos, radius: RADIUS_KM * 1000, strokeWeight: 2, strokeColor: '#3b82f6', strokeOpacity: 0.9,
      strokeStyle: 'dash', fillColor: '#3b82f6', fillOpacity: 0.08,
    })
    circle.setMap(map)
    // 지도가 처음 그려질 때 칸 크기를 다시 재고, 원 전체가 보이게 맞춰요
    // 반경을 위도·경도로 바꿔 원을 감싸는 네모를 만들어요
    const dLat = RADIUS_KM / 111
    const dLng = RADIUS_KM / (111 * Math.cos((lat * Math.PI) / 180))
    const box = new kakao.maps.LatLngBounds(
      new kakao.maps.LatLng(lat - dLat, lng - dLng),
      new kakao.maps.LatLng(lat + dLat, lng + dLng),
    )
    const fit = () => {
      map.relayout()
      map.setBounds(box, 8, 8, 8, 8)
    }
    fit()
    window.requestAnimationFrame(() => alive && fit())
    extras.push(circle)

    const pin = document.createElement('div')
    pin.className = 'trip-center-marker'
    pin.textContent = name
    const pinOverlay = new kakao.maps.CustomOverlay({ position: pos, content: pin, yAnchor: 1.3, zIndex: 4 })
    pinOverlay.setMap(map)
    extras.push(pinOverlay)
    const dot = new kakao.maps.Marker({ position: pos })
    dot.setMap(map)
    extras.push(dot)
    return () => {
      alive = false
      extras.forEach((o) => o.setMap(null))
    }
  }, [map, lat, lng, name])

  // 찾은 장소 점
  useEffect(() => {
    if (!map) return undefined
    const kakao = window.kakao
    const dots = []
    for (const p of places) {
      if (p.lat == null || p.lng == null) continue
      const el = document.createElement('span')
      el.className = 'trip-center-dot'
      el.title = p.name
      const o = new kakao.maps.CustomOverlay({ position: new kakao.maps.LatLng(p.lat, p.lng), content: el, zIndex: 2 })
      o.setMap(map)
      dots.push(o)
    }
    return () => dots.forEach((o) => o.setMap(null))
  }, [map, places])

  return (
    <div className="trip-center-map-wrap">
      {error ? <p className="muted small">{error}</p> : <div ref={boxRef} className="trip-center-map" role="img"
        aria-label={`${center.name}을 가운데로 한 반경 ${RADIUS_KM}km 원과 찾은 장소`} />}
      <p className="muted small trip-center-legend">
        <span className="trip-center-legend-ring" aria-hidden="true" /> 찾는 범위 (반경 {RADIUS_KM}km)
        <span className="trip-center-dot is-legend" aria-hidden="true" /> 찾은 장소
      </p>
    </div>
  )
}

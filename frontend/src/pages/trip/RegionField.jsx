import { useCallback, useEffect, useId, useMemo, useRef, useState } from 'react'
import { api } from '../../api.js'
import Icon from '../../components/Icon.jsx'
import { isComposingKey } from '../../ime.js'

/**
 * 날씨 지역 고르기: 목록에서 고르거나, 칸에 적어서 찾아요.
 * 시·도 이름뿐 아니라 도시 이름으로도 찾아요 (예: "속초" → 강원 영동, "서귀포" → 제주).
 * regions: GET /api/weather/regions 의 [{ code, label, city }]
 */
const CITY_HINTS = {
  SEOUL: ['서울'],
  INCHEON: ['인천', '강화', '영종', '을왕리'],
  GYEONGGI: ['경기', '수원', '가평', '양평', '파주', '용인', '포천', '남양주', '이천', '여주', '안산', '대부도'],
  GANGWON_WEST: ['강원', '춘천', '원주', '홍천', '횡성', '평창', '정선', '영월', '화천', '양구', '인제', '철원'],
  GANGWON_EAST: ['강원', '강릉', '속초', '양양', '동해', '삼척', '고성', '주문진', '경포', '설악'],
  DAEJEON: ['대전'],
  SEJONG: ['세종'],
  CHUNGBUK: ['충북', '충청북도', '청주', '충주', '제천', '단양', '보은', '괴산'],
  CHUNGNAM: ['충남', '충청남도', '천안', '아산', '공주', '부여', '보령', '대천', '태안', '서산', '당진'],
  GWANGJU: ['광주'],
  JEONBUK: ['전북', '전라북도', '전주', '군산', '익산', '남원', '무주', '부안', '고창'],
  JEONNAM: ['전남', '전라남도', '목포', '여수', '순천', '담양', '보성', '해남', '완도', '광양', '구례'],
  DAEGU: ['대구'],
  GYEONGBUK: ['경북', '경상북도', '안동', '경주', '포항', '구미', '영주', '문경', '울진', '영덕', '울릉'],
  BUSAN: ['부산', '해운대', '광안리', '기장', '송정'],
  ULSAN: ['울산', '간절곶'],
  GYEONGNAM: ['경남', '경상남도', '창원', '통영', '거제', '남해', '진주', '김해', '하동', '산청', '밀양'],
  JEJU: ['제주', '서귀포', '애월', '성산', '우도', '중문', '협재'],
}

/** 날씨 지역 목록 [regions, error, reload]. 못 받으면 여행지로 날씨 지역을 맞출 수 없어서, 다시 받을 수 있게 error 를 보여 주세요 */
export function useRegions() {
  const [regions, setRegions] = useState([])
  const [error, setError] = useState('')
  const alive = useRef(true)
  const reload = useCallback(() => {
    setError('')
    api('/api/weather/regions')
      .then((list) => alive.current && setRegions(list))
      .catch((e) => alive.current && setError(e.message))
  }, [])
  useEffect(() => {
    alive.current = true
    reload()
    return () => { alive.current = false }
  }, [reload])
  return [regions, error, reload]
}

/** 지역 목록을 못 받았을 때 한 줄 안내 */
export function RegionsFail({ error, onRetry }) {
  if (!error) return null
  return (
    <small className="bad" role="alert">
      날씨 지역 목록을 불러오지 못했어요. <button type="button" className="link-button" onClick={onRetry}>다시 시도</button>
    </small>
  )
}

const norm = (s) => String(s ?? '').replace(/\s+/g, '').toLowerCase()

/** 적은 글자로 지역 찾기 (지역 이름 → 대표 도시 → 다른 도시 순) */
export function matchRegions(regions, text) {
  const q = norm(text)
  if (!q) return regions
  const score = (r) => {
    if (norm(r.label).startsWith(q) || norm(r.city).startsWith(q)) return 0
    if (norm(r.label).includes(q) || norm(r.city).includes(q)) return 1
    if ((CITY_HINTS[r.code] ?? []).some((c) => norm(c).startsWith(q) || q.startsWith(norm(c)))) return 2
    return -1
  }
  return regions.map((r) => [r, score(r)]).filter(([, s]) => s >= 0).sort((a, b) => a[1] - b[1]).map(([r]) => r)
}

/** 여행지 이름으로 지역 하나 짐작 (예: "강릉·속초" → GANGWON_EAST). 못 찾으면 null */
export function guessRegion(regions, destination) {
  const words = String(destination ?? '').split(/[\s·,/]+/).filter(Boolean)
  for (const w of words) {
    const found = matchRegions(regions, w)
    if (found.length === 1 || (found.length && norm(found[0].city) === norm(w))) return found[0].code
    const exact = regions.find((r) => (CITY_HINTS[r.code] ?? []).some((c) => norm(c) === norm(w) && c !== '강원'))
    if (exact) return exact.code
  }
  return null
}

const labelOf = (r) => (r ? `${r.label} (${r.city})` : '')

export default function RegionField({ regions, value, onChange, disabled, placeholder = '지역', id }) {
  const picked = regions.find((r) => r.code === value) ?? null
  const [text, setText] = useState(labelOf(picked))
  const [open, setOpen] = useState(false)
  const [active, setActive] = useState(0)
  const boxRef = useRef(null)
  const listId = useId()

  // 밖에서 값이 바뀌면(불러오기·짐작) 칸 글자도 맞춰요
  useEffect(() => { setText(labelOf(picked)) }, [picked])

  useEffect(() => {
    if (!open) return undefined
    const onDown = (e) => {
      if (!boxRef.current?.contains(e.target)) close()
    }
    document.addEventListener('mousedown', onDown)
    return () => document.removeEventListener('mousedown', onDown)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, picked])

  // 칸 글자가 고른 지역 그대로면 전체 목록, 아니면 찾은 것만
  const shown = useMemo(() => (text === labelOf(picked) ? regions : matchRegions(regions, text)), [regions, text, picked])

  const close = () => {
    setOpen(false)
    setText(labelOf(picked))
  }
  const choose = (r) => {
    onChange(r ? r.code : '')
    setText(labelOf(r))
    setOpen(false)
  }

  const onKeyDown = (e) => {
    if (isComposingKey(e)) return
    if (e.key === 'ArrowDown') {
      e.preventDefault()
      setOpen(true)
      setActive((a) => Math.min(a + 1, shown.length - 1))
    } else if (e.key === 'ArrowUp') {
      e.preventDefault()
      setActive((a) => Math.max(a - 1, 0))
    } else if (e.key === 'Enter' && open) {
      e.preventDefault()
      if (shown[active]) choose(shown[active])
    } else if (e.key === 'Escape' && open) {
      e.stopPropagation()
      e.preventDefault()
      close()
    }
  }

  return (
    <div className="trip-region" ref={boxRef}>
      <input id={id} value={text} disabled={disabled} placeholder={placeholder} autoComplete="off"
        role="combobox" aria-expanded={open} aria-controls={listId} aria-autocomplete="list" aria-label="날씨 지역"
        onFocus={(e) => { e.target.select(); setOpen(true); setActive(0) }}
        onChange={(e) => { setText(e.target.value); setOpen(true); setActive(0) }}
        onKeyDown={onKeyDown} />
      {picked && !disabled && (
        <button type="button" className="trip-region-clear" aria-label="지역 빼기" onClick={() => choose(null)}>
          <Icon name="close" size={14} />
        </button>
      )}
      {open && !disabled && (
        <ul id={listId} className="trip-region-list" role="listbox" aria-label="지역">
          {shown.length === 0 && <li className="muted small trip-region-none">맞는 지역이 없어요. 시·도 이름으로 적어 보세요</li>}
          {shown.map((r, i) => (
            <li key={r.code} role="option" aria-selected={r.code === value}>
              <button type="button" className={`${r.code === value ? 'is-on' : ''}${i === active ? ' is-active' : ''}`}
                onMouseEnter={() => setActive(i)} onClick={() => choose(r)}>
                <b>{r.label}</b> <span className="muted small">{r.city} 기준</span>
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}

/** 고를 수 있는 여행지 (도시 이름 → 지역 코드). 시·도 이름처럼 넓은 말은 빼요 */
const BROAD = new Set(['강원', '경기', '충북', '충청북도', '충남', '충청남도', '전북', '전라북도', '전남', '전라남도', '경북', '경상북도', '경남', '경상남도'])
export const DESTINATIONS = Object.entries(CITY_HINTS)
  .flatMap(([code, cities]) => cities.filter((c) => !BROAD.has(c)).map((name) => ({ name, code })))
  .filter((d, i, all) => all.findIndex((x) => x.name === d.name) === i)

/** 날씨 지역의 대표 여행지 이름 (예: GANGWON_EAST → 강릉). 예전에 지역만 정해 둔 팀의 여행지를 채울 때 써요 */
export function regionHome(code) {
  return (CITY_HINTS[code] ?? []).find((c) => !BROAD.has(c)) ?? ''
}

/** 여행지 칸 아래 한 줄: 날씨 예보를 어느 지역으로 보여 주는지 */
export function RegionHint({ regions, destination, regionCode }) {
  if (!destination.trim() || !regions.length) return null
  const label = regions.find((r) => r.code === regionCode)?.label
  return (
    <small className="muted">
      {label ? `날씨는 ${label} 예보로 보여 줘요` : '날씨 예보도 보려면 목록에 있는 여행지를 골라 주세요'}
    </small>
  )
}

/**
 * 여행지 칸: 직접 적거나(예: 강릉·속초), 목록에서 골라요. 목록에서 고르면 날씨 지역도 함께 정해요.
 * onPick(name, regionCode) 는 목록에서 골랐을 때만, onChange(text) 는 적을 때마다
 */
export function DestinationField({ regions, value, onChange, onPick, disabled, id, placeholder = '여행지' }) {
  const [open, setOpen] = useState(false)
  const [active, setActive] = useState(0)
  const [typed, setTyped] = useState(false) // 적는 중이면 맞는 것만, ▾ 로 열면 전체
  const boxRef = useRef(null)
  const listId = useId()
  const labelOfCode = (code) => regions.find((r) => r.code === code)?.label ?? ''

  useEffect(() => {
    if (!open) return undefined
    const onDown = (e) => {
      if (!boxRef.current?.contains(e.target)) setOpen(false)
    }
    document.addEventListener('mousedown', onDown)
    return () => document.removeEventListener('mousedown', onDown)
  }, [open])

  // 마지막 낱말로 찾아요 ("강릉·속" → "속")
  const last = String(value ?? '').split(/[\s·,/]+/).filter(Boolean).pop() ?? ''
  const shown = useMemo(() => {
    if (!typed || !last) return DESTINATIONS
    const q = norm(last)
    return DESTINATIONS.filter((d) => norm(d.name).startsWith(q) || norm(labelOfCode(d.code)).startsWith(q))
  }, [typed, last, regions])

  const choose = (d) => {
    onPick(d.name, d.code)
    setOpen(false)
    setTyped(false)
  }
  const onKeyDown = (e) => {
    if (isComposingKey(e)) return
    if (e.key === 'ArrowDown') {
      e.preventDefault()
      setOpen(true)
      setActive((a) => Math.min(a + 1, shown.length - 1))
    } else if (e.key === 'ArrowUp') {
      e.preventDefault()
      setActive((a) => Math.max(a - 1, 0))
    } else if (e.key === 'Enter' && open && shown[active]) {
      e.preventDefault()
      choose(shown[active])
    } else if (e.key === 'Escape' && open) {
      e.stopPropagation()
      e.preventDefault()
      setOpen(false)
    }
  }

  return (
    <div className="trip-region trip-dest" ref={boxRef}>
      <input id={id} value={value} disabled={disabled} placeholder={placeholder} maxLength={60} autoComplete="off"
        role="combobox" aria-expanded={open} aria-controls={listId} aria-autocomplete="list"
        onChange={(e) => { onChange(e.target.value); setTyped(true); setOpen(true); setActive(0) }}
        onKeyDown={onKeyDown} />
      {!disabled && (
        <button type="button" className="trip-kind-toggle" aria-label="여행지 목록 열기" aria-expanded={open} aria-controls={listId}
          onClick={() => { setTyped(false); setOpen((o) => !o); setActive(0) }}>
          <Icon name="chevronDown" size={16} />
        </button>
      )}
      {open && !disabled && shown.length > 0 && (
        <ul id={listId} className="trip-region-list trip-dest-list" role="listbox" aria-label="여행지">
          {shown.map((d, i) => (
            <li key={d.name} role="option" aria-selected={d.name === value}>
              <button type="button" className={`${d.name === value ? 'is-on' : ''}${i === active ? ' is-active' : ''}`}
                onMouseEnter={() => setActive(i)} onClick={() => choose(d)}>
                <b>{d.name}</b> <span className="muted small">{labelOfCode(d.code)}</span>
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}

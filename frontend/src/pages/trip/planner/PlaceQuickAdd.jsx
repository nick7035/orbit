import { useEffect, useId, useRef, useState } from 'react'
import { api } from '../../../api.js'
import Icon from '../../../components/Icon.jsx'
import { isComposingKey } from '../../../ime.js'
import { ALL_SEARCHES, TRANSPORT_QUERY, formatDistance, kindOf, lastCategory } from '../placeShared.jsx'

const WAIT_MS = 350
const MAX_RESULTS = 8

const MAX_TRANSPORT = 2
const FEW = 2

const squash = (s) => s.replace(/\s/g, '').toLowerCase()
/** 이름에 적은 말이 들어 있는 곳이 있는지 (교통은 공항·역을 찾는 말일 때만 쳐요) */
const named = (places, query, transport) => places.some((p) => (p.kind === 'TRANSPORT' ? transport : squash(p.name).includes(squash(query))))

/** 모든 종류(맛집·관광·숙소·교통)를 한 번에 찾아 하나로 합쳐요. 교통은 전국에서 찾아요 */
async function searchAll(teamId, query, area, center) {
  const results = await Promise.all(ALL_SEARCHES.map((k) => {
    const q = new URLSearchParams({ ...k, query, sort: 'distance', page: 1 })
    if (area) q.set('area', area)
    if (center) {
      q.set('lat', center.lat)
      q.set('lng', center.lng)
      q.set('centerName', center.name)
    }
    const found = api(`/api/teams/${teamId}/trip/places/search?${q}`)
    // 교통을 못 찾아도 다른 종류는 그대로 보여 줘요
    return k.kind === 'TRANSPORT' ? found.catch(() => ({ state: 'READY', places: [] })) : found
  }))
  const seen = new Set()
  const places = results.flatMap((r) => r.places ?? []).filter((p) => !seen.has(p.externalId) && seen.add(p.externalId))
  // 공항·역을 찾는 말이면 교통 먼저, 그다음 이름이 검색어로 시작하는 곳, 이름에 든 곳, 그다음 가까운 순
  const wantsTransport = TRANSPORT_QUERY.test(query)
  const rank = (p) => (wantsTransport && p.kind === 'TRANSPORT' ? -1 : squash(p.name).startsWith(squash(query)) ? 0 : squash(p.name).includes(squash(query)) ? 1 : 2)
  places.sort((a, b) => rank(a) - rank(b) || (a.distance ?? 1e9) - (b.distance ?? 1e9))
  const bad = results.find((r) => r.state !== 'READY')
  // 지역 이름만 적었을 때 역·터미널이 목록을 다 차지하지 않게
  let rides = 0
  const shown = wantsTransport ? places : places.filter((p) => p.kind !== 'TRANSPORT' || ++rides <= MAX_TRANSPORT)
  return {
    places: shown.slice(0, MAX_RESULTS),
    message: places.length ? '' : bad?.message ?? '',
    // 적은 이름이 든 곳이 있거나 결과가 여럿이면 충분해요 (엉뚱한 한두 곳뿐이면 먼 곳도 찾아봐요)
    enough: named(shown, query, wantsTransport) || shown.filter((p) => p.kind !== 'TRANSPORT').length > FEW,
  }
}

/**
 * 장소 한 줄 추가: 이름을 적으면 바로 아래에 찾은 곳이 떠요. 고르면 onPick(place).
 * 여행지 20km 안에 없으면(제주시에서 성산일출봉 찾기처럼) 그 이름의 위치를 먼저 찾아 그 둘레에서 한 번 더 찾아요.
 * onText 를 주면 지도에 없는 곳도 적은 이름 그대로 넣을 수 있어요.
 * initialText·autoFocus: 이미 있는 이름으로 바로 찾기 시작할 때
 */
export default function PlaceQuickAdd({ teamId, area, placeholder = '장소 추가', onPick, onText, initialText = '', autoFocus = false }) {
  const [text, setText] = useState(initialText)
  const [open, setOpen] = useState(autoFocus)
  const [found, setFound] = useState(null) // { query, places, message }
  const [busy, setBusy] = useState(false)
  const [adding, setAdding] = useState(false)
  const [active, setActive] = useState(-1)
  const [error, setError] = useState('')
  const boxRef = useRef(null)
  const listId = useId()
  const typed = text.trim()
  // 아직 다 치지 않은 자음·모음("88실ㅌ"의 ㅌ)은 빼고 찾아요. 한 글자부터 찾아요
  const query = typed.replace(/[ㄱ-ㅎㅏ-ㅣ]+$/, '').trim()

  useEffect(() => {
    if (!query) {
      setFound(null)
      setBusy(false)
      return undefined
    }
    let alive = true
    setBusy(true)
    const timer = window.setTimeout(async () => {
      try {
        let r = await searchAll(teamId, query, area)
        // 한 글자로는 어디인지 알 수 없어서 먼 곳까지는 찾지 않아요
        if (alive && !r.enough && query.length > 1) {
          const near = await api(`/api/teams/${teamId}/trip/places/centers?area=${encodeURIComponent(query)}`)
          const c = near.state === 'READY' ? near.centers.find((x) => x.type !== 'SAVED') : null
          const far = alive && c ? await searchAll(teamId, query, area, c) : null
          if (far && (r.places.length === 0 || named(far.places, query, false))) r = far
        }
        if (alive) {
          setFound({ query, ...r })
          setActive(-1)
        }
      } catch (e) {
        if (alive) setFound({ query, places: [], message: e.message })
      } finally {
        if (alive) setBusy(false)
      }
    }, WAIT_MS)
    return () => {
      alive = false
      window.clearTimeout(timer)
    }
  }, [teamId, area, query])

  useEffect(() => {
    if (!open) return undefined
    const onDown = (e) => { if (!boxRef.current?.contains(e.target)) setOpen(false) }
    document.addEventListener('mousedown', onDown)
    return () => document.removeEventListener('mousedown', onDown)
  }, [open])

  const typing = query.length > 0
  const options = [
    ...(typing && found?.query === query ? found.places : []).map((place) => ({ place })),
    ...(typing && onText ? [{ text: typed }] : []),
  ]

  const choose = async (o) => {
    if (adding || !o) return
    setAdding(true)
    setError('')
    try {
      await (o.place ? onPick(o.place) : onText(o.text))
      setText('')
      setFound(null)
      setOpen(false)
      setActive(-1)
    } catch (e) {
      setError(e.message)
    } finally {
      setAdding(false)
    }
  }

  const onKeyDown = (e) => {
    if (isComposingKey(e)) return
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
      e.preventDefault()
      setOpen(true)
      if (options.length) setActive((i) => (i + (e.key === 'ArrowDown' ? 1 : i < 0 ? 0 : -1) + options.length) % options.length)
    } else if (e.key === 'Enter') {
      e.preventDefault()
      // 화살표로 고른 줄, 아니면 찾기가 끝난 뒤의 첫 줄
      if (active >= 0) choose(options[active])
      else if (typing && !busy) choose(options[0])
    } else if (e.key === 'Escape' && open) {
      e.stopPropagation()
      setOpen(false)
    }
  }

  const showList = open && typing
  return (
    <div className="pl-add" ref={boxRef}>
      <div className="pl-add-box">
        <Icon name="map-pin" size={16} />
        <input autoFocus={autoFocus} value={text} maxLength={40} placeholder={placeholder} aria-label={placeholder} disabled={adding}
          role="combobox" aria-expanded={showList} aria-controls={listId} aria-autocomplete="list"
          aria-activedescendant={active >= 0 ? `${listId}-${active}` : undefined}
          onFocus={() => setOpen(true)}
          onChange={(e) => { setText(e.target.value); setOpen(true); setActive(-1); setError('') }}
          onKeyDown={onKeyDown} />
        {(busy || adding) && <span className="muted small">{adding ? '넣는 중…' : '찾는 중…'}</span>}
      </div>
      {error && <p className="bad small" role="alert">{error}</p>}
      {showList && (
        <div className="pl-add-pop" id={listId} role="listbox" aria-label="장소 고르기">
          {!busy && found?.query === query && found.places.length === 0 && (
            <p className="pl-add-head">{found.message || '지도에서 찾지 못했어요'}</p>
          )}
          {options.map((o, i) => (
            <button key={o.place ? o.place.externalId ?? o.place.id : 'text'} type="button" role="option" id={`${listId}-${i}`}
              aria-selected={i === active} className={`pl-add-row${i === active ? ' is-on' : ''}`}
              onMouseEnter={() => setActive(i)} onClick={() => choose(o)}>
              {o.place ? (
                <>
                  <span className={`trip-dot trip-kind-${o.place.kind}`} aria-hidden="true">{kindOf(o.place.kind).glyph}</span>
                  <span className="pl-add-text">
                    <b>{o.place.name}</b>
                    <small className="muted">{[lastCategory(o.place.category), o.place.roadAddress || o.place.address].filter(Boolean).join(' · ')}</small>
                  </span>
                  {o.place.distance != null && <small className="muted num">{formatDistance(o.place.distance)}</small>}
                </>
              ) : (
                <>
                  <span className="pl-add-plus" aria-hidden="true"><Icon name="plus" size={14} /></span>
                  <span className="pl-add-text"><b>‘{o.text}’ 그대로 넣기</b><small className="muted">지도에는 표시되지 않아요</small></span>
                </>
              )}
            </button>
          ))}
        </div>
      )}
    </div>
  )
}

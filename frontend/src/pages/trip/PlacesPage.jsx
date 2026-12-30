import { useCallback, useEffect, useRef, useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import { api } from '../../api.js'
import Icon from '../../components/Icon.jsx'
import {
  ALL_SEARCHES, AddScheduleDialog, ApiState, PLACE_KINDS, PlaceDetailModal, PlaceLinks, TRANSPORT_QUERY, formatDistance, kindOf, lastCategory, toSaveBody,
} from './placeShared.jsx'
import { formatDateLabel } from './tripCodes.js'
import { CenterBar } from './PlaceCenter.jsx'
import { menuScope, usePageMenu } from '../../components/AppContextMenu.jsx'

/** 탭의 '전체'(모든 종류)와 분류의 '전체'(고른 종류의 모든 분류) */
const ALL = 'ALL'
const TABS = [{ key: ALL, label: '전체' }, ...PLACE_KINDS]

/** 전체: 모든 종류(또는 분류)를 한 번에 찾아 하나로 합쳐요. 한 종류를 못 찾아도 나머지는 보여 줘요. kinds: 아직 더 받을 종류 */
async function searchAll(search, kinds, sort, query) {
  const got = await Promise.all(kinds.map((k) => search(k)
    .then((r) => ({ k, r }), (e) => ({ k, r: { state: 'ERROR', message: e.message, places: [], end: true } }))))
  const ready = got.filter((g) => g.r.state === 'READY')
  if (!ready.length) return got[0].r
  const seen = new Set()
  const places = ready.flatMap((g) => g.r.places).filter((p) => !seen.has(p.externalId) && seen.add(p.externalId))
  places.sort(sort === 'name' ? (a, b) => a.name.localeCompare(b.name, 'ko') : (a, b) => (a.distance ?? 1e9) - (b.distance ?? 1e9))
  // "부산역"처럼 공항·역을 찾는 말이면 교통을 먼저 (나머지 순서는 그대로)
  if (TRANSPORT_QUERY.test(query.trim())) places.sort((a, b) => (b.kind === 'TRANSPORT') - (a.kind === 'TRANSPORT'))
  const more = ready.filter((g) => !g.r.end).map((g) => g.k)
  return { ...(ready.find((g) => g.r.center) ?? ready[0]).r, places, more, end: !more.length }
}

/**
 * 장소 찾기: 전체 · 맛집 · 관광 명소 · 숙소 · 교통 탭. 카카오 로컬로 기준점에서 20km 안을 찾아요.
 * 기준점은 지역(기본은 여행지)의 시·군청이고, "기준점 바꾸기"로 역·해변·저장한 숙소 같은 곳을 고를 수 있어요.
 * 지역·검색어·세부 분류(관광 명소에는 액티비티도), 거리순·이름순, 상세(관광공사 보강), 즐겨찾기,
 * 일정에 추가 (넣어도 이 화면에 그대로 있어요).
 */
export default function PlacesPage({ teamId, info, reloadBase }) {
  const navigate = useNavigate()
  const [categories, setCategories] = useState(null)
  const [params] = useSearchParams()
  // 주소의 ?kind=STAY 처럼 처음 열 탭 (여행 계획의 "숙소 찾기")
  const [kind, setKind] = useState(() => TABS.find((k) => k.key === params.get('kind'))?.key ?? ALL)
  const [form, setForm] = useState({ area: (info.destination ?? '').split(/[·,/]/)[0].trim(), query: '', code: ALL, sort: 'distance' })
  const [center, setCenter] = useState(null) // 직접 고른 기준점 { name, lat, lng } (없으면 지역의 기준점)
  const [result, setResult] = useState(null)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const [actionError, setActionError] = useState('')
  const [detail, setDetail] = useState(null)
  const [adding, setAdding] = useState(null)
  const [toast, setToast] = useState('')

  // 알림은 잠깐 보였다가 사라져요
  useEffect(() => {
    if (!toast) return undefined
    const t = window.setTimeout(() => setToast(''), 3500)
    return () => window.clearTimeout(t)
  }, [toast])

  const categoriesRef = useRef(null) // 분류 목록을 받는 중이면 다 받고 나서 찾아요
  useEffect(() => {
    categoriesRef.current = api('/api/trip/place-categories').catch(() => ({}))
    categoriesRef.current.then(setCategories)
  }, [])

  const seqRef = useRef(0) // 늦게 온 이전 검색 결과는 버려요
  const lastRef = useRef(null) // 마지막으로 찾은 조건 ("더 보기"는 폼에서 고치다 만 값이 아니라 이 조건으로 이어 받아요)
  const moreRef = useRef([]) // 전체에서 아직 더 받을 종류·분류
  const run = useCallback((next = {}, page = 1) => {
    const seq = ++seqRef.current
    const base = page > 1 && lastRef.current ? lastRef.current
      : { f: { ...form, ...next }, kind: next.kind ?? kind, center: 'center' in next ? next.center : center }
    const f = base.f
    if (page === 1) lastRef.current = base
    const q = new URLSearchParams({ sort: f.sort, page })
    if (f.area.trim()) q.set('area', f.area.trim())
    if (f.query.trim()) q.set('query', f.query.trim())
    if (f.code !== ALL) q.set('code', f.code)
    if (base.center) {
      q.set('lat', base.center.lat)
      q.set('lng', base.center.lng)
      q.set('centerName', base.center.name)
    }
    setLoading(true)
    setError('')
    const search = (k) => api(`/api/teams/${teamId}/trip/places/search?${new URLSearchParams(k)}&${q}`)
    const merged = base.kind === ALL || f.code === ALL // 여러 번 찾아 하나로 합치는지
    const find = async () => {
      if (!merged) return search({ kind: base.kind })
      if (page > 1) return searchAll(search, moreRef.current, f.sort, f.query)
      if (base.kind === ALL) return searchAll(search, ALL_SEARCHES, f.sort, f.query)
      const codes = (await categoriesRef.current)?.[base.kind] ?? []
      return searchAll(search, codes.length ? codes.map((c) => ({ kind: base.kind, code: c.code })) : [{ kind: base.kind }], f.sort, f.query)
    }
    find()
      .then((r) => {
        if (seq !== seqRef.current) return
        // 더 받다가 실패하면 이미 보이는 결과는 그대로 두고 알려만 줘요
        if (merged && page > 1 && r.state !== 'READY') { setActionError(r.message); return }
        moreRef.current = r.more ?? []
        setResult((prev) => {
          if (!(page > 1 && prev)) return r
          // 겹치는 장소는 한 번만 (같은 key 가 두 번 나오지 않게)
          const have = new Set(prev.places.map((p) => p.externalId))
          return { ...r, places: [...prev.places, ...r.places.filter((p) => !have.has(p.externalId))] }
        })
      })
      .catch((e) => { if (seq === seqRef.current) setError(e.message) })
      .finally(() => { if (seq === seqRef.current) setLoading(false) })
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [teamId, form, kind, center])

  // 처음 열 때와 탭을 바꿀 때 바로 찾아요
  useEffect(() => {
    run({ kind, code: ALL, query: '' })
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [teamId, kind])

  // 탭을 바꾸면 검색어·분류는 비워요 (맛집 검색어로 숙소를 찾지 않게)
  const pickKind = (k) => {
    if (k === kind) return
    setForm({ ...form, code: ALL, query: '' })
    setResult(null) // 새 탭 결과가 올 때까지 이전 탭 결과를 보이지 않아요
    setKind(k)
  }

  const markSaved = (externalId, savedId) => setResult((r) => r && ({
    ...r, places: r.places.map((p) => (p.externalId === externalId ? { ...p, savedId } : p)),
  }))

  const toggleSave = async (place) => {
    setActionError('')
    try {
      if (place.savedId) {
        await api(`/api/teams/${teamId}/trip/places/${place.savedId}`, { method: 'DELETE' })
        markSaved(place.externalId, null)
        setDetail((d) => (d && d.externalId === place.externalId ? { ...d, savedId: null } : d))
      } else {
        const list = await api(`/api/teams/${teamId}/trip/places`, { method: 'POST', body: JSON.stringify(toSaveBody(place)) })
        const id = list.find((s) => s.source === 'KAKAO' && s.externalId === place.externalId)?.id
        markSaved(place.externalId, id)
        setDetail((d) => (d && d.externalId === place.externalId ? { ...d, savedId: id } : d))
      }
      reloadBase?.()
    } catch (e) {
      setActionError(e.message)
    }
  }

  usePageMenu(() => ({
    title: '장소 찾기',
    items: [
      ...TABS.filter((k) => k.key !== kind).map((k) => ({ key: `pl-${k.key}`, label: `${k.label} 찾기`, icon: 'search', onSelect: () => pickKind(k.key) })),
      { key: 'pl-again', label: '다시 찾기', icon: 'refresh', disabled: loading, onSelect: () => run() },
      { divider: true },
      { key: 'pl-fav', label: '즐겨찾기 보기', icon: 'star', onSelect: () => navigate(`/teams/${teamId}/favorites`) },
      { key: 'pl-map', label: '지도에서 보기', icon: 'map-pin', onSelect: () => navigate(`/teams/${teamId}/map`) },
    ],
  }))

  const subs = categories?.[kind] ?? []
  const set = (key) => (e) => setForm({ ...form, [key]: e.target.value })
  // 지역을 바꾸면 직접 고른 기준점은 풀어요 (새 지역의 시·군청이 기준)
  const setArea = (e) => {
    setForm({ ...form, area: e.target.value })
    setCenter(null)
  }
  const pickCenter = (c) => {
    const next = c ? { name: c.name, lat: c.lat, lng: c.lng, address: c.address } : null
    setCenter(next)
    run({ center: next })
  }

  return (
    <>
      <header className="trip-head">
        <div>
          <h1 className="title">장소 찾기</h1>
          <p className="muted small">카카오 로컬로 찾고, 한국관광공사 정보로 사진·소개를 보강해요</p>
        </div>
      </header>

      <div className="seg trip-kind-tabs" role="tablist" aria-label="종류">
        {TABS.map((k) => (
          <button key={k.key} type="button" role="tab" aria-selected={kind === k.key}
            className={`seg-btn${kind === k.key ? ' is-on' : ''}`} onClick={() => pickKind(k.key)}>
            {k.label}
          </button>
        ))}
      </div>

      <form className="sheet trip-search" onSubmit={(e) => { e.preventDefault(); run() }}>
        <label className="field">
          <span>지역</span>
          <input value={form.area} onChange={setArea} placeholder="지역" maxLength={40} />
        </label>
        <label className="field">
          <span>검색어 (없으면 지역 주변)</span>
          <input value={form.query} onChange={set('query')} placeholder="검색어" maxLength={40} />
        </label>
        {subs.length > 1 && (
          <label className="field">
            <span>분류</span>
            <select value={form.code} onChange={(e) => { setForm({ ...form, code: e.target.value }); run({ code: e.target.value }) }}>
              <option value={ALL}>전체</option>
              {subs.map((c) => <option key={c.code} value={c.code}>{c.label}</option>)}
            </select>
          </label>
        )}
        <div className="field">
          <span>정렬</span>
          <div className="seg">
            {[['distance', '거리순'], ['name', '이름순']].map(([v, l]) => (
              <button key={v} type="button" className={`seg-btn${form.sort === v ? ' is-on' : ''}`}
                onClick={() => { setForm({ ...form, sort: v }); run({ sort: v }) }}>{l}</button>
            ))}
          </div>
        </div>
        <button type="submit" className="btn btn-primary trip-search-btn" disabled={loading}>
          <Icon name="search" size={15} /> {loading ? '찾는 중…' : '찾기'}
        </button>
      </form>

      {actionError && <p className="error-banner" role="alert">{actionError}</p>}
      <p className="trip-toast" role="status" aria-live="polite">
        {toast && (
          <>
            <Icon name="checkCircle" size={15} /> {toast}
            <button type="button" className="link-button" onClick={() => navigate(`/teams/${teamId}/itinerary`)}>일정 보기</button>
          </>
        )}
      </p>
      {error && (
        <section className="sheet trip-state" role="alert">
          <strong>불러오지 못했어요</strong>
          <p className="muted small">{error}</p>
          <button type="button" className="btn btn-secondary btn-sm" onClick={() => run()}>다시 시도</button>
        </section>
      )}

      {!error && result && <ApiState state={result.state} message={result.message} onRetry={() => run()} />}

      {!error && result?.state === 'READY' && (
        <>
          {result.center ? (
            <CenterBar teamId={teamId} area={result.area} center={result.center} places={result.places} picked={center}
              sortLabel={form.sort === 'name' ? '이름순 (받은 결과 안에서)' : '가까운 순'} onPick={pickCenter} />
          ) : (
            <p className="muted small trip-result-meta">
              {kind === 'TRANSPORT' ? '전국에서 찾았어요' : `${result.area} 주변 20km`} · {form.sort === 'name' ? '이름순 (받은 결과 안에서)' : '가까운 순'} · {result.places.length}곳
            </p>
          )}
          {kind === ALL && lastRef.current?.f.query.trim() && result.places.some((p) => p.kind === 'TRANSPORT') && (
            <p className="muted small trip-result-meta">공항·역·터미널은 전국에서 찾아서 20km 밖의 곳도 나와요</p>
          )}
          {result.places.length === 0 ? (
            <section className="sheet trip-empty"><p>결과가 없어요</p></section>
          ) : (
            <div className="trip-place-grid">
              {result.places.map((p) => (
                <article key={p.externalId} className="sheet trip-place"
                  ref={menuScope(() => ({
                    title: p.name,
                    items: [
                      { key: 'place-open', label: '상세 보기', icon: 'eye', onSelect: () => setDetail(p) },
                      { key: 'place-add', label: '일정에 추가', icon: 'plus', onSelect: () => setAdding(p) },
                      { key: 'place-star', label: p.savedId ? '즐겨찾기에서 빼기' : '즐겨찾기에 저장', icon: 'star', onSelect: () => toggleSave(p) },
                    ],
                  }))}>
                  <div className="trip-place-top">
                    <button type="button" className="trip-place-name" onClick={() => setDetail(p)}>{p.name}</button>
                    <button type="button" className={`icon-btn trip-star${p.savedId ? ' is-on' : ''}`}
                      aria-label={p.savedId ? `${p.name} 즐겨찾기 빼기` : `${p.name} 즐겨찾기`} aria-pressed={!!p.savedId}
                      onClick={() => toggleSave(p)}>
                      <Icon name="star" size={17} filled={!!p.savedId} />
                    </button>
                  </div>
                  <p className="trip-place-meta">
                    {kind === ALL && <><span className={`trip-kind trip-kind-${p.kind}`}>{kindOf(p.kind).label}</span> </>}
                    {lastCategory(p.category)}{p.distance != null && <> · <span className="num" title={result.center ? `${result.center.name}에서` : undefined}>{formatDistance(p.distance)}</span></>}
                  </p>
                  {(p.roadAddress || p.address) && <p className="trip-place-addr">{p.roadAddress || p.address}</p>}
                  {p.phone && <p className="trip-place-addr num">{p.phone}</p>}
                  <div className="trip-place-foot">
                    <PlaceLinks place={p} />
                    <button type="button" className="btn btn-secondary btn-sm" onClick={() => setAdding(p)}>
                      <Icon name="plus" size={13} /> 일정
                    </button>
                  </div>
                </article>
              ))}
            </div>
          )}
          {!result.end && result.places.length > 0 && (
            <button type="button" className="btn btn-secondary trip-more" disabled={loading} onClick={() => run({}, result.page + 1)}>
              {loading ? '불러오는 중…' : '더 보기'}
            </button>
          )}
        </>
      )}

      {detail && (
        <PlaceDetailModal teamId={teamId} place={detail} saved={!!detail.savedId}
          onClose={() => setDetail(null)}
          onToggleSave={() => toggleSave(detail)}
          onAddSchedule={() => { setAdding(detail); setDetail(null) }} />
      )}
      {adding && (
        <AddScheduleDialog teamId={teamId} place={adding} info={info}
          onClose={() => setAdding(null)}
          onDone={(day) => {
            const name = adding.name
            setAdding(null)
            if (info?.favoriteReady) {
              markSaved(adding.externalId, null) // 일정에 넣은 곳은 가고 싶은 곳에서 빠져요
              reloadBase?.()
            } else {
              // DB 업데이트 전에는 일정에 넣으면 즐겨찾기에도 저장돼요. 별표를 맞춰요 (조용히: 실패해도 일정은 이미 들어갔어요)
              api(`/api/teams/${teamId}/trip/places`).then((list) => {
                setResult((r) => r && ({ ...r, places: r.places.map((p) => {
                  const s = list.find((x) => x.source === (p.source ?? 'KAKAO') && x.externalId === p.externalId)
                  return s ? { ...p, savedId: s.id } : p
                }) }))
                reloadBase?.()
              }).catch(() => {})
            }
            setToast(`${name}: ${formatDateLabel(day)} 일정에 넣었어요`)
          }} />
      )}
    </>
  )
}

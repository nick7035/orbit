import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { Link, useNavigate } from 'react-router-dom'
import { api, upload } from '../../../api.js'
import { useWorkspace } from '../../../components/AppShell.jsx'
import Avatar from '../../../components/Avatar.jsx'
import Icon from '../../../components/Icon.jsx'
import { useAsk } from '../../../components/AskDialog.jsx'
import { usePageMenu } from '../../../components/AppContextMenu.jsx'
import { visibleMenus } from '../../../teamMenus.js'
import { ScheduleDialog } from '../ItineraryPage.jsx'
import { TripError } from '../TripPage.jsx'
import { regionHome } from '../RegionField.jsx'
import { useDayWeather } from '../DayWeather.jsx'
import { AddScheduleDialog, PlaceDetailModal, toSaveBody } from '../placeShared.jsx'
import { SCHEDULE_CHANGED, findOverlap, formatDateLabel, formatShort, formatWon, sortDay, tripDays } from '../tripCodes.js'
import PlanOutline, { useRemembered } from './PlanOutline.jsx'
import Splitter, { useSplit } from '../../../components/Splitter.jsx'
import PlannerDay from './PlannerDay.jsx'
import PlannerMap from './PlannerMap.jsx'
import { Explore, MoneySection, PackingSection, PhotoSection, Section, Wishlist } from './PlannerSections.jsx'
import { useTripData } from '../useTripData.js'
import { dayColor, freeStart, openTripAi, schedulePatch, splitPercent, undoPatch } from './plannerLib.js'
import { josa } from '../../../josa.js'
import './planner.css'

const REFRESH_MS = 60_000
/** 지도를 옆에 두지 못하고 버튼으로 덮어 띄우는 너비 (planner.css 와 같은 값) */
const NARROW = '(max-width: 1080px)'

/**
 * 여행 계획: 사이드바 메뉴 아래 목차 · 가운데 계획(둘러보기 → 가고 싶은 곳 → 날짜별 일정 → 경비 → 준비물 → 사진첩) · 오른쪽 지도.
 * 가운데에서 고르면 지도가 따라오고, 지도에서 고르면 정보가 떠요. 표로 된 예전 화면(ItineraryPage)은 /itinerary?view=table 주소로만 열려요.
 * start: 처음 보여 줄 곳 ('map' 이면 지도를 넓게, 'saved'·'packing' 이면 그 구역으로)
 */
export default function TripPlanner({ teamId, team, dash, start, reloadBase }) {
  const { info, members } = dash
  const navigate = useNavigate()
  const base = `/teams/${teamId}`
  const menus = useMemo(() => new Set(visibleMenus(team).map((m) => m.key)), [team])
  const hasMap = menus.has('map')
  const hasWish = menus.has('favorites')
  // 여행지가 여러 곳이면 첫 곳. 예전에 날씨 지역만 정해 둔 팀은 그 지역의 대표 도시
  const area = (info.destination ?? '').split(/[·,/]/).map((s) => s.trim()).find(Boolean) || regionHome(info.regionCode)

  const [items, setItems] = useState(null)
  const [places, setPlaces] = useState(null)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState(null) // { text, bad }
  const [selectedId, setSelectedId] = useState(null)
  const [focusDay, setFocusDay] = useState(null)
  const [wide, setWide] = useState(hasMap && start === 'map')
  const [split, setSplit] = useSplit('orbit.trip.split') // 가운데 선을 끌어서 정한 크기
  const [resizing, setResizing] = useState(false)
  const [mapOpen, setMapOpen] = useState(hasMap && start === 'map') // 좁은 화면에서 지도를 덮어 띄웠는지
  const [spy, setSpy] = useState('top')
  const [drag, setDrag] = useState(null)
  // 목차는 사이드바의 "여행 계획" 아래에 그려요 (접었는지는 이 브라우저에 기억)
  const { planSlot, closeMenu } = useWorkspace()
  const [outlineOpen, setOutlineOpen] = useRemembered('orbit.trip.outline', true)
  const [daysOpen, setDaysOpen] = useRemembered('orbit.trip.outlineDays', false)
  const coverRef = useRef(null)
  const [covering, setCovering] = useState(false)
  const [editing, setEditing] = useState(null)
  const [placing, setPlacing] = useState(null) // 일정에 넣으려고 고른 장소 { place, day, startTime, durationMinutes }
  const [autoDone, setAutoDone] = useState(!!info.autoDone)
  const [autoSaving, setAutoSaving] = useState(false)
  const [detail, setDetail] = useState(null)
  const ask = useAsk()
  const weather = useDayWeather(teamId)

  const fail = useCallback((text) => setNotice({ text, bad: true }), [])
  const say = useCallback((text) => setNotice({ text }), [])
  useEffect(() => {
    if (!notice) return undefined
    const t = window.setTimeout(() => setNotice(null), notice.bad ? 7000 : 3500)
    return () => window.clearTimeout(t)
  }, [notice])

  const moneyData = useTripData(`/api/teams/${teamId}/trip/expenses`, menus.has('expenses'))
  const packingData = useTripData(`/api/teams/${teamId}/trip/packing`, menus.has('packing'))
  const { data: money, load: loadMoney } = moneyData
  const { data: packing, load: loadPacking } = packingData

  // 가장 늦게 시작한 요청의 응답만 받아요. 저장하면 seq 가 올라가서, 그 전에 나간 불러오기가 화면을 되돌리지 않아요
  const seq = useRef(0)
  const loaded = useRef(false)
  const load = useCallback((quiet) => {
    const mine = ++seq.current
    return Promise.all([api(`/api/teams/${teamId}/trip/schedule`), api(`/api/teams/${teamId}/trip/places/map`)])
      .then(([s, p]) => {
        if (mine !== seq.current) return
        loaded.current = true
        setError('')
        setItems(s)
        setPlaces(p)
      })
      .catch((e) => {
        if (mine !== seq.current || quiet === true) return
        if (loaded.current) fail(e.message)
        else setError(e.message)
      })
  }, [teamId, fail])
  useEffect(() => { load() }, [load])
  useEffect(() => {
    const again = () => load(true)
    window.addEventListener(SCHEDULE_CHANGED, again)
    return () => window.removeEventListener(SCHEDULE_CHANGED, again)
  }, [load])
  // 팀원이 바꾼 내용: 보고 있는 동안 1분마다, 다른 탭에서 돌아왔을 때 조용히 다시 불러요
  useEffect(() => {
    const quiet = () => {
      if (document.hidden) return
      load(true)
      loadMoney()
      loadPacking()
    }
    const timer = window.setInterval(quiet, REFRESH_MS)
    document.addEventListener('visibilitychange', quiet)
    return () => {
      window.clearInterval(timer)
      document.removeEventListener('visibilitychange', quiet)
    }
  }, [load, loadMoney, loadPacking])

  const trip = useMemo(() => tripDays(info), [info])
  const byId = useMemo(() => Object.fromEntries((places ?? []).map((p) => [p.id, p])), [places])
  const plans = useMemo(() => {
    const days = [...new Set([...trip, ...(items ?? []).map((i) => i.day)])].sort()
    return days.map((day, at) => {
      const n = trip.length ? trip.indexOf(day) : at
      return {
        day, byId, outside: n < 0, color: dayColor(n), title: n < 0 ? '기간 밖' : `${n + 1}일차`,
        items: sortDay((items ?? []).filter((i) => i.day === day)),
      }
    })
  }, [trip, items, byId])
  const mapDays = useMemo(() => plans.map((d) => ({
    day: d.day, color: d.color, label: d.title, short: `${d.title} ${formatShort(d.day)}`,
    stops: d.items.map((item, i) => ({ item, no: i + 1, place: byId[item.placeId] })).filter((s) => s.place?.lat != null),
  })), [plans, byId])
  const wish = useMemo(() => (places ?? []).filter((p) => p.favorite), [places])
  const usedIds = useMemo(() => new Set((items ?? []).map((i) => i.placeId).filter(Boolean)), [items])
  const unplaced = useMemo(() => wish.filter((p) => !usedIds.has(p.id)), [wish, usedIds])
  const mapSaved = useMemo(() => unplaced.filter((p) => p.lat != null), [unplaced])
  const savedKeys = useMemo(() => new Set(wish.map((p) => p.externalId)), [wish])
  const clashIds = useMemo(() => new Set(plans.flatMap((d) => d.items.filter((i) => findOverlap(d.items, i)).map((i) => i.id))), [plans])

  // 고른 날·장소가 사라지면 풀어요
  const focused = focusDay && mapDays.some((d) => d.day === focusDay) ? focusDay : null
  const selected = selectedId != null && byId[selectedId] ? selectedId : null

  // 목차에서 누른 구역. 페이지 끝 쪽 구역은 맨 위까지 못 올라와서 위치로는 알 수 없어요.
  // 옮겨 가는 스크롤이 멈출 때까지 붙잡아 두고, 그 뒤에 직접 스크롤하면 다시 위치를 따라가요
  const pinned = useRef(null)
  const holdPin = () => {
    clearTimeout(pinned.current.timer)
    pinned.current.timer = setTimeout(() => { if (pinned.current) pinned.current.settled = true }, 200)
  }
  const pin = (id) => {
    clearTimeout(pinned.current?.timer)
    pinned.current = { id, settled: false }
    holdPin()
    setSpy(id)
  }
  const jump = (id) => {
    pin(id)
    const calm = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches
    document.getElementById(`pl-${id}`)?.scrollIntoView({ behavior: calm ? 'auto' : 'smooth', block: 'start' })
  }

  // 목차에 지금 보는 구역 표시
  const isReady = !!items && !!places
  useEffect(() => {
    if (!isReady) return undefined
    let frame = 0
    const update = () => {
      frame = 0
      if (pinned.current) return
      const spots = [...document.querySelectorAll('.pl-doc [data-spy]')]
      const atEnd = window.scrollY > 0 && window.innerHeight + window.scrollY >= document.documentElement.scrollHeight - 4
      // 맨 아래까지 내렸으면 마지막 구역
      const now = atEnd ? spots.at(-1) : spots.filter((el) => el.getBoundingClientRect().top <= 140).at(-1)
      setSpy(now?.dataset.spy ?? 'top')
    }
    const unpin = () => {
      clearTimeout(pinned.current?.timer)
      pinned.current = null
    }
    const onScroll = () => {
      if (pinned.current?.settled) unpin()
      else if (pinned.current) holdPin()
      if (!frame) frame = requestAnimationFrame(update)
    }
    window.addEventListener('scroll', onScroll, { passive: true })
    // 옮겨 가는 도중에 휠이나 손가락으로 직접 움직이면 바로 풀어요
    window.addEventListener('wheel', unpin, { passive: true })
    window.addEventListener('touchmove', unpin, { passive: true })
    update()
    return () => {
      unpin()
      window.removeEventListener('scroll', onScroll)
      window.removeEventListener('wheel', unpin)
      window.removeEventListener('touchmove', unpin)
      cancelAnimationFrame(frame)
    }
  }, [isReady])

  // 처음 보여 줄 구역으로 한 번만. 준비물은 위에 있는 경비까지 그려져야 자리가 밀리지 않아요
  const started = useRef(false)
  const startReady = isReady && (start !== 'packing' || (!!packing && (!!money || !!moneyData.error || !menus.has('expenses'))))
  useEffect(() => {
    if (!startReady || started.current || (start !== 'saved' && start !== 'packing')) return
    started.current = true
    pin(start)
    document.getElementById(`pl-${start}`)?.scrollIntoView({ block: 'start' })
  }, [startReady, start])

  /** 저장하고 다시 불러오기. 실패하면 알리고 던져요 (입력칸이 글을 지우지 않게) */
  const run = async (promise) => {
    seq.current += 1
    try {
      return await promise
    } catch (e) {
      fail(e.message)
      throw e
    } finally {
      load(true)
      reloadBase()
    }
  }
  const quietly = (p) => p.catch(() => {})
  const url = (path) => `/api/teams/${teamId}/trip/${path}`
  const post = (path, body) => api(url(path), { method: 'POST', body: JSON.stringify(body) })
  const send = (item, patch) => api(url(`schedule/${item.id}`), { method: 'PATCH', body: JSON.stringify(schedulePatch(item, patch)) })
  const patchLocal = (id, patch) => setItems((prev) => prev.map((i) => (i.id === id ? { ...i, ...patch } : i)))
  /** 화면을 먼저 바꾸고 저장해요. 실패하면 화면도 되돌리고 던져요 (새로 불러오기까지 실패해도 저장된 것처럼 남지 않게) */
  const change = (item, patch, request) => {
    patchLocal(item.id, patch)
    return run(request).catch((e) => {
      setItems((prev) => undoPatch(prev, item, patch))
      throw e
    })
  }
  const onDay = (day) => items.filter((i) => i.day === day)

  /** 장소를 일정에 넣기: 날짜·시간을 정하는 창을 열어요 (시작 시간은 그날 마지막 일정 뒤로 미리 채워 둬요) */
  const startOn = (day) => freeStart(onDay(day)) ?? ''
  const addPlace = (day, place) => {
    const first = day ?? focused ?? trip[0]
    setPlacing({ place, day: first, startTime: startOn(first), durationMinutes: 60 })
  }

  const actions = {
    addPlace,
    select: (id) => {
      setSelectedId(id)
      // 좁은 화면에서는 지도가 가려져 있어서, 고른 곳이 보이게 띄워요
      if (id != null && window.matchMedia?.(NARROW).matches) setMapOpen(true)
      // 한 날만 보고 있는데 그날에 없는 곳을 고르면 전체 보기로
      if (focused && id != null && !mapDays.find((d) => d.day === focused)?.stops.some((s) => s.place.id === id)) setFocusDay(null)
    },
    focusDay: (day) => setFocusDay(focused === day ? null : day),
    edit: setEditing,
    openPlace: (p) => setDetail(p.id ? { ...p, savedId: p.favorite ? p.id : null } : p),
    addDetailed: (day) => setEditing({ day }),
    addText: (day, text) => setEditing({ day, title: text, placeName: text, kindLabel: '관광', startTime: freeStart(onDay(day)), presetTime: true }),
    savePlace: async (p) => {
      const list = await run(post('places', toSaveBody(p)))
      const id = list.find((x) => x.externalId === p.externalId)?.id
      setPlaces((prev) => [...prev.filter((x) => !list.some((y) => y.id === x.id)), ...list])
      setDetail((d) => (d?.externalId === p.externalId ? { ...d, savedId: id } : d))
      if (id) setSelectedId(id)
    },
    unsave: async (p) => {
      const id = p.savedId ?? p.id
      if (usedIds.has(id)) {
        const ok = await ask.confirm({
          title: '가고 싶은 곳에서 뺄까요?', confirmText: '빼기', danger: true,
          description: info.favoriteReady ? `${josa(`"${p.name}"`, '을', '를')} 넣은 일정은 그대로 남아요.` : '일정은 남고 장소 이름만 남아요.',
        })
        if (!ok) return
      }
      setDetail(null)
      quietly(run(api(url(`places/${id}`), { method: 'DELETE' })))
    },
    /** 장소를 지도에서 지우기: 이 장소로 넣은 일정도 같이 지워요 */
    removePlace: async (p) => {
      const linked = items.filter((i) => i.placeId === p.id).map((i) => i.id)
      const ok = await ask.confirm({
        title: '장소를 지울까요?', danger: true, confirmText: '지우기',
        description: linked.length
          ? `${josa(`"${p.name}"`, '이', '가')} 사라지고, 이 장소로 넣은 일정 ${linked.length}개도 같이 지워져요.`
          : `${josa(`"${p.name}"`, '이', '가')} 지도와 가고 싶은 곳에서 사라져요.`,
      })
      if (!ok) return
      setSelectedId(null)
      // 보여 준 일정과 지금 일정이 다르면 서버가 지우지 않고 알려 줘요
      quietly(run(api(url(`places/${p.id}?withSchedule=true&schedules=${linked.join(',')}`), { method: 'DELETE' })))
    },
    /** 직접 적은 일정을 지도의 장소와 잇기 (이름·시간은 그대로) */
    link: async (item, p) => {
      const saved = await run(send(item, p.source ? { place: toSaveBody(p), placeId: null, placeName: p.name } : { placeId: p.id, placeName: p.name }))
      if (saved.placeId) setSelectedId(saved.placeId)
    },
    /** 실패하면 던져요 (메모 칸이 적은 글을 지우지 않게) */
    patch: (item, patch) => change(item, patch, send(item, patch)),
    toggleDone: (item) => {
      const patch = { done: !item.done }
      quietly(change(item, patch, api(url(`schedule/${item.id}/done`), { method: 'PATCH', body: JSON.stringify(patch) })))
    },
    remove: async (item) => {
      const ok = await ask.confirm({ title: '일정을 지울까요?', description: `"${item.title}" 일정이 사라져요.`, danger: true, confirmText: '지우기' })
      if (ok) quietly(run(api(url(`schedule/${item.id}`), { method: 'DELETE' })))
      return ok
    },
    /** 끌어다 놓기: 시간이 겹치면 그날 마지막 일정 뒤로 */
    drop: (what, day) => {
      if (what.place) {
        addPlace(day, what.place)
        return
      }
      const clash = findOverlap(onDay(day), { ...what.stop, day })
      const patch = clash ? { day, startTime: freeStart(onDay(day)) } : { day }
      change(what.stop, patch, send(what.stop, patch)).then(() => {
        const moved = `${formatDateLabel(day)}로 옮겼어요.`
        say(clash ? `${moved} 시간이 겹쳐서 ${patch.startTime ? `${patch.startTime} 시작으로` : '시간 미정으로'} 바꿨어요` : moved)
      }, () => {})
    },
  }

  const pickCover = (e) => {
    const file = e.target.files?.[0]
    e.target.value = ''
    if (!file) return
    setCovering(true)
    upload(url('cover'), file).promise
      .then(() => { say('대표 사진을 바꿨어요'); reloadBase() })
      .catch((err) => fail(err.message))
      .finally(() => setCovering(false))
  }

  /** 시간이 지난 일정을 저절로 완료로 (팀 전체 설정) */
  const toggleAuto = () => {
    setAutoSaving(true)
    api(url('auto-done'), { method: 'PUT', body: JSON.stringify({ enabled: !autoDone }) })
      .then((i) => { setAutoDone(!!i.autoDone); load(true) })
      .catch((e) => fail(e.message))
      .finally(() => setAutoSaving(false))
  }

  usePageMenu(() => ({
    title: '여행 계획',
    items: [
      { key: 'pp-ai', label: 'AI 추천 열기', icon: 'sparkles', onSelect: openTripAi },
      hasMap && { key: 'pp-all', label: '지도에 모든 날 보기', icon: 'map-pin', disabled: !focused, onSelect: () => setFocusDay(null) },
      menus.has('places') && { key: 'pp-find', label: '장소 자세히 찾기', icon: 'search', onSelect: () => navigate(`${base}/places`) },
    ],
  }))

  if (error) return <div className="page"><TripError message={error} onRetry={() => load()} /></div>
  if (!isReady) return <div className="page"><p className="muted">여행 계획을 불러오는 중…</p></div>

  const settings = `${base}/settings?tab=trip`
  const hasStay = items.some((i) => i.kind === 'CHECK_IN')
  const outline = [
    { id: 'top', label: '개요' },
    area && menus.has('places') && { id: 'explore', label: '둘러보기', sub: true },
    hasWish && { id: 'saved', label: '가고 싶은 곳', sub: true },
    { id: 'days', label: '일정', fold: true },
    ...(daysOpen ? plans.map((d) => ({ id: `day-${d.day}`, label: formatDateLabel(d.day), sub: true, count: d.items.length })) : []),
    menus.has('expenses') && { id: 'money', label: '여행 경비' },
    menus.has('packing') && { id: 'packing', label: '준비물' },
    menus.has('photos') && { id: 'photos', label: '사진첩' },
  ].filter(Boolean)
  // "지도 넓게 보기"를 켠 동안은 그 크기가 먼저예요. 선을 끌면 끈 크기로 바뀌어요
  const sized = resizing || (split != null && !wide)
  // 날짜 목록을 접어 두면 날짜를 보는 동안 "일정" 에 불을 켜요
  const here = !daysOpen && spy.startsWith('day-') ? 'days' : spy

  return (
    <div className={`pl${hasMap ? '' : ' is-nomap'}${sized ? ' is-sized' : wide ? ' is-wide' : ''}${resizing ? ' is-resizing' : ''}${mapOpen ? ' is-map' : ''}${drag ? ' is-dragging' : ''}`}
      style={split != null ? { '--pl-split': `${split}%` } : undefined}>
      {planSlot && createPortal((
        <PlanOutline list={outline} here={here} open={outlineOpen} onOpen={setOutlineOpen} daysOpen={daysOpen} onDays={setDaysOpen}
          onJump={(id) => { closeMenu(); setMapOpen(false); jump(id) }} />
      ), planSlot)}

      <div className="pl-doc">
        <header id="pl-top" data-spy="top" className="pl-cover">
          <div className="pl-cover-photo" style={info.coverUrl ? { backgroundImage: `url(${info.coverUrl})` } : undefined}>
            {info.canEdit && (
              <>
                <input ref={coverRef} type="file" accept="image/png,image/jpeg,image/webp" hidden onChange={pickCover} />
                <button type="button" className="btn btn-secondary btn-sm" disabled={covering} title="PNG·JPG·WEBP, 5MB 까지" onClick={() => coverRef.current?.click()}>
                  <Icon name="image" size={14} /> {covering ? '올리는 중…' : info.coverUrl ? '사진 바꾸기' : '대표 사진 넣기'}
                </button>
              </>
            )}
          </div>
          <div className="pl-cover-card">
            <h1>{team.name}</h1>
            <div className="pl-cover-row">
              <span className="pl-cover-when">
                <Icon name="calendar" size={15} />
                <span>{info.startDate ? `${formatDateLabel(info.startDate)} – ${formatDateLabel(info.endDate ?? info.startDate)}` : '날짜 미정'}</span>
                {info.destination && <span>· {info.destination}</span>}
                {dash.phase === 'BEFORE' && <b className="num">{dash.days === 0 ? '오늘 출발' : `D-${dash.days}`}</b>}
                {dash.phase === 'DURING' && <b className="num">여행 {dash.days}일째</b>}
              </span>
              <span className="pl-people">
                {members.slice(0, 5).map((m) => <span key={m.id} title={m.name}><Avatar user={m} size="sm" /></span>)}
                {members.length > 5 && <small className="muted num">+{members.length - 5}</small>}
                {!team.archivedAt && <Link className="icon-btn" to={`${base}/settings?tab=invites`} aria-label="친구 초대하기" title="친구 초대하기"><Icon name="plus" size={16} /></Link>}
              </span>
            </div>
            <div className="pl-cover-tools">
              {menus.has('calendar') && <Link className="btn btn-secondary btn-sm" to={`${base}/calendar`}><Icon name="calendar" size={14} /> 캘린더</Link>}
              {info.canEdit && <Link className="btn btn-secondary btn-sm" to={settings}><Icon name="edit" size={14} /> 여행 정보</Link>}
            </div>
          </div>
        </header>

        <div className="pl-glance">
          <button type="button" onClick={() => jump('days')}><span>일정</span><b className="num">{items.length}개</b></button>
          {menus.has('expenses') && <button type="button" onClick={() => jump('money')}><span>쓴 돈</span><b className="num">{money ? formatWon(money.summary.total) : '–'}</b></button>}
          {menus.has('packing') && <button type="button" onClick={() => jump('packing')}><span>챙긴 준비물</span><b className="num">{packing ? `${packing.doneCount}/${packing.total}` : '–'}</b></button>}
        </div>

        {menus.has('places') && (
          <Explore teamId={teamId} area={area} savedKeys={savedKeys} onSave={hasWish ? (p) => quietly(actions.savePlace(p)) : null} onOpen={actions.openPlace}
            findTo={`${base}/places`} />
        )}
        {hasWish && <Wishlist teamId={teamId} area={area} list={wish} plans={plans} selectedId={selected} hasMap={hasMap} onDrag={setDrag} actions={actions} />}

        <Section id="days" title="일정" tools={(
          <>
            {info.startDate && <span className="muted small num">{trip.length > 1 ? `${trip.length - 1}박 ${trip.length}일` : '당일'}</span>}
            {info.autoDoneReady && (
              <label className={`trip-switch${info.canEdit ? '' : ' is-locked'}`}
                title={info.canEdit ? '일정 끝 시간이 지나면 완료로 바꿔요. 직접 푼 일정은 다시 체크하지 않아요.' : '리더·관리자만 바꿀 수 있어요'}>
                <input type="checkbox" role="switch" checked={autoDone} disabled={!info.canEdit || autoSaving} onChange={toggleAuto} />
                <span className="trip-switch-track" aria-hidden="true"><span /></span>
                <span className="trip-switch-text">시간 지나면 자동 완료</span>
              </label>
            )}
          </>
        )}>
          {!info.startDate && (
            <p className="trip-note">여행 날짜가 없어요. {info.canEdit && <Link to={settings}>여행 날짜 설정</Link>}</p>
          )}
          {trip.length > 1 && !hasStay && (
            <div className="pl-stay-note">
              <Icon name="moon" size={17} />
              <span>아직 숙소가 없어요</span>
              {menus.has('places') && <Link className="btn btn-secondary btn-sm" to={`${base}/places?kind=STAY`}>숙소 찾기</Link>}
            </div>
          )}
        </Section>
        {plans.map((d) => (
          <PlannerDay key={d.day} teamId={teamId} area={area} plan={d} weather={weather} clashIds={clashIds} selectedId={selected} hasMap={hasMap}
            drag={drag} onDrag={setDrag} actions={actions} />
        ))}

        {menus.has('expenses') && <MoneySection teamId={teamId} info={info} members={members} source={moneyData} to={`${base}/expenses`} />}
        {menus.has('packing') && <PackingSection teamId={teamId} source={packingData} onError={fail} />}
        {menus.has('photos') && <PhotoSection teamId={teamId} to={`${base}/photos`} />}
      </div>

      {hasMap && <Splitter className="pl-split" label="계획과 지도 크기 조절" varName="--pl-split" percent={splitPercent} fallback={60}
        value={split} resizing={resizing} onResizing={setResizing} onChange={(next) => { setWide(false); setSplit(next) }} />}
      {hasMap && <aside className="pl-map" aria-label="지도">
        <PlannerMap teamId={teamId} area={area} days={mapDays} saved={mapSaved} focusDay={focused} onFocusDay={setFocusDay} selectedId={selected} onSelect={actions.select}
          onOpen={actions.openPlace} onRemovePlace={actions.removePlace} wide={wide} onWide={setWide} onClose={() => setMapOpen(false)} />
      </aside>}
      {hasMap && <button type="button" className="btn btn-primary pl-map-open" onClick={() => setMapOpen(true)}><Icon name="map-pin" size={16} /> 지도 보기</button>}

      <div className="pl-notice" role="status" aria-live="polite">
        {notice && <p className={notice.bad ? 'is-bad' : ''}>{notice.text}</p>}
      </div>

      {editing && (
        <ScheduleDialog teamId={teamId} item={editing} days={trip} items={items} onClose={() => setEditing(null)}
          onDelete={async (item) => { if (await actions.remove(item)) setEditing(null) }}
          onSaved={() => { setEditing(null); load(); reloadBase() }}
          onAdded={() => { load(); reloadBase() }} />
      )}
      {placing && (
        <AddScheduleDialog teamId={teamId} place={placing.place} info={info} initial={placing} startOn={startOn} onClose={() => setPlacing(null)}
          onDone={(day) => { setPlacing(null); say(`${formatDateLabel(day)}에 넣었어요`); load(); reloadBase() }} />
      )}
      {detail && (
        <PlaceDetailModal teamId={teamId} place={detail} saved={!!detail.savedId} onClose={() => setDetail(null)}
          onToggleSave={hasWish ? () => (detail.savedId ? actions.unsave(detail) : quietly(actions.savePlace(detail))) : null}
          onAddSchedule={() => { addPlace(null, detail); setDetail(null) }} />
      )}
      {ask.node}
    </div>
  )
}

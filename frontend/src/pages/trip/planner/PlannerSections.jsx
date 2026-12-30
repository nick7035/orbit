import { useCallback, useEffect, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../../../api.js'
import Icon from '../../../components/Icon.jsx'
import { ExpenseDialog } from '../ExpensesPage.jsx'
import { EXPENSE_CATEGORIES, formatDateLabel, formatShort, formatWon, labelOf } from '../tripCodes.js'
import { PLACE_KINDS, formatDistance, kindOf, lastCategory } from '../placeShared.jsx'
import PlaceQuickAdd from './PlaceQuickAdd.jsx'

/** 구역 틀: 제목 + 오른쪽 도구. id 는 왼쪽 목차와 이어져요 */
export function Section({ id, title, count, tools, children }) {
  return (
    <section id={`pl-${id}`} data-spy={id} className="pl-section" aria-labelledby={`pl-${id}-title`}>
      <header className="pl-section-head">
        <h2 id={`pl-${id}-title`}>{title}{count != null && <span className="num muted">{count}</span>}</h2>
        {tools && <span className="pl-section-tools">{tools}</span>}
      </header>
      {children}
    </section>
  )
}

/** 구역 하나를 불러오지 못했을 때 (다른 구역은 그대로 써요) */
function LoadFail({ what, message, onRetry }) {
  return (
    <p className="small" role="alert">
      <span className="bad">{what} 불러오지 못했어요.</span> <span className="muted">{message}</span>{' '}
      <button type="button" className="link-button" onClick={onRetry}>다시 시도</button>
    </p>
  )
}

/** 둘러보기 주제. 그냥 '관광 명소' 로 찾으면 가까운 골짜기·산책로만 잔뜩 나와서, 갈 만한 곳의 이름으로 나눠 찾아요 */
const THEMES = [
  { key: 'food', label: '맛집', kind: 'FOOD' },
  { key: 'cafe', label: '카페', kind: 'FOOD', code: 'CE7' },
  { key: 'activity', label: '액티비티', kind: 'SIGHT', code: 'ACT' },
  { key: 'beach', label: '해변', kind: 'SIGHT', query: '해변' },
  { key: 'view', label: '전망대', kind: 'SIGHT', query: '전망대' },
  { key: 'museum', label: '박물관', kind: 'SIGHT', query: '박물관' },
  { key: 'park', label: '공원', kind: 'SIGHT', query: '공원' },
  { key: 'stay', label: '숙소', kind: 'STAY' },
]

const EXPLORE_SHOWN = 6 // 처음에 보여 주는 개수 (3칸이면 두 줄). 나머지는 "더보기" 로

/** 둘러보기: 여행지 주변의 맛집·명소·숙소를 가까운 순으로 보여 주고 바로 담아요 */
export function Explore({ teamId, area, savedKeys, onSave, onOpen, findTo }) {
  const [theme, setTheme] = useState(THEMES[0])
  const [result, setResult] = useState(null)
  const [saving, setSaving] = useState(null)
  const [more, setMore] = useState(false)

  useEffect(() => {
    if (!area) return undefined
    let alive = true
    setResult(null)
    setMore(false)
    const q = new URLSearchParams({ kind: theme.kind, area, sort: 'distance', page: 1 })
    if (theme.code) q.set('code', theme.code)
    if (theme.query) q.set('query', theme.query)
    api(`/api/teams/${teamId}/trip/places/search?${q}`)
      .then((r) => alive && setResult(r))
      .catch((e) => alive && setResult({ state: 'ERROR', message: e.message, places: [] }))
    return () => {
      alive = false
    }
  }, [teamId, area, theme])

  const save = async (p) => {
    setSaving(p.externalId)
    await onSave(p)
    setSaving(null)
  }

  if (!area) return null
  return (
    <Section id="explore" title="둘러보기" tools={findTo && <Link className="link-button" to={findTo}>자세히 찾기</Link>}>
      <div className="pl-themes" role="group" aria-label="주제">
        {THEMES.map((t) => (
          <button key={t.key} type="button" aria-pressed={theme === t} className={`trip-chip${theme === t ? ' is-on' : ''}`} onClick={() => setTheme(t)}>{t.label}</button>
        ))}
      </div>
      {!result && <p className="muted small pl-strip-wait">{area} 주변을 찾는 중…</p>}
      {result && result.places.length === 0 && <p className="muted small pl-strip-wait">{result.message || '주변에서 찾은 곳이 없어요'}</p>}
      {result && result.places.length > 0 && (
        <ul className="pl-strip" aria-label={`${area} 주변 ${theme.label}`}>
          {(more ? result.places : result.places.slice(0, EXPLORE_SHOWN)).map((p) => {
            const saved = savedKeys.has(p.externalId)
            return (
              <li key={p.externalId}>
                <button type="button" className="pl-strip-name" onClick={() => onOpen(p)} title={p.name}>{p.name}</button>
                <small className="muted">{lastCategory(p.category)}</small>
                <span className="pl-strip-foot">
                  <small className="muted num">{formatDistance(p.distance)}</small>
                  {onSave && <button type="button" className={`icon-btn pl-round is-small${saved ? ' is-done' : ''}`} disabled={saved || saving === p.externalId}
                    aria-label={saved ? `${p.name} 담았어요` : `${p.name} 가고 싶은 곳에 담기`} title={saved ? '담았어요' : '가고 싶은 곳에 담기'} onClick={() => save(p)}>
                    <Icon name={saved ? 'check' : 'plus'} size={15} />
                  </button>}
                </span>
              </li>
            )
          })}
        </ul>
      )}
      {result?.places.length > EXPLORE_SHOWN && (
        <button type="button" className="link-button pl-more" onClick={() => setMore(!more)}>{more ? '접기' : '더보기'}</button>
      )}
    </Section>
  )
}

/** 가고 싶은 곳(즐겨찾기): 담기만 해서는 일정에 들어가지 않아요. "일정에 넣기"나 날짜로 끌면 날짜·시간을 정해 넣고, 넣은 곳은 여기서 빠져요 */
export function Wishlist({ teamId, area, list, plans, selectedId, hasMap, onDrag, actions }) {
  const [filter, setFilter] = useState('ALL')
  const shown = filter === 'ALL' ? list : list.filter((p) => p.kind === filter)
  return (
    <Section id="saved" title="가고 싶은 곳" count={list.length || null}
      tools={list.length > 0 && (
        <select className="small-select" value={filter} onChange={(e) => setFilter(e.target.value)} aria-label="종류 거르기">
          <option value="ALL">모든 종류</option>
          {PLACE_KINDS.map((k) => <option key={k.key} value={k.key}>{k.label}</option>)}
        </select>
      )}>
      {shown.length > 0 && (
        <ul className="pl-wish">
          {shown.map((p) => {
            const used = plans.filter((d) => d.items.some((i) => i.placeId === p.id))
            return (
              <li key={p.id} className={p.id === selectedId ? 'is-on' : ''} draggable
                onDragStart={(e) => { e.dataTransfer.effectAllowed = 'copyMove'; e.dataTransfer.setData('text/plain', p.name); onDrag({ place: p }) }}
                onDragEnd={() => onDrag(null)}>
                <button type="button" className={`trip-dot trip-kind-${p.kind}`} title={hasMap ? '지도에서 보기' : '장소 정보'} aria-label={`${p.name} ${hasMap ? '지도에서 보기' : '정보'}`}
                  onClick={() => (hasMap ? actions.select(p.id) : actions.openPlace(p))}>{kindOf(p.kind).glyph}</button>
                <span className="pl-wish-text">
                  <button type="button" className="pl-stop-title" onClick={() => actions.openPlace(p)}>{p.name}</button>
                  <small className="muted">{[lastCategory(p.category), p.roadAddress || p.address].filter(Boolean).join(' · ')}</small>
                </span>
                {used.length > 0 && (
                  <span className="pl-when" title={used.map((d) => formatDateLabel(d.day)).join(', ')}>
                    <span className="pl-dot" style={{ background: used[0].color }} /> {used[0].title}{used.length > 1 && ` 외 ${used.length - 1}`}
                  </span>
                )}
                <button type="button" className="btn btn-secondary btn-sm" onClick={() => actions.addPlace(null, p)}>일정에 넣기</button>
                <button type="button" className="icon-btn" aria-label={`${p.name} 빼기`} title="가고 싶은 곳에서 빼기" onClick={() => actions.unsave(p)}><Icon name="close" size={15} /></button>
              </li>
            )
          })}
        </ul>
      )}
      <PlaceQuickAdd teamId={teamId} area={area} placeholder="가고 싶은 곳 담기" onPick={actions.savePlace} />
    </Section>
  )
}

/** 경비: 예산 대비 지출 + 최근 지출. 추가는 여기서 바로, 그래프·예상 경비는 "자세히 보기" */
export function MoneySection({ teamId, info, members, source, to }) {
  const { data, error, load, accept } = source
  const [editing, setEditing] = useState(null)
  const s = data?.summary
  const over = s?.budget > 0 && s.remaining < 0
  const ratio = s?.budget > 0 ? Math.min(100, (s.total / s.budget) * 100) : null
  return (
    <Section id="money" title="여행 경비"
      tools={(
        <>
          <Link className="link-button" to={to}>자세히 보기</Link>
          <button type="button" className="btn btn-secondary btn-sm" onClick={() => setEditing({})}><Icon name="plus" size={14} /> 지출 추가</button>
        </>
      )}>
      {!s && (error ? <LoadFail what="경비를" message={error} onRetry={load} /> : <p className="muted small">경비를 불러오는 중…</p>)}
      {s && (
        <>
          <div className="pl-money">
            <strong className="num">{formatWon(s.total)}</strong>
            <span className={over ? 'bad' : 'muted'}>
              {s.budget > 0 ? `예산 ${formatWon(s.budget)} 중 ${formatWon(Math.abs(s.remaining))} ${over ? '넘었어요' : '남았어요'}` : '예산을 아직 정하지 않았어요'}
            </span>
          </div>
          {ratio != null && (
            <div className="trip-meter is-thin" role="meter" aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(ratio)} aria-label="예산 대비 지출">
              <span className={over ? 'is-over' : ''} style={{ width: `${ratio}%` }} />
            </div>
          )}
          {data.items.length === 0 ? <p className="muted small">아직 기록한 지출이 없어요</p> : (
            <ul className="pl-lines">
              {data.items.slice(0, 5).map((it) => (
                <li key={it.id}>
                  <button type="button" onClick={() => setEditing(it)} aria-label={`${it.title} ${formatWon(it.amount)} 고치기`}>
                    <span className="num muted">{formatShort(it.spentOn)}</span>
                    <span className="pl-line-main">{it.title} <small className="muted">{labelOf(EXPENSE_CATEGORIES, it.category)}{it.paidByName && ` · ${it.paidByName} 냄`}</small></span>
                    <b className="num">{formatWon(it.amount)}</b>
                  </button>
                </li>
              ))}
            </ul>
          )}
        </>
      )}
      {editing && (
        <ExpenseDialog teamId={teamId} item={editing} info={info} members={members} spentItems={data?.items} onClose={() => setEditing(null)}
          onSaved={(next) => { setEditing(null); accept(next) }} onAdded={accept} onStale={load} />
      )}
    </Section>
  )
}

const PACK_STEP = 15 // 처음에 보여 주는 개수이자 "더보기" 한 번에 늘어나는 개수

/** 준비물: 아직 안 챙긴 것부터. 체크·추가·지우기를 모두 여기서 해요 */
export function PackingSection({ teamId, source, onError }) {
  const { data, error, load, save } = source
  const [name, setName] = useState('')
  const [limit, setLimit] = useState(PACK_STEP)
  const busy = useRef(false)
  const send = (path, options) => save(api(`/api/teams/${teamId}/trip/packing${path}`, options)).catch((e) => {
    onError(e.message)
    throw e
  })
  const add = (e) => {
    e.preventDefault()
    if (!name.trim() || busy.current) return
    busy.current = true
    send('', { method: 'POST', body: JSON.stringify({ name: name.trim(), category: 'ETC' }) })
      .then(() => setName(''))
      .catch(() => {})
      .finally(() => { busy.current = false })
  }
  const items = data ? [...data.items].sort((a, b) => a.done - b.done) : []
  const shown = items.slice(0, limit)
  const more = items.length > limit
  return (
    <Section id="packing" title="준비물" count={data?.total ? `${data.doneCount}/${data.total}` : null}>
      {!data && (error ? <LoadFail what="준비물을" message={error} onRetry={load} /> : <p className="muted small">준비물을 불러오는 중…</p>)}
      {data && (
        <>
          <ul className="pl-pack">
            {shown.map((i) => (
              <li key={i.id} className={i.done ? 'is-done' : ''}>
                <label>
                  <input type="checkbox" checked={i.done}
                    onChange={() => send(`/${i.id}`, { method: 'PATCH', body: JSON.stringify({ done: !i.done }) }).catch(() => {})} />
                  <span title={i.name}>{i.name}</span>
                </label>
                <button type="button" className="icon-btn pl-hover" aria-label={`${i.name} 지우기`} title="지우기"
                  onClick={() => send(`/${i.id}`, { method: 'DELETE' }).catch(() => {})}><Icon name="close" size={14} /></button>
              </li>
            ))}
          </ul>
          {items.length > PACK_STEP && (
            <button type="button" className="link-button pl-more" onClick={() => setLimit(more ? limit + PACK_STEP : PACK_STEP)}>{more ? '더보기' : '접기'}</button>
          )}
          <form className="pl-pack-add" onSubmit={add}>
            <input value={name} onChange={(e) => setName(e.target.value)} maxLength={60} placeholder="준비물 추가" aria-label="준비물 추가" />
            <button type="submit" className="btn btn-secondary" disabled={!name.trim()}>추가</button>
          </form>
        </>
      )}
    </Section>
  )
}

export function PhotoSection({ teamId, to }) {
  const [photos, setPhotos] = useState(null)
  const [error, setError] = useState('')
  const seq = useRef(0)
  const load = useCallback(() => {
    const mine = ++seq.current
    setError('')
    api(`/api/teams/${teamId}/trip/photos`)
      .then((album) => mine === seq.current && setPhotos(album?.ready ? [...album.photos].sort((a, b) => b.id - a.id) : []))
      .catch((e) => mine === seq.current && setError(e.message))
  }, [teamId])
  useEffect(() => {
    load()
    return () => { seq.current += 1 }
  }, [load])
  return (
    <Section id="photos" title="사진첩" count={photos?.length || null} tools={<Link className="link-button" to={to}>{photos?.length ? '모두 보기' : '사진 올리기'}</Link>}>
      {photos?.length > 0 ? (
        <ul className="pl-photos">
          {photos.slice(0, 8).map((p) => (
            <li key={p.id}><Link to={to} aria-label={p.caption || '사진첩에서 보기'}><img src={p.url} alt="" loading="lazy" decoding="async" /></Link></li>
          ))}
        </ul>
      ) : error ? <LoadFail what="사진을" message={error} onRetry={load} />
        : <p className="muted small">{photos ? '아직 올린 사진이 없어요' : '사진을 불러오는 중…'}</p>}
    </Section>
  )
}

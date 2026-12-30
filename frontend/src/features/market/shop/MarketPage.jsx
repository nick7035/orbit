import { useEffect, useState } from 'react'
import { Navigate, useSearchParams } from 'react-router-dom'
import { api } from '../../../api.js'
import { useKept } from '../common/kept.js'
import MarketShell, { SearchBar, SHOP_CATEGORY_ITEMS, SideList } from '../common/layout.jsx'
import { ServiceTile } from './Store.jsx'
import MarketHome from './MarketHome.jsx'
import { MoreEnd, usePagedList } from '../common/infinite.jsx'
import PickMenu from '../common/PickMenu.jsx'
import { PRICES, addPrice } from '../common/prices.js'
import Icon from '../../../components/Icon.jsx'
import './shop.css'

/**
 * 마켓 첫 화면 (/market) — 서비스 찾기
 *   - 서비스, 아무 조건 없이 열면 첫 화면(MarketHome): 제목·검색·분야 + 서비스 + 전문가(맡길래요)·일거리(일할래요)
 *   - 검색·분야·거르기·"전체 보기" 를 고르면 "결과": 도구줄 + 같은 크기 타일 칸
 *   검색어·분야·거르기는 모두 주소에 남아요 (?q=&category=&price=…&all=1).
 *   개인·작업팀 거르기(owner)는 12/21 에 뺐어요.
 *   전문가 찾기는 따로 있어요 (ExpertsPage, /market/experts). 예전 주소(?view=profiles)로 오면 그리로 보내요.
 *   결과 칸은 스크롤을 내리면 PAGE_SIZE 개씩 이어서 불러와요.
 */
const SORTS = [
  { value: 'latest', label: '최신순' },
  { value: 'popular', label: '인기순' },
  { value: 'rating', label: '평점순' },
  { value: 'reviews', label: '리뷰 많은 순' },
]

const PAGE_SIZE = 20 // 서비스 전체 보기: 한 줄 5개 × 4줄 (좁으면 4·3·2개씩)

export default function MarketPage() {
  const [params, setParams] = useSearchParams()
  const tab = params.get('tab')
  if (tab === 'appeal') return <Navigate to="/market/profile" replace />
  if (tab === 'requests') return <Navigate to="/market/requests" replace />
  if (params.get('view') === 'profiles') return <Navigate to="/market/experts" replace />
  return <FindPage params={params} setParams={setParams} />
}

function FindPage({ params, setParams }) {
  const q = params.get('q') ?? ''
  const category = params.get('category') ?? ''
  const verified = params.get('verified') === 'true'
  const price = params.get('price') ?? ''
  const sort = params.get('sort') ?? 'latest'
  const [home, setHome] = useKept('home') // 첫 화면: { latest, popular }
  const [homeError, setHomeError] = useState('')

  /** 주소의 한 값만 바꾸기 (빈 값이면 지워요). all=1 을 같이 둬서 조건을 다 지워도 첫 화면으로 튀지 않아요 ("서비스 홈" 버튼으로만 가요) */
  const set = (key, value) => {
    const next = new URLSearchParams(params)
    next.set('all', '1')
    if (value === '' || value == null || value === false) next.delete(key)
    else next.set(key, String(value))
    setParams(next, { replace: true })
  }
  const browsing = !q && !category && !price && !verified && sort === 'latest' && !params.get('all')

  const query = new URLSearchParams({ verified: String(verified) })
  if (category) query.set('category', category)
  if (q) query.set('q', q)
  addPrice(query, price)
  // 분야·거르기를 바꿀 때는 보던 것을 옅게 둔 채 새 목록을 받아요 (뚝 끊기지 않게)
  const list = usePagedList(browsing ? null : `/api/market/services?${query}&sort=${sort}`, `/api/market/services/count?${query}`, PAGE_SIZE)
  const { items, total, loading, error } = list

  // 첫 화면: 신규(최신순)와 인기(인기 점수순)를 따로 받아요. 최신 목록에서 고르면 오래된 인기 서비스가 빠져요
  useEffect(() => {
    if (!browsing) return undefined
    let alive = true
    setHomeError('')
    Promise.all([api('/api/market/services?sort=latest&size=12'), api('/api/market/services?sort=popular&size=12')])
      .then(([latest, popular]) => alive && setHome({ latest, popular }))
      .catch((e) => alive && setHomeError(e.message))
    return () => { alive = false }
  }, [browsing, setHome])

  const catLabel = SHOP_CATEGORY_ITEMS.find((c) => c.value === category)?.label
  const showAll = (patch) => {
    const next = new URLSearchParams(params)
    Object.entries({ all: '1', ...patch }).forEach(([k, v]) => (v ? next.set(k, v) : next.delete(k)))
    setParams(next)
    window.scrollTo({ top: 0, behavior: 'smooth' })
  }
  const backToBrowse = () => {
    setParams({})
    window.scrollTo({ top: 0, behavior: 'smooth' })
  }
  /** 분야 고르기. '전체' 는 첫 화면이 아니라 늘 전체 목록(all=1)이에요. 첫 화면은 "전문가 서비스 홈" 버튼으로 가요 */
  const pickCategory = (v) => {
    const next = new URLSearchParams(params)
    if (v) next.set('category', v)
    else next.delete('category')
    next.set('all', '1')
    setParams(next, { replace: true })
  }

  // 조건 없이 연 서비스 찾기 = 마켓 첫 화면 (머리 띠 + 고를 거리)
  if (browsing) {
    return <MarketHome items={home?.latest ?? null} popular={home?.popular ?? null} error={homeError} onSearch={(v) => set('q', v)} onCategory={(c) => set('category', c)} onAll={showAll} />
  }

  return (
    <MarketShell
      title={`서비스 찾기${category ? ` · ${catLabel}` : ''}`}
      description="작업 기록과 가격을 둘러보고, 마음에 드는 서비스를 골라 보세요."
      actions={<button type="button" className="btn btn-surface" onClick={backToBrowse}>← 서비스 홈</button>}
      side={<SideList title="분야" items={SHOP_CATEGORY_ITEMS} value={category} onChange={pickCategory} />}
    >
     <div>
        <SearchBar value={q} onSearch={(v) => set('q', v)} cta={false} keepOnClear
          placeholder="어떤 일을 맡기고 싶으세요?" />

      {error && <p className="error-banner">{error}</p>}
      {!items && !error && <p className="muted mk-wait">불러오는 중…</p>}

      {items && (
        <>
          <div className="st-toolbar">
            <PickMenu label="가격대" value={price} options={PRICES} active={!!price} onChange={(v) => set('price', v)} />
            <button type="button" className={`mk-toggle${verified ? ' is-on' : ''}`} aria-pressed={verified}
              onClick={() => set('verified', !verified)}>
              <Icon name={verified ? 'checkCircle' : 'check'} size={15} />Orbit 작업 기록 있음
            </button>
            <span className="grow" />
            <span className="st-count">{q && `"${q}" 검색 결과 `}{total}개</span>
            <PickMenu label="정렬" value={sort} options={SORTS} onChange={(v) => set('sort', v === 'latest' ? '' : v)} />
          </div>
          <div key={list.of} className={`st-results${loading ? ' is-loading' : list.swapped ? ' is-new' : ''}`} aria-busy={loading}>
          {items.length === 0 && (
            <div className="empty">
              {q ? `"${q}" 에 맞는 서비스를 못 찾았어요. 다른 말로 찾아볼까요?`
                : '조건에 맞는 서비스가 아직 없어요. 조건을 조금 줄여 볼까요?'}
            </div>
          )}
          {items.length > 0 && (
            <div className="st-grid-wrap"><div className="st-grid is-paged">{items.map((c) => <ServiceTile key={c.id} card={c} />)}</div></div>
          )}
          </div>
          <MoreEnd list={list} />
        </>
      )}
     </div>
    </MarketShell>
  )
}



import { useSearchParams } from 'react-router-dom'
import Icon from '../../../components/Icon.jsx'
import MarketShell, { SearchBar, SHOP_CATEGORY_ITEMS, SideList } from '../common/layout.jsx'
import { WithFavorite } from '../common/favorites.jsx'
import { MoreEnd, usePagedList } from '../common/infinite.jsx'
import PickMenu from '../common/PickMenu.jsx'
import { LookSwitch, useLook } from '../common/look.jsx'
import { ProfileRow, ProfileTile } from './ShopCards.jsx'
import { ExpertDesk } from './FindArt.jsx'
import './shop.css'

const PAGE_SIZE = 12 // 카드 세 칸 × 네 줄
const OWNERS = [{ value: '', label: '개인·팀 모두' }, { value: 'USER', label: '개인' }, { value: 'TEAM', label: '팀' }]
const SORTS = [
  { value: 'popular', label: '인기순' },
  { value: 'rating', label: '평점순' },
  { value: 'reviews', label: '리뷰 많은 순' },
  { value: 'latest', label: '최신순' },
]

/**
 * 전문가 찾기 (/market/experts): 서비스가 아니라 사람을 보고 맡길 때. 공개한 프로필만 나와요.
 * 검색어·분야·거르기·정렬은 주소에 남고, 스크롤을 내리면 이어서 불러와요 (?q=&category=&owner=&verified=&sort=).
 * 금액으로는 거르지 않아요. 가격은 사람이 아니라 서비스에 붙는 거라 서비스 찾기에만 있어요.
 * 리스트는 한 줄씩, 카드는 일거리 찾기 카드와 같은 크기로 세 칸씩 보여요.
 * 카드를 누르면 프로필이 열리고, 거기서 "의뢰 맡기기" · "문의하기" 를 해요.
 */
export default function ExpertsPage() {
  const [params, setParams] = useSearchParams()
  const value = (k) => params.get(k) ?? ''
  const sort = SORTS.some((s) => s.value === value('sort')) ? value('sort') : 'popular'
  const verified = value('verified') === 'true'
  const [look, setLook] = useLook() // 일거리 찾기와 같은 값을 기억해요
  const Card = look === 'card' ? ProfileTile : ProfileRow
  const filter = new URLSearchParams()
  ;['q', 'category', 'owner', 'verified'].forEach((k) => value(k) && filter.set(k, value(k)))
  const key = filter.toString()

  const list = usePagedList(`/api/market/profiles?${key ? `${key}&` : ''}sort=${sort}`, `/api/market/profiles/count?${key}`, PAGE_SIZE)
  const { items, total, loading, error } = list

  /** 주소 값 하나 바꾸기 (빈 값이면 지워요) */
  const set = (k, v) => {
    const next = new URLSearchParams(params)
    if (v) next.set(k, String(v))
    else next.delete(k)
    setParams(next, { replace: true })
  }

  return (
    <MarketShell title="전문가 찾기" description="그동안의 작업과 리뷰를 보고, 믿고 맡길 분을 찾아보세요." art={<ExpertDesk />}
      side={<SideList title="분야" items={SHOP_CATEGORY_ITEMS} value={value('category')} onChange={(v) => set('category', v)} />}>
      <div>
        <SearchBar value={value('q')} onSearch={(v) => set('q', v)} cta={false} keepOnClear label="전문가 검색" placeholder="어떤 전문가를 찾으세요?" />
        {error && <p className="error-banner" role="alert">{error}</p>}
        {!items && !error && <p className="muted mk-wait">불러오는 중…</p>}
        {items && (
          <>
            <div className="st-toolbar">
              <PickMenu label="개인·팀" value={value('owner')} options={OWNERS} active={!!value('owner')} onChange={(v) => set('owner', v)} />
              <button type="button" className={`mk-toggle${verified ? ' is-on' : ''}`} aria-pressed={verified}
                onClick={() => set('verified', verified ? '' : 'true')}>
                <Icon name={verified ? 'checkCircle' : 'check'} size={15} />Orbit 작업 기록 있음
              </button>
              <span className="grow" />
              <span className="st-count">{total}명</span>
              <LookSwitch look={look} onChange={setLook} />
              <PickMenu label="정렬" value={sort} options={SORTS} onChange={(v) => set('sort', v === 'popular' ? '' : v)} />
            </div>
            <div key={list.of} className={`st-results${loading ? ' is-loading' : list.swapped ? ' is-new' : ''}`} aria-busy={loading}>
              {items.length === 0 && (
                <div className="empty">{value('q') ? `"${value('q')}" 에 맞는 전문가를 못 찾았어요. 다른 말로 찾아볼까요?` : '조건에 맞는 전문가가 아직 없어요. 조건을 조금 줄여 볼까요?'}</div>
              )}
              <div className={look === 'card' ? 'bk-grid' : 'mk-prow-list'}>
                {items.map((c) => (
                  <WithFavorite key={c.id} kind="profiles" id={c.id} name={c.name}><Card card={c} /></WithFavorite>
                ))}
              </div>
            </div>
            <MoreEnd list={list} />
          </>
        )}
      </div>
    </MarketShell>
  )
}

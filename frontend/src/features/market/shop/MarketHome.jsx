import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../../../api.js'
import Icon from '../../../components/Icon.jsx'
import MarketShell, { requestDue, useStudioMode } from '../common/layout.jsx'
import { CATEGORIES } from '../common/codes.js'
import { budgetText } from '../common/parts.jsx'
import useMarketRole from '../common/marketRole.js'
import { useLoginUser } from '../../../auth.js'
import { Avatar } from './ShopCards.jsx'
import { ServiceTile, StoreRow } from './Store.jsx'
import { categoryLabel } from './marketText.js'
import { WorkDesk } from './MarketArt.jsx'
import SearchBox from '../common/SearchBox.jsx'
import './home.css'

/**
 * 마켓 첫 화면 (서비스 찾기, 아무 조건 없이 열었을 때).
 *   맡길래요: 서비스 → 이런 분들이 있어요 → 일 맡기기 권하기
 *   일할래요: 새로 올라온 일거리 → 서비스 → 내 서비스 올리기 권하기
 * 남의 외주 진행 상황을 보여 주던 "최근 외주 현황" 은 고르는 데 도움이 안 돼서 12/28 에 뺐어요.
 *
 * @param items     판매 중인 서비스 (최신 12개, MarketPage 가 불러와요)
 * @param popular   인기순 앞 12개 (서버가 전체 서비스에서 골라요)
 * @param onSearch  검색어로 결과 보기
 * @param onCategory 분야로 결과 보기
 * @param onAll     조건 없이 전체 보기 (sort 를 주면 그 순서로)
 */
export default function MarketHome({ items, popular, error, onSearch, onCategory, onAll }) {
  const [latest, setLatest] = useState(false)
  const studio = useStudioMode()

  return (
    <MarketShell
      band={<HomeBand onSearch={onSearch} onCategory={onCategory} onAll={onAll} />}
    >
      {studio && <FreshRequests />}
      {error && <p className="error-banner">{error}</p>}
      {!items && !error && <HomeSkeleton />}
      {items && items.length === 0 && (
        <div className="empty">아직 올라온 서비스가 없어요. 첫 서비스를 기다리고 있어요.</div>
      )}
      {items && items.length > 0 && (
        <>
          <StoreRow key={latest ? 'latest' : 'popular'} title={
            <span className="mh-sort">
              <button type="button" aria-pressed={!latest} onClick={() => setLatest(false)}>인기 서비스</button>
              <button type="button" aria-pressed={latest} onClick={() => setLatest(true)}>신규 서비스</button>
            </span>
          } onAll={() => onAll(latest ? {} : { sort: 'popular' })}>
            {(latest ? items : popular ?? items).slice(0, 12).map((c) => <ServiceTile key={c.id} card={c} />)}
          </StoreRow>
        </>
      )}

      {!studio && <PopularExperts />}
      <HomeInvite studio={studio} />
    </MarketShell>
  )
}

/** 불러오는 동안: 타일 모양 그대로 옅은 자리만 (글자 대신) */
function HomeSkeleton() {
  return (
    <section className="st-row" aria-busy="true" aria-label="서비스 불러오는 중">
      <div className="st-row-head"><h2><span className="sk sk-line" style={{ width: 150 }} /></h2></div>
      <div className="st-track">
        {Array.from({ length: 4 }, (_, i) => (
          <div key={i} className="st-tile is-skeleton" aria-hidden="true">
            <span className="sk sk-cover" />
            <span className="sk sk-line" style={{ width: '78%', marginTop: 14 }} />
            <span className="sk sk-line" style={{ width: '46%', marginTop: 10 }} />
          </div>
        ))}
      </div>
    </section>
  )
}

/** 머리 띠: 제목 · 검색 · 분야 | 그림 */
function HomeBand({ onSearch, onCategory, onAll }) {
  return (
    <section className="mh-band">
      <div className="mh-band-in">
        <div className="mh-lead">
          <h1>어떤 작업이<br />필요하세요<span>?</span></h1>
          <SearchBox onSearch={onSearch} label="서비스 검색" placeholder="필요한 일을 검색해 보세요" />
        </div>
        <WorkDesk />
      </div>
      <nav className="mh-cats" aria-label="분야로 보기">
        <button type="button" onClick={() => onAll({})}><Icon name="grid" size={16} />전체 서비스</button>
        {CATEGORIES.map((c) => (
          <button key={c.value} type="button" data-cat={c.value} onClick={() => onCategory(c.value)}>
            <Icon name={c.icon} size={16} /><span className="mh-cat-name">{c.label}</span>
          </button>
        ))}
        {/* 분야를 고르지 않은 서비스 (결과 칸의 '기타' 와 같아요) */}
        <button type="button" data-cat="NONE" onClick={() => onCategory('NONE')}>
          <Icon name="more" size={16} /><span className="mh-cat-name">기타</span>
        </button>
      </nav>
    </section>
  )
}

/** 첫 화면 목록 하나를 받아요. 아직이면 null, 못 받으면 빈 목록 (그 줄만 안 보여요) */
function useHomeList(url) {
  const [rows, setRows] = useState(null)
  useEffect(() => {
    if (!url) return undefined
    let alive = true
    api(url).then((d) => alive && setRows(d)).catch(() => alive && setRows([]))
    return () => { alive = false }
  }, [url])
  return rows
}

function HomeSec({ title, to, children }) {
  return (
    <section className="mh-pick">
      <header className="st-row-head">
        <h2>{title}</h2>
        <Link className="st-all" to={to}>전체 보기 <Icon name="chevron" size={14} /></Link>
      </header>
      <div className="mh-pick-grid">{children}</div>
    </section>
  )
}

/** 맡길 사람 고르기: 인기순 앞에서 네 명. 소개를 쓰고 서비스나 작업물이 하나라도 있는 분만 (빈 프로필이 첫인상이 되지 않게) */
function PopularExperts() {
  const rows = useHomeList('/api/market/profiles?sort=popular&size=24')
    ?.filter((p) => p.available && p.headline && (p.serviceCount > 0 || p.showcase?.length > 0)).slice(0, 4)
  if (!rows?.length) return null
  return (
    <HomeSec title="이런 분들이 있어요" to="/market/experts">
      {rows.map((p) => (
        <Link key={p.id} to={`/market/teams/${p.id}`} className="mh-card">
          <span className="mh-card-who"><Avatar url={p.avatarUrl} name={p.name} size="lg" /><b>{p.name}</b></span>
          <span className="mh-card-text">{p.headline}</span>
          <span className="mh-card-foot">
            {p.reviewCount > 0
              ? <span><span className="st-star" aria-hidden="true">★</span> <b className="num">{Number(p.avgRating).toFixed(1)}</b> 리뷰 {p.reviewCount}개</span>
              : <span>첫 리뷰를 기다려요</span>}
          </span>
        </Link>
      ))}
    </HomeSec>
  )
}

/** 일 찾는 분에게: 가장 최근에 올라온 일거리 네 개 (로그인해야 볼 수 있어요) */
function FreshRequests() {
  const user = useLoginUser()
  const rows = useHomeList(user ? '/api/market/requests?page=0&size=4' : null)
  if (!rows?.length) return null
  return (
    <HomeSec title="새로 올라온 일거리" to="/market/requests">
      {rows.map((r) => {
        const due = requestDue(r)
        return (
          <Link key={r.id} to={`/market/requests/${r.id}`} className="mh-card">
            <span className="mh-card-cat">{categoryLabel(r.category)}{due && <em className={due.tone}>{due.text}</em>}</span>
            <b className="mh-card-title">{r.title}</b>
            <span className="mh-card-by"><Avatar url={r.clientAvatarUrl} name={r.clientName || '의뢰인'} />{r.clientName || '의뢰인'}</span>
            <span className="mh-card-foot">
              <b className="num">{budgetText(r.budgetType, r.budgetMin, r.budgetMax)}</b>
              <span>{r.applicationCount > 0 ? `견적 ${r.applicationCount}개` : '첫 견적을 기다려요'}</span>
            </span>
          </Link>
        )
      })}
    </HomeSec>
  )
}

/** 맨 아래 한마디: 마음에 드는 게 없을 때 다음에 할 일 */
function HomeInvite({ studio }) {
  const role = useMarketRole()
  const v = studio
    ? { title: '나를 먼저 찾아오게 해 볼까요?', text: '잘하는 일을 서비스로 올려 두면 의뢰인이 보고 바로 맡길 수 있어요.', to: role.hasProfile ? '/market/sell' : '/market/start?as=worker', label: role.hasProfile ? '내 서비스 올리기' : '프로필 만들기' }
    : { title: '찾는 게 안 보이나요?', text: '하고 싶은 일을 편하게 적어 주세요. 전문가들이 먼저 견적을 보내 드려요.', to: '/market/requests/new', label: '일 맡기기' }
  return (
    <section className="mh-invite">
      <div><h2>{v.title}</h2><p>{v.text}</p></div>
      <Link className="btn btn-primary" to={v.to}>{v.label}</Link>
    </section>
  )
}

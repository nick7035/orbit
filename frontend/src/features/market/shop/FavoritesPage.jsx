import { useEffect, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { get } from '../../../api.js'
import { useKept } from '../common/kept.js'
import MarketShell, { RequestGrid, SideList, useStudioMode } from '../common/layout.jsx'
import { WithFavorite } from '../common/favorites.jsx'
import { ProfileRow } from './ShopCards.jsx'
import '../common/look.css' // 작업이 없는 전문가 줄의 옅은 표지
import { ServiceTile } from './Store.jsx'
import './shop.css'

/**
 * 찜 목록 (/market/favorites): 서비스 · 전문가 · 일거리를 한곳에서 봐요 (?tab=). 탭을 안 고르면 일할래요 쪽에서는 일거리부터 보여요.
 * 여기서 하트를 풀어도 화면을 떠날 때까지 카드를 남겨 둬요 (잘못 눌렀을 때 바로 다시 찜할 수 있게).
 */
export default function FavoritesPage() {
  const [params, setParams] = useSearchParams()
  const studio = useStudioMode()
  const [data, setData] = useKept('favorites')
  const [error, setError] = useState('')
  useEffect(() => {
    let alive = true
    get('/api/market/favorites').then((d) => alive && setData(d)).catch((e) => alive && setError(e.message))
    return () => { alive = false }
  }, [setData])

  const tabs = [
    { value: 'services', label: '서비스', count: data?.services.length },
    { value: 'profiles', label: '전문가', count: data?.profiles.length },
    { value: 'requests', label: '일거리', count: data?.requests.length },
  ]
  const picked = params.get('tab')
  const tab = tabs.some((t) => t.value === picked) ? picked : studio || params.get('as') === 'worker' ? 'requests' : 'services'

  return (
    <MarketShell title="찜 목록"
      description={tab === 'requests' ? '고민 중인 일거리를 모아 뒀어요. 마감되면 여기서 사라져요.' : '마음에 든 서비스와 전문가를 모아 뒀어요.'}
      side={<SideList title="종류" items={tabs} value={tab} onChange={(v) => setParams({ tab: v }, { replace: true })} />}>
      {error && <p className="error-banner" role="alert">{error}</p>}
      {!data && !error && <p className="muted mk-wait">불러오는 중…</p>}
      {data && tab === 'requests' && (data.requests.length > 0
        ? <RequestGrid items={data.requests} linkOf={(r) => `/market/requests/${r.id}`} favorite />
        : <Empty text="아직 찜한 일거리가 없어요. 관심 가는 일거리에 하트를 눌러 보세요." to="/market/requests" label="일거리 찾기" />)}
      {data && tab === 'profiles' && (data.profiles.length > 0
        ? <div className="mk-prow-list">{data.profiles.map((c) => <WithFavorite key={c.id} kind="profiles" id={c.id} name={c.name}><ProfileRow card={c} /></WithFavorite>)}</div>
        : <Empty text="아직 찜한 전문가가 없어요. 마음에 드는 분에게 하트를 눌러 보세요." to="/market/experts" label="전문가 찾기" />)}
      {data && tab === 'services' && (data.services.length > 0
        ? <div className="st-grid-wrap"><div className="st-grid is-paged">{data.services.map((c) => <ServiceTile key={c.id} card={c} />)}</div></div>
        : <Empty text="아직 찜한 서비스가 없어요. 마음에 드는 서비스에 하트를 눌러 보세요." to="/market" label="서비스 찾기" />)}
    </MarketShell>
  )
}

function Empty({ text, to, label }) {
  return (
    <div className="empty mk-fav-empty">
      <p>{text}</p>
      <Link className="btn btn-primary" to={to}>{label}</Link>
    </div>
  )
}

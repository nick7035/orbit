import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import Icon from '../../../components/Icon.jsx'
import { menuScope } from '../../../components/AppContextMenu.jsx'
import { CATEGORIES, labelOf } from '../common/codes.js'
import MarketShell, { CAT_SHORT, SearchBar, SHOP_CATEGORY_ITEMS, SideList, requestDue } from '../common/layout.jsx'
import { budgetText, ErrorBanner, ViewCount } from '../common/parts.jsx'
import useMarketRole from '../common/marketRole.js'
import { MoreEnd, usePagedList } from '../common/infinite.jsx'
import { LookSwitch, useLook } from '../common/look.jsx'
import { WithFavorite } from '../common/favorites.jsx'
import SafeImg from '../common/SafeImg.jsx'
import RequestAlertToggle from './RequestAlertToggle.jsx'
import PickMenu from '../common/PickMenu.jsx'
import { JobDesk } from '../shop/FindArt.jsx'
import { hasSkill } from '../shop/skills.js'
import '../shop/store.css' // 거르기 한 줄 (st-toolbar)
import './request-board.css'

const PAGE_SIZE = 12 // 한 번에 불러오는 개수 (세 칸 × 네 줄)

/** 왼쪽 거르기 (주소 키 → 고를 수 있는 값). '' 는 전체 */
// 모집 마감(due) 거르기는 12/21 에 뺐어요. 정렬의 '모집 마감 임박순' 은 그대로예요
const FILTERS = [
  { key: 'budget', title: '예산', items: [['', '전체'], ['LT50', '50만 원 미만'], ['B50_200', '50만 ~ 200만 원'], ['B200_500', '200만 ~ 500만 원'], ['GT500', '500만 원 이상'], ['QUOTE', '견적 받기']] },
  { key: 'scope', title: '견적 보낼 수 있는 사람', items: [['', '누구나'], ['VERIFIED_ONLY', 'Orbit 작업 기록 있는 곳만']] },
  { key: 'fresh', title: '견적 현황', items: [['', '전체'], ['NO_APPLY', '아직 견적 없음'], ['NEW', '이번 주 새 의뢰']] },
]
const KEYS = ['category', 'q', ...FILTERS.map((f) => f.key)]

/** 12.7 처럼 짧은 날짜 (카드 아래 줄이 넘치지 않게) */
const shortDay = (at) => (at ? `${new Date(at).getMonth() + 1}.${new Date(at).getDate()} 올림` : '')

/** 올린 지 이틀 안이면 신규 */
const isNew = (at) => at && Date.now() - new Date(at).getTime() < 2 * 24 * 3600 * 1000

/**
 * 개별 의뢰 (/market/requests): 제목 → 분야 → 검색 → 거르기 한 줄 → 의뢰 카드 세 칸.
 * 검색어·분야·거르기·정렬은 모두 주소에 남고, 스크롤을 내리면 이어서 불러와요 (?q=&category=&budget=&scope=&fresh=&sort=).
 */
export default function RequestListPage() {
  const [params, setParams] = useSearchParams()
  const sort = ['due', 'budget'].includes(params.get('sort')) ? params.get('sort') : ''
  const value = (k) => params.get(k) ?? ''
  const filterQs = () => {
    const f = new URLSearchParams()
    KEYS.forEach((k) => value(k) && f.set(k, value(k)))
    return f
  }
  const key = filterQs().toString()

  const [look, setLook] = useLook()
  const list = usePagedList(`/api/market/requests?${key}${sort ? `&sort=${sort}` : ''}`, `/api/market/requests/count?${key}`, PAGE_SIZE)
  const { items, total, loading, error } = list // 조건을 바꾸면 보던 목록을 옅게 둔 채 받아요. 뼈대는 처음 한 번만

  /** 주소 값 하나 바꾸기 (빈 값이면 지워요) */
  const set = (k, v) => {
    const next = new URLSearchParams(params)
    if (v) next.set(k, v)
    else next.delete(k)
    setParams(next, { replace: true })
  }
  const activeCount = FILTERS.filter((f) => value(f.key)).length
  const reset = () => setParams(value('category') ? { category: value('category') } : {}, { replace: true })
  const role = useMarketRole()
  // 의뢰가 바라는 기술이 내(팀) 프로필의 기술과 겹치면 "내 기술과 맞아요"
  const mySkills = [role.personal, ...role.crews.map((c) => c.profile)].flatMap((p) => p?.skills ?? [])
  const fits = (r) => !!r.skills?.some((s) => hasSkill(mySkills, s))

  return (
    <MarketShell title="일거리 찾기" description="내가 잘할 수 있는 일을 찾아 견적을 보내 보세요." art={<JobDesk />}
      actions={role.ready && !role.hasProfile && (
        <Link className="btn btn-primary" to="/market/start?as=worker" state={{ from: '/market/requests' }}>전문가로 시작하기</Link>
      )}
      side={<SideList title="분야" items={SHOP_CATEGORY_ITEMS} value={value('category')} onChange={(v) => set('category', v)} />}>
      {/* 머리는 전문가 찾기와 같은 순서예요: 제목 → 분야 → 검색 → 거르기 한 줄 */}
      <div className="rb" data-look={look}>
        <SearchBar value={value('q')} onSearch={(v) => set('q', v)} cta={false} keepOnClear label="일거리 검색" placeholder="어떤 일을 찾으세요?" />
        {role.ready && role.hasProfile && <RequestAlertToggle />}
        <div className="st-toolbar">
          {/* 아무것도 안 골랐을 땐 "예산 · 전체" 처럼 이름을 앞에 */}
          {FILTERS.map((f) => (
            <PickMenu key={f.key} label={f.title} value={value(f.key)} active={!!value(f.key)}
              options={f.items.map(([v, label]) => ({ value: v, label: v ? label : `${f.title} · ${label}` }))}
              onChange={(v) => set(f.key, v)} />
          ))}
          {activeCount > 0 && <button type="button" className="rb-reset" onClick={reset}>초기화</button>}
          <span className="grow" />
          <span className="st-count">{items === null ? '' : `${total}건`}</span>
          <LookSwitch look={look} onChange={setLook} />
          <PickMenu label="정렬" value={sort} onChange={(v) => set('sort', v)}
            options={[{ value: '', label: '최신순' }, { value: 'due', label: '마감 임박순' }, { value: 'budget', label: '예산 높은 순' }]} />
        </div>
        <ErrorBanner error={error} />
        {items === null && !error && (
          <div className="rb-grid">{Array.from({ length: 4 }, (_, i) => <div key={i} className="rb-card is-skeleton" />)}</div>
        )}
        {items && <div key={list.of} className={`st-results${loading ? ' is-loading' : list.swapped ? ' is-new' : ''}`} aria-busy={loading}>
        {items.length === 0 && (
          <div className="rb-empty">
            <strong>{value('q') || value('category') || activeCount ? '조건에 맞는 의뢰를 못 찾았어요' : '지금은 견적 받는 의뢰가 없어요'}</strong>
            <p className="muted">{activeCount || value('category') ? '조건을 조금 줄이거나 다른 분야도 둘러보세요.' : '새 의뢰가 올라오면 여기서 보여 드릴게요.'}</p>
            {activeCount > 0 && <button type="button" className="btn btn-secondary" onClick={reset}>조건 초기화</button>}
          </div>
        )}
        {items.length > 0 && look === 'card' && (
          <div className="rb-grid">
            {items.map((r) => <WithFavorite key={r.id} kind="requests" id={r.id} name={r.title}><RequestCardB r={r} fit={fits(r)} /></WithFavorite>)}
          </div>
        )}
        {items.length > 0 && look === 'list' && (
          <div className="lk-list">{items.map((r) => <WithFavorite key={r.id} kind="requests" id={r.id} name={r.title}><RequestRow r={r} fit={fits(r)} /></WithFavorite>)}</div>
        )}
        </div>}
        <MoreEnd list={list} />
      </div>
    </MarketShell>
  )
}

/** 올린 때: 방금 · n분 전 · n시간 전 · 어제 · n일 전, 일주일 넘으면 12.7 */
const agoText = (at) => {
  const sec = Math.max(0, (Date.now() - new Date(at).getTime()) / 1000)
  if (sec < 60) return '방금'
  if (sec < 3600) return `${Math.floor(sec / 60)}분 전`
  if (sec < 86400) return `${Math.floor(sec / 3600)}시간 전`
  const d = Math.floor(sec / 86400)
  if (d === 1) return '어제'
  if (d < 7) return `${d}일 전`
  const t = new Date(at)
  return `${t.getMonth() + 1}.${t.getDate()}`
}

const scopeCat = (r) => labelOf(CATEGORIES, r.category) || '기타'
const applyText = (n) => (n === 0 ? '첫 견적 기회' : `견적 ${n}개`)

const workText = (r) => (r.workDays ? `작업 ${r.workDays}일` : '작업 기간 협의')

/** 리스트 보기 한 줄: 분야 아이콘 · 제목/한 줄 설명/결과물 · 예산/지원 · 모집 마감 D-day */
function RequestRow({ r, fit }) {
  const due = requestDue(r)
  return (
    <Link to={`/market/requests/${r.id}`} className="lk-row is-req">
      <span className="lk-mark" data-cat={r.category ?? 'NONE'} aria-hidden="true">
        {r.coverUrl ? <img src={r.coverUrl} alt="" loading="lazy" /> : (CAT_SHORT[r.category] ?? '기타')}
      </span>
      <span className="lk-main">
        <span className="lk-top">
          <span>{scopeCat(r)}</span>
          {isNew(r.createdAt) && <span className="lk-new">신규</span>}
          {fit && <span className="lk-ok">내 기술과 맞아요</span>}
          {r.scope === 'VERIFIED_ONLY' && <span className="lk-acc">✓ 인증 전문가만</span>}
        </span>
        <p className="lk-name">{r.title}</p>
        {r.excerpt && <p className="lk-desc">{r.excerpt}</p>}
        <p className="lk-sub">
          {[workText(r), r.deliverables?.length ? r.deliverables.slice(0, 3).join(', ') : null, r.clientName, shortDay(r.createdAt)].filter(Boolean).join(' · ')}
        </p>
      </span>
      <span className="lk-end">
        <span className="lk-price num">{budgetText(r.budgetType, r.budgetMin, r.budgetMax)}</span>
        <span className={r.applicationCount === 0 ? 'lk-ok' : 'muted'} style={{ fontSize: 12.5 }}>{applyText(r.applicationCount)}</span>
        <ViewCount value={r.viewCount} />
      </span>
      {due ? <span className={`lk-due ${due.tone}`}>{due.text}</span> : <span />}
    </Link>
  )
}

/** 카드 보기 (크몽 느낌): 분야 색 표지(사진이 있으면 사진) · 분야/인증 칩 · D-day → 제목 → 설명 → 결과물 → 예산 | 지원 */
function RequestCardB({ r, fit }) {
  const navigate = useNavigate()
  const due = requestDue(r)
  const to = `/market/requests/${r.id}`
  return (
    <Link to={to} className="bk-card"
      ref={menuScope(() => ({
        title: r.title,
        items: [
          { key: 'rb-open', label: '의뢰 보기', icon: 'eye', onSelect: () => navigate(to) },
          r.category && { key: 'rb-cat', label: `${labelOf(CATEGORIES, r.category)} 의뢰만 보기`, icon: 'filter', onSelect: () => navigate(`/market/requests?category=${r.category}`) },
        ],
      }))}>
      <span className="bk-cover is-req" data-cat={r.category ?? 'NONE'}>
        <span className="bk-chips">
          <span className="bk-chip">{scopeCat(r)}</span>
          {fit && <span className="bk-chip dark">내 기술과 맞아요</span>}
          {r.scope === 'VERIFIED_ONLY' && <span className="bk-chip dark">인증 전문가만</span>}
        </span>
        {due && <span className={`bk-due ${due.tone}`}>{due.text}</span>}
      </span>
      <span className="bk-body">
        <span className="bk-by">
          <span className="bk-by-dot" aria-hidden="true"><SafeImg src={r.clientAvatarUrl} alt="" loading="lazy" fallback={(r.clientName || '?').slice(0, 1)} /></span>
          <span className="bk-by-name">{r.clientName || '의뢰인'}</span>
          {r.createdAt && <time dateTime={r.createdAt} title={new Date(r.createdAt).toLocaleString('ko-KR')}>· {agoText(r.createdAt)}</time>}
          <ViewCount value={r.viewCount} className="bk-views" />
        </span>
        <strong className="bk-title">{r.title}</strong>
        <span className="bk-desc">{r.excerpt || r.description || <span className="bk-muted">자세한 내용은 의뢰를 열어 확인해요</span>}</span>
        <span className="bk-sub">{workText(r)} · 받을 작업물 {r.deliverables?.length ? r.deliverables.slice(0, 3).join(', ') : '견적 보낼 때 정해요'}</span>
        <span className="bk-foot">
          <strong className="bk-price num">{budgetText(r.budgetType, r.budgetMin, r.budgetMax)}</strong>
          <span className={r.applicationCount === 0 ? 'bk-first' : 'bk-muted'}>{applyText(r.applicationCount)}</span>
        </span>
      </span>
    </Link>
  )
}

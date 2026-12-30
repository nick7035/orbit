import { useEffect, useId, useLayoutEffect, useRef, useState } from 'react'
import Icon from '../../../components/Icon.jsx'
import { Link, useLocation, useNavigate } from 'react-router-dom'
import { CATEGORIES, REQUEST_STATUS_VIEW, SCOPES, labelOf, requestStatusKey } from './codes.js'
import { budgetText, formatDate, StatusBadge, ViewCount } from './parts.jsx'
import { get } from '../../../api.js'
import { useLoginUser } from '../../../auth.js'
import { subscribe } from '../../../realtime.js'
import { isCommonPath, isStudioPath, workerMessages } from './studioPaths.js'
import useMarketUnread from './useMarketUnread.js'
import useMarketRole from './marketRole.js'
import useMarketPurpose, { isWorkerPurpose, setMarketPurpose, setWorkerSide, useWorkerSide } from './marketPurpose.js'
import './market.css'
import SearchBox from './SearchBox.jsx'
import CatArt from '../shop/CatArt.jsx'
import { WithFavorite } from './favorites.jsx'
import useMarketAdmin, { isAdminPath } from '../admin/useMarketAdmin.js'
import { menuScope, usePageMenu } from '../../../components/AppContextMenu.jsx'

export { isStudioPath }

/**
 * 메뉴는 두 자리예요. 위 탭(MarketTabs) = 공통, 왼쪽 메뉴(MarketNav) = 지금 쪽(의뢰인 / 전문가).
 *   공통 = 누구나 같이 쓰는 메뉴: 서비스 찾기 · 전문가 찾기 · 일거리 찾기 · 찜 목록. 전환해도 그대로예요
 *   의뢰인 = 의뢰를 올려 맡기는 쪽
 *   전문가 = 일을 받는 쪽 (코드에서는 studio): 일이 들어왔어요 · 진행 중인 일들 · 번 돈 · 내 가게
 *   메시지는 두 메뉴에 다 있어요 (의뢰인·전문가 대화를 한곳에서 보는 같은 화면)
 * on(pathname, search) 가 true 면 그 메뉴를 "지금 보는 화면" 으로 칠해요. badge 는 숫자 이름.
 * 묶음마다 줄을 띄워요. title 은 넓은 화면의 왼쪽 메뉴에서 묶음 위에 작은 제목으로 보여요 (좁은 화면 위 줄에서는 숨겨요)
 * tour 는 처음 쓰는 사람에게 보여 주는 둘러보기(MarketTour)가 이 메뉴를 가리킬 때 쓰는 이름이에요
 */
const has = (search, key, value) => new URLSearchParams(search).get(key) === value
const COMMON_MENU = [
  {
    title: '둘러보기',
    items: [
      { to: '/market', label: '서비스 찾기', tour: 'services', on: (p) => p === '/market' || p.startsWith('/market/services/') },
      // 전문가 찾기: 사람을 보고 맡길 때 (12/21 에 뺐다가 12/24 에 다시 넣었어요)
      { to: '/market/experts', label: '전문가 찾기', tour: 'profiles', on: (p) => p === '/market/experts' || p.startsWith('/market/teams/') },
      // 내 의뢰의 상세(/market/requests/:id)는 화면이 active 를 줘서 "내가 올린 일" 에 머물러요
      { to: '/market/requests', label: '일거리 찾기', tour: 's-requests', on: (p) => p === '/market/requests' || /^\/market\/requests\/\d+$/.test(p) },
      { to: '/market/favorites', label: '찜 목록', tour: 'favorites', on: (p) => p === '/market/favorites' },
    ],
  },
]
// 의뢰인 메뉴: [맡기기] 일 맡기기 → 내가 올린 일 → 맡긴 일(진행 중 · 완료·취소) → 메시지 → 문의 사항 | [내 정보] 내 프로필(전문가에게 보이는 사진과 이름)
const MARKET_MENU = [
  {
    title: '맡기기',
    items: [
      { to: '/market/requests/new', label: '일 맡기기', tour: 'new-request', on: (p) => p === '/market/requests/new' },
      // 내가 올린 일: 견적을 받고 고르기까지 (아직 산 게 아니라서 맡긴 일과 따로). 전문가를 고르면 외주가 되어 맡긴 일로 가요
      { to: '/contracts?tab=REQUESTS', label: '내가 올린 일', tour: 'my-requests', on: (p, q) => (p === '/contracts' && has(q, 'tab', 'REQUESTS')) || /^\/market\/requests\/\d+\/(edit|applications)$/.test(p) },
      // 소메뉴(children)는 옆의 +/− 로 펼치고 접어요 (NavGroup). 소메뉴를 보고 있으면 그 칸만 칠하고 "맡긴 일" 는 글자만 진하게
      { to: '/contracts?tab=CLIENT', label: '맡긴 일', tour: 'mine', on: (p, q) => (p === '/contracts' && !has(q, 'tab', 'WORKER') && !has(q, 'tab', 'REQUESTS')) || p.startsWith('/contracts/') || p.startsWith('/market/pay'),
        children: [
          { to: '/contracts?tab=CLIENT&filter=ACTIVE', label: '진행 중', on: (p, q) => p === '/contracts' && has(q, 'tab', 'CLIENT') && has(q, 'filter', 'ACTIVE') },
          { to: '/contracts?tab=CLIENT&filter=DONE', label: '끝난 일', on: (p, q) => p === '/contracts' && has(q, 'tab', 'CLIENT') && has(q, 'filter', 'DONE') },
        ] },
      { to: '/messages', label: '채팅', tour: 'messages', on: (p) => p === '/messages', badge: 'unread' },
      { to: '/market/inquiries', label: '문의 사항', tour: 'inquiries', on: (p) => p === '/market/inquiries', badge: 'answers' },
    ],
  },
  {
    title: '내 정보',
    items: [{ to: '/market/me', label: '내 프로필', tour: 'my-profile', on: (p) => p === '/market/me' }],
  },
]
// 전문가 메뉴: [일 받기] 일이 들어왔어요(견적 보낸 의뢰도 여기 탭에서) → 진행 중인 일들 → 번 돈 → 메시지 → 문의 사항 | [내 가게] 내 서비스 → 포트폴리오 → 내 프로필
// 일하는 순서(받기 → 진행 → 돈)대로 두고, 접는 소메뉴 없이 한눈에 보여요. 서비스 등록은 "내 서비스" 화면 안의 버튼이에요
const STUDIO_MENU = [
  {
    title: '일 받기',
    items: [
      { to: '/studio', label: '일이 들어왔어요', tour: 's-inbox', on: (p) => p === '/studio', badge: 'newInbox' },
      // 숫자는 달지 않아요: 진행 중인 일의 개수라 눌러도 안 없어져서 알림처럼 보였어요 (개수는 화면 안 '진행 중' 칩에)
      { to: '/contracts?tab=WORKER', label: '진행 중인 일들', tour: 's-working', on: (p, q) => (p === '/contracts' && has(q, 'tab', 'WORKER')) || p.startsWith('/contracts/') },
      { to: '/studio/earnings', label: '번 돈', tour: 's-earnings', on: (p) => p === '/studio/earnings' },
      { to: workerMessages(), label: '채팅', tour: 's-messages', on: (p) => p === '/messages', badge: 'unread' },
      { to: '/studio/inquiries', label: '문의 사항', tour: 's-inquiries', on: (p) => p === '/studio/inquiries', badge: 'answers' },
    ],
  },
  {
    title: '내 가게',
    items: [
      { to: '/market/products', label: '내 서비스', tour: 's-products', on: (p) => p === '/market/products' || p === '/market/sell' },
      { to: '/market/portfolio', label: '포트폴리오', tour: 's-portfolio', on: (p) => p === '/market/portfolio' },
      { to: '/market/profile', label: '내 프로필', tour: 's-profile', on: (p) => p === '/market/profile' },
    ],
  },
]

// 관리자 메뉴 (/market/admin). 설정의 관리자 이메일로 로그인한 사람에게만 보여요 (useMarketAdmin). 들어가는 길은 시작 화면의 선택지와 왼쪽 메뉴 맨 아래의 "관리자 페이지 이동"
const adminItem = (path, label, tour, badge, also = []) => ({ to: `/market/admin${path}`, label, tour, badge, on: (p) => [path, ...also].some((x) => p === `/market/admin${x}`) })
const ADMIN_MENU = [
  { title: '한눈에', items: [adminItem('', '대시보드', 'a-home')] },
  {
    title: '처리하기',
    items: [
      adminItem('/inquiries', '문의 사항', 'a-inquiries', 'openInquiries'),
      adminItem('/reports', '신고', 'a-reports', 'openReports'),
    ],
  },
  {
    title: '살펴보기',
    items: [
      adminItem('/members', '회원', 'a-members'),
      adminItem('/services', '서비스·의뢰·리뷰', 'a-services', undefined, ['/requests', '/reviews']), // 셋은 화면 안의 칸으로 바꿔 봐요
      adminItem('/contracts', '외주', 'a-contracts'),
      adminItem('/fees', '수수료·출금', 'a-fees'),
      adminItem('/actions', '처리 기록', 'a-actions'),
    ],
  },
]
const useAdminMode = (pathname) => useMarketAdmin().admin && isAdminPath(pathname)
/** 지금 보여 줄 역할 메뉴 (공통 메뉴 뺀 것) */
const roleMenu = (studio) => (studio ? STUDIO_MENU : MARKET_MENU)

/**
 * 지금 화면의 마켓 틀 설정(mode·active). 메뉴는 위 막대(MarketNav)가 그리는데, 어느 메뉴를 칠할지는
 * 화면(MarketShell)이 정해서 여기에 알려 줘요.
 */
let shellState = { mode: undefined, active: undefined }
const shellListeners = new Set()
function setShellState(next) {
  if (next.mode === shellState.mode && next.active === shellState.active) return
  shellState = next
  shellListeners.forEach((fn) => fn())
}
export function useShellState() {
  const [st, setSt] = useState(shellState)
  useEffect(() => {
    const fn = () => setSt(shellState)
    shellListeners.add(fn)
    fn()
    return () => shellListeners.delete(fn)
  }, [])
  return st
}

/** 메뉴 숫자 (스튜디오: 새로 들어온 일, 관리자: 답변할 문의 · 처리할 신고). 화면을 옮길 때마다 새로 */
function useMenuCounts(enabled, pathname, url) {
  const user = useLoginUser()
  const [counts, setCounts] = useState({})
  useEffect(() => {
    if (!user || !enabled) return undefined
    let alive = true
    const load = () => get(url).then((r) => alive && setCounts(r)).catch(() => {})
    load()
    // 같은 화면 안에서 숫자가 바뀌면(의뢰함 항목을 열어 봄 등) 바로 다시 세요
    window.addEventListener('market:counts', load)
    return () => {
      alive = false
      window.removeEventListener('market:counts', load)
    }
  }, [user, enabled, pathname, url])
  return counts
}

/**
 * 마켓 화면 틀: 제목·설명 → 거르기(분야·상태 칩) → 본문. 메뉴는 위 막대(MarketNav)에 있어요.
 *   <MarketShell title="공개 의뢰" description="..." actions={<button/>} side={<SideList .../>}>…</MarketShell>
 * side(거르기)는 제목 아래에 가로 칩으로 보여요.
 * active 에 메뉴 주소(예: MY_REQUESTS)를 주면 주소와 상관없이 그 메뉴를 칠해요
 * (내 의뢰 상세·그 의뢰의 외주 화면이 "개별 의뢰" 로 옮겨 가지 않고 "내가 올린 일" 에 머물게).
 */
export const MY_REQUESTS = '/contracts?tab=REQUESTS' // 내가 올린 일 (전문가를 고르기 전까지)

export default function MarketShell({ title, description, actions, side, art, children, flush, mode, active, band }) {
  const { pathname, search } = useLocation()
  const studio = useSide(mode)
  const goTo = useNavigate()
  const worker = useWorkerEntry()
  const place = useSwitchPlace()
  const admin = useAdminMode(pathname)
  const menu = admin ? ADMIN_MENU : [...COMMON_MENU, ...roleMenu(studio)]
  // 메뉴는 위 막대(MarketNav)에 있어요. 어느 메뉴를 칠할지만 알려 줘요
  useEffect(() => {
    setShellState({ mode, active })
    return () => setShellState({ mode: undefined, active: undefined })
  }, [mode, active])
  const main = useEnter(pathname === '/contracts' ? `${pathname}?${new URLSearchParams(search).get('tab')}` : pathname)
  usePageMenu(() => ({
    title: admin ? '관리자' : studio ? '전문가' : '의뢰인',
    items: [
      ...menu.flatMap((g) => g.items.flatMap((it) => (it.children?.some((c) => c.to === it.to) ? it.children : [it, ...(it.children ?? [])]))).filter((it) => !it.on(pathname, search)).map((it) => ({ key: `mk-${it.to}`, label: it.label, icon: 'arrowRight', onSelect: () => goTo(it.to) })),
      { divider: true },
      { key: 'mk-switch', label: studio ? '의뢰인으로 전환' : '전문가로 전환', icon: 'split', onSelect: () => { if (studio) setWorkerSide(false); else worker.enter(); goTo(studio ? place : worker.to) } },
    ],
  }))
  return (
    <>
    {/* band: 본문 폭을 넘어 화면 끝까지 까는 머리 (마켓 첫 화면의 제목·검색·장부) */}
    {band}
    <div className={`mk-shell${studio ? ' is-studio' : ''}`}>
      <main ref={main} className={`mk-main${flush ? ' is-flush' : ''}${art ? ' has-art' : ''}`}>
        {/* art: 제목·분야·검색 오른쪽 빈 곳에 놓는 그림 */}
        {art}
        {(title || actions) && (
          <header className="mk-main-head">
            <div>
              {title && <h1>{title}</h1>}
              {description && <p>{description}</p>}
            </div>
            {actions && <div className="mk-main-actions">{actions}</div>}
          </header>
        )}
        {side && <div className="mk-filterbox">{side}</div>}
        {children}
      </main>
    </div>
    </>
  )
}

/**
 * 메뉴로 화면을 옮기면 새 화면이 짧게 떠올라요. 앞 화면은 바로 사라져서 둘이 겹쳐 보이지 않아요.
 * place 가 바뀔 때만 움직여요 (한 화면 안에서 거르기·탭만 바꾸면 가만히 있어요). 왼쪽 메뉴와 위 막대는 움직이지 않아요.
 */
function useEnter(place) {
  const main = useRef(null)
  useLayoutEffect(() => {
    if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) return undefined
    const band = main.current.parentElement.previousElementSibling
    const runs = [main.current, band?.matches('.mh-band') && band].filter(Boolean).map((el) => el.animate(
      [{ opacity: 0.25, transform: 'translateY(10px)' }, { opacity: 1, transform: 'none' }], // 0 부터면 한순간 텅 비어서 깜빡여 보여요
      { duration: 360, easing: 'cubic-bezier(.25, .7, .3, 1)' },
    ))
    return () => runs.forEach((a) => a.cancel())
  }, [place])
  return main
}

/**
 * 전문가 쪽으로 가는 길. 어디로 갈지는 useSwitchPlace 가 정해요 (보던 탭에 그대로).
 * 프로필이 있으면 의뢰인으로 들어왔어도 역할을 전문가로 바꾸고, 없으면 견적을 보낼 때 만들어요. 로그인 전이어도 메뉴는 자유롭게 바꿔 봐요.
 */
function useWorkerEntry() {
  const place = useSwitchPlace()
  const role = useMarketRole()
  const purpose = useMarketPurpose()
  return {
    hasProfile: role.hasProfile,
    to: place,
    enter: () => {
      if (role.hasProfile && !isWorkerPurpose(purpose)) setMarketPurpose(role.crews.length > 0 && !role.personal ? 'crew' : 'solo')
      setWorkerSide(true)
    },
  }
}

/**
 * 맡길래요 ↔ 일할래요 를 바꿀 때 보여 줄 화면: 같이 쓰는 탭(서비스·전문가·일거리 찾기, 찜 목록)을 보고 있으면 그대로 있고,
 * 한쪽에만 있는 화면(맡긴 일, 일이 들어왔어요, 내가 올린 일의 상세 …)이면 서비스 찾기로 가요.
 */
function useSwitchPlace() {
  const { pathname, search } = useLocation()
  const { mode } = useShellState()
  return !mode && isCommonPath(pathname) ? pathname + search : '/market'
}

/** 전문가 쪽이면 true: 화면이 정한 mode → 같이 쓰는 화면이면 보던 쪽 → 주소 순서로 정해요 */
function useSide(mode) {
  const { pathname, search } = useLocation()
  const worker = useWorkerSide()
  if (mode) return mode === 'studio'
  return isCommonPath(pathname) ? worker : isStudioPath(pathname, search)
}

/** 지금 화면이 전문가 쪽이면 true, 의뢰인 쪽이면 false */
export function useStudioMode() {
  return useSide(useShellState().mode)
}

/**
 * 의뢰인 ↔ 전문가 전환 버튼. 넓은 화면에서는 왼쪽 메뉴 맨 위, 좁은 화면에서는 로고 옆이에요. 위 탭(공통)은 그대로 두고 이 아래 메뉴만 바뀌어요.
 */
export function MarketSwitch() {
  const { pathname } = useLocation()
  const studio = useStudioMode()
  const worker = useWorkerEntry()
  const place = useSwitchPlace()
  const stay = place !== '/market' || pathname === '/market' // 같은 화면이면 뒤로 가기에 같은 칸이 쌓이지 않게
  const admin = useAdminMode(pathname) // 관리자 페이지는 마켓도 전문가도 아니라서 아무 쪽도 칠하지 않아요
  const purpose = useMarketPurpose()
  if (pathname === '/market/start') return null
  return (
    <div className={`mk-mode${admin ? ' is-none' : studio ? ' is-worker' : ''}`} role="group" aria-label="의뢰인·전문가 화면 전환">
      <Link className={`mk-mode-btn${studio || admin ? '' : ' is-on'}`} to={place} replace={stay} aria-current={studio || admin ? undefined : 'true'} onClick={() => { setWorkerSide(false); if (admin && !purpose) setMarketPurpose('client') }} title="의뢰인 화면: 일 맡기기 · 맡긴 일">맡길래요</Link>
      <Link className={`mk-mode-btn${studio ? ' is-on' : ''}`} data-tour="studio" to={worker.to} replace={stay && worker.to === place} onClick={worker.enter} aria-current={studio ? 'true' : undefined}
        title={worker.hasProfile ? '전문가 화면: 일이 들어왔어요 · 진행 중인 일들 · 내 가게' : '일거리를 찾아 개인이나 팀으로 일을 받아요'}>일할래요</Link>
    </div>
  )
}

/**
 * 마켓 웹 위 막대의 메뉴 (로고 옆 가로 한 줄). 의뢰인 화면이면 의뢰인 메뉴, 전문가 화면이면 전문가 메뉴.
 * 둘러보기(MarketTour)가 data-tour 이름으로 메뉴를 찾아요.
 */
const navIcons = {
  services: 'grid', profiles: 'users', 'new-request': 'plus', 'my-requests': 'file', mine: 'folder', 'my-profile': 'user', messages: 'chat', favorites: 'heart',
  's-inbox': 'folder', 's-working': 'board',
  's-requests': 'search', 's-earnings': 'trendUp', 's-products': 'tag', 's-portfolio': 'image', 's-profile': 'user', 's-messages': 'chat',
  inquiries: 'info', 's-inquiries': 'info',
  'a-home': 'home', 'a-inquiries': 'info', 'a-members': 'users', 'a-services': 'grid', 'a-contracts': 'board',
  'a-reports': 'flag', 'a-fees': 'chart', 'a-actions': 'history',
}

/** 둘러보기(MarketTour)가 접힌 소메뉴를 비추려 할 때 먼저 펼치라고 보내는 알림 (detail = data-tour 이름) */
export const TOUR_SHOW = 'orbit:market-tour-show'

/**
 * 소메뉴가 있는 메뉴 한 묶음. 넓은 화면에서는 옆의 + 를 누르면 − 로 바뀌면서 소메뉴가 위에서부터 차례로 펼쳐져요.
 * 메뉴 이름을 눌러도 펼쳐지고, 그 화면을 보는 중에 또 누르면 접혀요. 소메뉴 화면에 들어와 있으면 저절로 펼쳐 둬요.
 * 좁은 화면의 가로 메뉴에서는 전처럼 한 줄에 다 보여요 (+ 없음).
 */
function NavGroup({ item, here, childOn, link, children }) {
  const [open, setOpen] = useState(childOn)
  const id = useId()
  useEffect(() => { if (childOn) setOpen(true) }, [childOn])
  useEffect(() => {
    const show = (e) => { if (item.children.some((c) => c.tour === e.detail)) setOpen(true) }
    window.addEventListener(TOUR_SHOW, show)
    return () => window.removeEventListener(TOUR_SHOW, show)
  }, [item])
  return (
    <div className={`mk-gnb-group${open ? ' is-open' : ''}`}>
      <div className="mk-gnb-row" onClick={(e) => { if (e.target.closest('a')) setOpen((v) => (here ? !v : true)) }}>
        {link}
        <button type="button" className={`mk-gnb-toggle${here ? ' is-on' : ''}`} aria-expanded={open} aria-controls={id}
          aria-label={`${item.label} 메뉴 ${open ? '접기' : '펼치기'}`} onClick={() => setOpen((v) => !v)} />
      </div>
      <div className="mk-gnb-subs" id={id}><div className="mk-gnb-subs-in">{children}</div></div>
    </div>
  )
}

/** 빨간색으로 알릴 숫자: 새 답변(회원) · 관리자가 처리할 일 */
const ALERTS = new Set(['answers', 'openInquiries', 'openReports'])

/** 새 문의(관리자)나 답변(문의한 사람)이 오면 화면을 옮기지 않아도 메뉴 숫자를 바로 다시 세요 */
function useInquiryPush() {
  const id = useLoginUser()?.id
  useEffect(() => {
    if (id == null) return undefined
    return subscribe('/user/queue/market', (ev) => { if (ev.type === 'INQUIRY') window.dispatchEvent(new Event('market:counts')) })
  }, [id])
}

/**
 * 의뢰인·전문가가 같이 쓰는 위 탭 (서비스 찾기 · 전문가 찾기 · 일거리 찾기 …… 찜 목록).
 * 넓은 화면에서는 로고 옆, 좁은 화면에서는 로고 아래 한 줄이에요. 관리자 페이지와 시작 화면에는 없어요.
 */
const TAB_ICONS = { services: 'grid', profiles: 'users', 's-requests': 'search', favorites: 'heart' }
export function MarketTabs() {
  const { pathname, search } = useLocation()
  const { active } = useShellState()
  const admin = useAdminMode(pathname)
  if (admin || pathname === '/market/start') return null
  return (
    <nav className="mk-top-tabs" aria-label="둘러보기">
      {COMMON_MENU.flatMap((g) => g.items).map((it) => {
        const on = !active && it.on(pathname, search)
        return (
          <Link key={it.to} to={it.to} data-tour={it.tour} className={`mk-top-tab${on ? ' is-on' : ''}${it.tour === 'favorites' ? ' is-fav' : ''}`} title={it.tour === 'favorites' ? it.label : undefined} aria-current={on ? 'page' : undefined}>
            <Icon name={TAB_ICONS[it.tour]} size={18} /><span>{it.label}</span>
          </Link>
        )
      })}
    </nav>
  )
}

export function MarketNav() {
  const { pathname, search } = useLocation()
  const { active, mode } = useShellState()
  const studio = useStudioMode()
  const unread = useMarketUnread()
  const admin = useAdminMode(pathname)
  // 문의 사항: 마켓·전문가 메뉴에는 안 읽은 답변 수 (관리자 메뉴의 답변할 문의 수는 summary 에 있어요)
  const answers = useMenuCounts(!admin, pathname, '/api/market/inquiries/unread-count')
  useInquiryPush()
  const counts = { ...useMenuCounts(studio || admin, pathname, admin ? '/api/market/admin/summary' : '/api/market/studio/summary'), unread, answers: answers.count }
  // 쪽이 정해진 화면을 보면 기억해 둬요. 그다음 둘러보기로 가도 그쪽 메뉴에 머물게
  useEffect(() => {
    const now = shellState.mode // mode 는 화면을 막 옮긴 순간 앞 화면 값일 수 있어서 지금 값을 바로 읽어요
    if (admin || pathname === '/market/start' || (!now && isCommonPath(pathname))) return
    setWorkerSide(now ? now === 'studio' : isStudioPath(pathname, search))
  }, [admin, pathname, search, mode])
  const menu = admin ? ADMIN_MENU : roleMenu(studio)
  if (pathname === '/market/start') return <nav className="mk-gnb" aria-label="마켓" />
  return (
    <nav className="mk-gnb" aria-label={admin ? '관리자 메뉴' : studio ? '전문가 메뉴' : '의뢰인 메뉴'}>
      {menu.flatMap((g, gi) => [
        g.title ? <span key={`title-${gi}`} className={`mk-gnb-title${gi > 0 ? ' is-group-start' : ''}`}>{g.title}</span> : null,
        ...g.items.map((it, ii) => ({ it, start: gi > 0 && ii === 0 && !g.title })),
      ]).map((x) => {
        if (!x || !x.it) return x
        const { it, start } = x
        const isOn = (m) => (active ? m.to === active : m.on(pathname, search))
        const childOn = !active && (it.children ?? []).some((c) => c.on(pathname, search))
        const on = isOn(it) && !childOn
        const n = it.badge ? counts[it.badge] ?? 0 : 0
        const link = (
          <Link key={it.to} to={it.to} data-tour={it.tour} className={`mk-gnb-item${on ? ' is-on' : ''}${childOn ? ' is-parent-on' : ''}${start ? ' is-group-start' : ''}`} aria-current={on ? 'page' : undefined}>
            <Icon name={navIcons[it.tour]} className="mk-nav-icon" size={19} />{it.label}
            {n > 0 && it.badge === 'unread' && (
              <span className="mk-gnb-dot" role="status" aria-label={`안 읽은 메시지 ${n}개`} title={`안 읽은 메시지 ${n}개`} />
            )}
            {n > 0 && it.badge !== 'unread' && <span className={`mk-gnb-badge num${ALERTS.has(it.badge) ? ' is-alert' : ''}`}>{n > 99 ? '99+' : n}</span>}
          </Link>
        )
        if (!it.children) return link
        return <NavGroup key={it.to} item={it} here={on} childOn={childOn} link={link}>{it.children.map((c, ci) => {
          const cOn = !active && c.on(pathname, search)
          return (
            <Link key={c.to} to={c.to} data-tour={c.tour} style={{ '--i': ci }} className={`mk-gnb-item mk-gnb-sub${cOn ? ' is-on' : ''}`} aria-current={cOn ? 'page' : undefined}>
              {c.label}
            </Link>
          )
        })}</NavGroup>
      })}
    </nav>
  )
}

/**
 * 마켓 위쪽 검색창 (+ "일 맡기기"). 검색어는 주소의 ?q= 로 남겨서 새로 고쳐도 그대로예요. 모양과 추천은 SearchBox 에 있어요.
 *   <SearchBar placeholder="서비스·팀 이름, 기술로 찾기" value={q} onSearch={setQ} />
 *   cta={false} 면 "일 맡기기" 버튼 없이 검색창만 (버튼은 화면 머리에 둘 때)
 */
export function SearchBar({ cta = true, ...box }) {
  const navigate = useNavigate()
  return (
    <div className="mk-search-row">
      <SearchBox {...box} />
      {cta && (
        <button type="button" className="btn btn-primary mk-cta" onClick={() => navigate('/market/requests/new')}>
          + 일 맡기기
        </button>
      )}
    </div>
  )
}

/**
 * 거르기 칩 한 줄 (예: 분야). 제목 아래에 가로로 놓이고, 많으면 다음 줄로 넘어가요.
 *   <SideList title="분야" items={[{value:'', label:'전체'}, ...]} value={category} onChange={setCategory} />
 */
export function SideList({ title, items, value, onChange }) {
  const box = useRef(null)
  const glide = useGlide(box, value, items.length)
  return (
    <div className="mk-filter" role="group" aria-label={title}>
      <span className="mk-filter-title">{title}</span>
      <div className={`mk-fchips${glide ? ' has-glide' : ''}`} ref={box}>
        {/* 고른 칸 뒤 바탕: 다른 칸을 누르면 그 자리로 미끄러져 가요 (useGlide) */}
        {glide && <span className={`mk-fchip-glide${glide.moving ? ' is-moving' : ''}`} aria-hidden="true"
          style={{ transform: `translate(${glide.x}px, ${glide.y}px)`, width: glide.w, height: glide.h }} />}
        {items.map((it) => (
          <button key={it.value || 'all'} type="button" data-value={it.value} data-cat={it.icon ? it.value || undefined : undefined} className={`mk-fchip${value === it.value ? ' is-on' : ''}`}
            aria-pressed={value === it.value} onClick={() => onChange(it.value)}>
            {it.icon && <Icon name={it.icon} size={15} />}
            {it.label}
            {it.count != null && <span className="mk-fchip-count num">{it.count}</span>}
          </button>
        ))}
      </div>
    </div>
  )
}

/**
 * 칩 묶음(box) 안에서 고른 칸(.is-on)의 자리와 크기를 재요. 바탕 하나를 그 자리로 옮겨서
 * 칸을 바꿀 때 뚝 끊기지 않고 미끄러지게 해요. 처음 그릴 때와 창 크기가 바뀔 때는 움직이지 않고 바로 놓아요.
 */
function useGlide(box, value, count) {
  const [g, setG] = useState(null)
  const placed = useRef(false)
  useLayoutEffect(() => {
    const el = box.current
    if (!el) return
    const measure = (moving) => {
      const on = el.querySelector('.mk-fchip.is-on')
      if (!on) return setG(null)
      setG({ x: on.offsetLeft, y: on.offsetTop, w: on.offsetWidth, h: on.offsetHeight, moving })
    }
    measure(placed.current)
    placed.current = true
    const ro = new ResizeObserver(() => measure(false))
    ro.observe(el)
    el.querySelectorAll('.mk-fchip').forEach((chip) => ro.observe(chip)) // 개수가 늦게 붙어 칸이 넓어져도 맞게
    return () => ro.disconnect()
  }, [box, value, count])
  return g
}

export const CATEGORY_ITEMS = [{ value: '', label: '전체', icon: 'grid' }, ...CATEGORIES]
/** 서비스·전문가·일거리 찾기용: 분야를 고르지 않은 것(NONE)만 보는 '기타' 칸을 끝에 하나 더 */
export const SHOP_CATEGORY_ITEMS = [...CATEGORY_ITEMS, { value: 'NONE', label: '기타', icon: 'more' }]

/**
 * 의뢰 표지. 의뢰에는 사진이 없어서 분야 색 + 제목 + 예산으로 만들어요.
 * 나중에 첨부 이미지로 바꾸고 싶으면 여기만 고치면 돼요.
 */
export function RequestCover({ r }) {
  return (
    <div className={`mk-cover mk-cover-${r.category ?? 'NONE'}${r.coverUrl ? ' has-photo' : ''}`}
      data-cat={r.category ?? 'NONE'} style={r.coverUrl ? { backgroundImage: `url("${r.coverUrl}")` } : undefined}>
      {!r.coverUrl && <CatArt category={r.category} className="cat-art mk-cover-art" />}
      <div className="mk-cover-top">
        {r.scope && r.scope !== 'ALL' && <span className="mk-cover-chip">{labelOf(SCOPES, r.scope)}</span>}
      </div>
      <div className="mk-cover-cat">{labelOf(CATEGORIES, r.category) || '기타'}</div>
      <div className="mk-cover-title">{r.title}</div>
      <div className="mk-cover-foot">
        <span className="mk-cover-budget num">{budgetText(r.budgetType, r.budgetMin, r.budgetMax)}</span>
        {r.deliverables?.slice(0, 2).map((d, i) => <span key={i} className="mk-cover-chip">{d}</span>)}
      </div>
    </div>
  )
}

/** 의뢰 아이콘에 넣을 짧은 분야 이름 */
export const CAT_SHORT = { DEV_APP: '앱', DEV_WEB: '웹', DESIGN: '디자인', DOC: 'PPT', VIDEO: '영상', MARKETING: '마케팅' }

/** 마감까지 남은 날: D-3 · 오늘 마감 · 마감 지남 */
/** 모집 마감일이 지났나요 (그날까지는 받아요). 지나면 일거리 찾기에서 내려가고 새 지원을 받지 않아요 */
export function recruitEnded(due) {
  if (!due) return false
  const today = new Date(); today.setHours(0, 0, 0, 0)
  return new Date(`${due}T00:00:00`) < today
}

export function dday(due) {
  if (!due) return null
  const today = new Date(); today.setHours(0, 0, 0, 0)
  const d = Math.round((new Date(`${due}T00:00:00`) - today) / 86400000)
  if (d < 0) return { text: '견적 마감', tone: 'past' }
  if (d === 0) return { text: '오늘 견적 마감', tone: 'soon' }
  return { text: `D-${d}`, tone: d <= 3 ? 'soon' : '' }
}

/** 의뢰 목록에 붙는 표시: 마감일을 정한 의뢰는 D-7, 정하지 않은 의뢰는 "견적 받는 중" (알아서 끝나는 날은 의뢰인에게만 보여요) */
export function requestDue(r) {
  if (!r.recruitAuto || recruitEnded(r.recruitUntil)) return dday(r.recruitUntil)
  return r.status === 'OPEN' ? { text: '견적 받는 중', tone: 'open' } : null
}

/**
 * 의뢰 목록: 한 줄에 의뢰 하나 (채용 공고처럼 훑어보기 쉽게).
 * 왼쪽 분야 아이콘(사진이 있으면 사진) · 가운데 제목·결과물·정보 · 오른쪽 예산·마감.
 *   <RequestGrid items={list} linkOf={(r) => `/market/requests/${r.id}`} showStatus />
 * onDelete 를 주면 지울 수 있는 의뢰(canDelete)마다 오른쪽에 "삭제" 버튼과 우클릭 메뉴가 생겨요 (내가 올린 일).
 * favorite 를 주면 줄마다 하트가 붙어요 (찜한 의뢰).
 */
/** 올린 지 이틀 안이면 NEW */
const isNew = (at) => at && Date.now() - new Date(at).getTime() < 2 * 24 * 3600 * 1000

export function RequestGrid({ items, linkOf, showStatus, linkState, onDelete, canDelete, favorite = false }) {
  const navigate = useNavigate()
  if (!items?.length) return null
  return (
    <div className="rq-list">
      {items.map((r) => {
        const due = showStatus && r.recruitAuto && !recruitEnded(r.recruitUntil) ? null : requestDue(r) // 모집 마감까지 (상태 배지가 있으면 겹치지 않게)
        const cat = labelOf(CATEGORIES, r.category) || '기타'
        const deletable = onDelete && (!canDelete || canDelete(r))
        const row = (
          <Link key={r.id} to={linkOf(r)} state={linkState}
            ref={menuScope(() => ({
              title: r.title,
              items: [
                { key: 'rq-open', label: '의뢰 보기', icon: 'eye', onSelect: () => navigate(linkOf(r), { state: linkState }) },
                r.category && { key: 'rq-cat', label: `${labelOf(CATEGORIES, r.category) || '같은 분야'} 의뢰 모아 보기`, icon: 'filter', onSelect: () => navigate(`/market/requests?category=${r.category}`) },
                { key: 'rq-new', label: '일 맡기기', icon: 'plus', onSelect: () => navigate('/market/requests/new') },
                deletable && { divider: true },
                deletable && { key: 'rq-del', label: '의뢰 삭제', icon: 'trash', danger: true, onSelect: () => onDelete(r) },
              ],
            }))}
            className="rq-row">
            <span className="rq-icon" data-cat={r.category ?? 'NONE'} aria-hidden="true"
              style={r.coverUrl ? { backgroundImage: `url("${r.coverUrl}")` } : undefined}>
              {!r.coverUrl && (CAT_SHORT[r.category] ?? '의뢰')}
            </span>
            <span className="rq-main">
              <span className="rq-tags">
                {showStatus && <StatusBadge map={REQUEST_STATUS_VIEW} value={requestStatusKey(r.status, r.contractStatus)} />}
                {showStatus && r.contractStatus === 'CANCELLED' && r.status !== 'AWARDED' && <span className="pill bad" title="골랐던 전문가와의 외주가 취소됐어요. 받은 견적 중에서 다시 고를 수 있어요">외주 취소됨</span>}
                <span className="rq-cat">{cat}</span>
                {r.scope && r.scope !== 'ALL' && <span className="rq-scope">{labelOf(SCOPES, r.scope)}</span>}
                {!showStatus && isNew(r.createdAt) && <span className="rq-new">NEW</span>}
              </span>
              <span className="rq-title">{r.title}</span>
              {r.excerpt && <span className="rq-excerpt">{r.excerpt}</span>}
              {r.deliverables?.length > 0 && (
                <span className="rq-deliv">{r.deliverables.slice(0, 4).map((d, i) => <span key={i}>{d}</span>)}</span>
              )}
              <span className="rq-meta">
                <span>{r.clientName}</span>
                <span className={r.applicationCount === 0 && !showStatus ? 'rq-first' : undefined}>
                  {r.applicationCount === 0 && !showStatus ? '첫 견적을 기다려요' : `견적 ${r.applicationCount}개`}
                </span>
                <span>{formatDate(r.createdAt)} 올림</span>
                <ViewCount value={r.viewCount} />
              </span>
            </span>
            <span className="rq-side">
              <span className="rq-budget num">{budgetText(r.budgetType, r.budgetMin, r.budgetMax)}</span>
              {due && <span className={`rq-due ${due.tone}`}>{due.text}{r.recruitUntil && !r.recruitAuto && <small> · {r.recruitUntil.slice(5).replace('-', '.')} 견적 마감</small>}</span>}
              <span className="rq-work muted small">{r.workDays ? `작업 ${r.workDays}일` : '작업 기간 협의'}</span>
              {deletable && (
                <button type="button" className="btn btn-ghost btn-sm rq-del"
                  onClick={(e) => {
                    // 줄 전체가 링크라서 누른 게 의뢰 열기로 번지지 않게 막아요
                    e.preventDefault()
                    e.stopPropagation()
                    onDelete(r)
                  }}>삭제</button>
              )}
            </span>
          </Link>
        )
        return favorite ? <WithFavorite key={r.id} kind="requests" id={r.id} name={r.title}>{row}</WithFavorite> : row
      })}
    </div>
  )
}

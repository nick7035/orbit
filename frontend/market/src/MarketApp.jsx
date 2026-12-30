import { Fragment, useEffect, useRef, useState } from 'react'
import { Link, Navigate, Route, Routes, useLocation } from 'react-router-dom'
import { useLoginUser, wasExpired } from '../../src/auth.js'
import askLogout from '../../src/components/askLogout.js'
import AppContextMenu from '../../src/components/AppContextMenu.jsx'
import Avatar from '../../src/components/Avatar.jsx'
import Icon from '../../src/components/Icon.jsx'
import OrbitLogo from '../../src/components/OrbitLogo.jsx'
import NotificationBell from '../../src/features/notification/NotificationBell.jsx'
import useScrollPlace from '../../src/components/useScrollPlace.js'
import { isMarketPath } from '../../src/paths.js'
import { MarketNav, MarketSwitch, MarketTabs, useStudioMode } from '../../src/features/market/common/layout.jsx'
import useMarketPurpose from '../../src/features/market/common/marketPurpose.js'
// 마켓 A: 마켓·판매
import MarketPage from '../../src/features/market/shop/MarketPage.jsx'
import ExpertsPage from '../../src/features/market/shop/ExpertsPage.jsx'
import MarketNotificationSettingsPage from '../../src/features/market/common/MarketNotificationSettingsPage.jsx'
import FavoritesPage from '../../src/features/market/shop/FavoritesPage.jsx'
import SellPage from '../../src/features/market/shop/SellPage.jsx'
import MyProfilePage from '../../src/features/market/shop/MyProfilePage.jsx'
import ClientProfilePage from '../../src/features/market/shop/ClientProfilePage.jsx'
import { PortfolioPage, ProductsPage } from '../../src/features/market/shop/MyRoomPages.jsx'
import ServiceDetailPage from '../../src/features/market/shop/ServiceDetailPage.jsx'
import TeamProfilePage from '../../src/features/market/shop/TeamProfilePage.jsx'
import MarketStartPage from '../../src/features/market/shop/MarketStartPage.jsx'
import CasePage from '../../src/features/market/shop/CasePage.jsx'
// 마켓 B: 의뢰·소통
import RequestListPage from '../../src/features/market/request/RequestListPage.jsx'
import RequestFormPage from '../../src/features/market/request/RequestFormPage.jsx'
import RequestDetailPage from '../../src/features/market/request/RequestDetailPage.jsx'
import ApplicationsPage from '../../src/features/market/request/ApplicationsPage.jsx'
import MessagesPage from '../../src/features/market/message/MessagesPage.jsx'
import StudioPage from '../../src/features/market/studio/StudioPage.jsx'
import AdminFeesPage from '../../src/features/market/studio/AdminFeesPage.jsx'
import EarningsPage from '../../src/features/market/studio/EarningsPage.jsx'
// 관리자 페이지
import AdminHomePage from '../../src/features/market/admin/AdminHomePage.jsx'
import { AdminActionsPage, AdminContractsPage, AdminMembersPage, AdminRequestsPage, AdminReviewsPage, AdminServicesPage } from '../../src/features/market/admin/AdminListPages.jsx'
import AdminInquiriesPage from '../../src/features/market/admin/AdminInquiriesPage.jsx'
import AdminReportsPage from '../../src/features/market/admin/AdminReportsPage.jsx'
import useMarketAdmin, { isAdminPath } from '../../src/features/market/admin/useMarketAdmin.js'
// 마켓 C: 외주 진행
import ContractListPage from '../../src/features/market/contract/ContractListPage.jsx'
import ContractPage from '../../src/features/market/contract/ContractPage.jsx'
import PaymentPage from '../../src/features/market/contract/PaymentPage.jsx'
import OrbitAppAsk from '../../src/components/OpenOrbitApp.jsx'
import { askOrbitApp, useOrbitAppEntry } from '../../src/features/market/common/OrbitApp.jsx'
import MarketLoginAsk, { askMarketLogin } from '../../src/features/market/terms/MarketLoginAsk.jsx'
import InquiriesPage from '../../src/features/market/inquiry/InquiriesPage.jsx'
import AdminNoticeDialog from '../../src/features/market/notice/AdminNoticeDialog.jsx'
import MyReportsPage from '../../src/features/market/report/MyReportsPage.jsx'
import ReportDialog from '../../src/features/market/report/ReportDialog.jsx'
import MarketTermsGate from '../../src/features/market/terms/MarketTermsGate.jsx'
import MarketTermsPage from '../../src/features/market/terms/MarketTermsPage.jsx'
import MarketTour, { startMarketTour } from '../../src/features/market/common/MarketTour.jsx'

const ADMIN_PAGES = {
  '': AdminHomePage,
  '/members': AdminMembersPage,
  '/services': AdminServicesPage,
  '/requests': AdminRequestsPage,
  '/contracts': AdminContractsPage,
  '/inquiries': AdminInquiriesPage,
  '/reports': AdminReportsPage,
  '/reviews': AdminReviewsPage,
  '/fees': AdminFeesPage,
  '/actions': AdminActionsPage,
}

/**
 * 마켓 웹 페이지: 위 막대(로고 · 마켓/나의 스튜디오 · 로그인) + Orbit 에서 쓰던 마켓 화면 그대로.
 * 주소는 Orbit 때와 같아요 (/market · /studio · /messages · /contracts). 로그인은 Orbit 과 같이 써요.
 */
export default function MarketApp() {
  const { pathname } = useLocation()
  // 약관 보기만 빼고, 로그인한 사람은 마켓 약관에 동의해야 들어와요
  const Gate = pathname === '/market/terms' ? Fragment : MarketTermsGate
  useScrollPlace()
  // 다른 화면을 먼저 봤으면 마켓 안을 돌아다니는 중이라, 서비스 찾기를 눌러도 "어떻게 시작할까요?" 로 보내지 않아요 (PurposeGate)
  useEffect(() => { if (!['/market', '/market/start', '/market/terms'].includes(pathname)) startWandering() }, [pathname])

  return (
    <div className="mw">
      <Gate {...(Gate === MarketTermsGate && { onOrbit: askOrbitApp })}>
      <MarketTopbar />
      <Routes>
        <Route path="/market" element={<PurposeGate><MarketPage /></PurposeGate>} />
        <Route path="/market/terms" element={<MarketTermsPage />} />
        {['/market/inquiries', '/studio/inquiries'].map((p) => <Route key={p} path={p} element={<RequireLogin><InquiriesPage key={p} /></RequireLogin>} />)}
        <Route path="/market/reports" element={<RequireLogin><MyReportsPage /></RequireLogin>} />
        <Route path="/market/start" element={<MarketStartPage />} />
        <Route path="/market/experts" element={<ExpertsPage />} />
        <Route path="/market/favorites" element={<RequireLogin><FavoritesPage /></RequireLogin>} />
        <Route path="/market/notifications" element={<RequireLogin><MarketNotificationSettingsPage /></RequireLogin>} />
        <Route path="/market/teams/:id" element={<TeamProfilePage />} />
        <Route path="/market/cases/:contractId" element={<CasePage />} />
        <Route path="/market/services/:id" element={<ServiceDetailPage />} />
        <Route path="/market/sell" element={<SellPage />} />
        <Route path="/market/profile" element={<MyProfilePage />} />
        <Route path="/market/me" element={<RequireLogin><ClientProfilePage /></RequireLogin>} />
        <Route path="/market/portfolio" element={<RequireLogin><PortfolioPage /></RequireLogin>} />
        <Route path="/market/products" element={<RequireLogin><ProductsPage /></RequireLogin>} />
        <Route path="/market/requests" element={<RequestListPage />} />
        <Route path="/market/requests/new" element={<RequestFormPage />} />
        <Route path="/market/requests/mine" element={<OldMyRequests />} />
        <Route path="/market/requests/:requestId" element={<RequireLogin><RequestDetailPage /></RequireLogin>} />
        <Route path="/market/requests/:requestId/edit" element={<RequireLogin><RequestFormPage /></RequireLogin>} />
        <Route path="/market/requests/:requestId/applications" element={<RequireLogin><ApplicationsPage /></RequireLogin>} />
        <Route path="/market/devlogs" element={<OldDevlogs />} />
        <Route path="/messages" element={<RequireLogin><MessagesPage /></RequireLogin>} />
        <Route path="/studio" element={<RequireLogin><StudioPage /></RequireLogin>} />
        {/* 관리자 페이지: 서버 설정의 관리자 이메일만. 화면마다 key 를 달아 앞 화면의 목록이 남지 않게 해요 */}
        {Object.entries(ADMIN_PAGES).map(([p, Page]) => (
          <Route key={p} path={`/market/admin${p}`} element={<RequireLogin><RequireAdmin><Page key={p} /></RequireAdmin></RequireLogin>} />
        ))}
        <Route path="/studio/requests" element={<OldStudioRequests />} />
        <Route path="/studio/earnings" element={<RequireLogin><EarningsPage /></RequireLogin>} />
        <Route path="/contracts" element={<RequireLogin><ContractListPage /></RequireLogin>} />
        <Route path="/contracts/:id" element={<RequireLogin><ContractPage /></RequireLogin>} />
        <Route path="/market/pay/:orderId" element={<RequireLogin><PaymentPage /></RequireLogin>} />
        {/* 12/21 에 잠깐 쓰던 주소(즐겨찾기) → 지금 주소 */}
        {['/market/work/*', '/market/workers/*', '/market/projects/*', '/market/messages'].map((p) => <Route key={p} path={p} element={<OldSplitPath />} />)}
        <Route path="*" element={<OutsideOrNotFound />} />
      </Routes>
      {/* ⋯ 버튼 메뉴. 우클릭은 일반 웹 페이지처럼 브라우저 메뉴가 떠요 */}
      <AppContextMenu native />
      {/* 처음 온 사람에게 "처음이신가요?" 를 묻고 메뉴를 하나씩 짚어 주는 튜토리얼 */}
      <MarketTour />
      {/* 관리자가 내 게시물을 멈추거나 지웠으면 사진과 이유를 보여 줘요 */}
      <AdminNoticeDialog />
      </Gate>
      {/* 로그인 버튼을 누르면 "오르빗 계정이 있으십니까?" */}
      <MarketLoginAsk />
      <ReportDialog />
      {/* Orbit 으로 가는 버튼을 누르면 앱을 바로 열어요 */}
      <OrbitAppAsk />
    </div>
  )
}

/**
 * 위 막대: 로고 · 마켓 / 나의 스튜디오 · 로그인. 마켓은 늘 라이트 모드예요 (main.jsx 의 lockLight).
 * 나의 스튜디오는 일 받는 사람(개인·크루 프로필이 있는 사람)에게만 보여요. 맡기기만 하는 사람에게는
 * "일 받기 시작하기" 가 대신 보여요 (12/14 혼합안).
 */
function MarketTopbar() {
  const user = useLoginUser()
  const { pathname, search } = useLocation()
  const here = pathname + search
  const purpose = useMarketPurpose()
  // 일할래요 화면에서만: 오르빗 데스크톱 앱 열기 (왼쪽 메뉴 아래 버튼, 좁은 화면에서는 내 계정 메뉴). 이미 앱 안이면 Orbit 창으로 돌아가요
  const appEntry = useOrbitAppEntry() && pathname !== '/market/start' && !isAdminPath(pathname)
  const account = user && {
    user,
    purpose: pathname !== '/market/start' ? purpose : null,
    onTour: pathname !== '/market/start' && !isAdminPath(pathname) ? startMarketTour : null,
    onApp: appEntry ? askOrbitApp : null,
  }
  // 관리자에게만: 관리자 페이지로. 시작 화면에는 같은 선택지가 있고, 관리자 페이지 안에서는 필요 없어서 빼요
  const adminEntry = useMarketAdmin().admin && pathname !== '/market/start' && !isAdminPath(pathname)

  return (
    <header className="mw-top">
     <div className="mw-top-in">
      {/* 마켓 첫 화면으로 가는 건 "orbit마켓" 로고 하나예요 (따로 '마켓' 탭을 두지 않아요) */}
      <Link to="/market" className="mw-brand" aria-label="orbit 마켓 첫 화면">
        <OrbitLogo height={22} suffix="마켓" />
      </Link>
      {/* 의뢰인 ↔ 전문가 전환 (넓은 화면에서는 왼쪽 메뉴 맨 위) */}
      <MarketSwitch />
      {/* 같이 쓰는 찾기 메뉴 (로고 옆 탭) */}
      <MarketTabs />
      {/* 메뉴: 로고 옆 한 줄 (의뢰인 / 전문가 메뉴, layout.jsx 의 MarketNav) */}
      <MarketNav />
      {/* 화면이 끼워 넣는 도구 자리 (예: 메시지 화면의 대화방 색 고르기). Orbit 위 막대와 같은 id 예요 */}
      <div className="mw-slot" id="ws-topbar-slot" />
      <div className="mw-right">
        {/* 아래쪽 "일 맡기기" 버튼은 12/21 에 뺐어요. 메뉴의 "의뢰 등록하기" 로 가요 */}
        {/* 관리자에게만: 좁은 화면에서는 여기 아이콘으로, 넓은 화면에서는 왼쪽 메뉴 맨 아래 내 계정 위의 버튼으로 (mw-foot) */}
        {adminEntry && (
          <Link to="/market/admin" className="mw-admin" aria-label="관리자 페이지 이동" title="관리자 페이지 이동">
            <Icon name="settings" size={16} /><span>관리자 페이지 이동</span>
          </Link>
        )}
        {/* 알림 종: 마켓 알림만 보여요 (외주 진행 · 견적 · 새 의뢰). Orbit 알림은 Orbit 의 종에서 */}
        {user && <NotificationBell key={user.id} userId={user.id} area="MARKET" />}
        {user ? (
          <AccountMenu {...account} />
        ) : (
          <>
            <button type="button" className="btn btn-primary btn-sm" onClick={() => askMarketLogin(here)}>로그인 / 회원가입</button>
          </>
        )}
      </div>
      {/* 넓은 화면에서는 내 계정이 왼쪽 메뉴 맨 아래에만 있어요 (오른쪽 위 것은 desktop.css 에서 숨겨요). 알림 종은 두 개면 새 알림 안내가 두 번 떠서 위에만 둬요 */}
      {account && (
        <div className="mw-foot">
          {adminEntry && (
            <Link to="/market/admin" className="mw-admin" aria-label="관리자 페이지 이동" title="관리자 페이지 이동">
              <Icon name="settings" size={16} /><span>관리자 페이지 이동</span>
            </Link>
          )}
          {appEntry && (
            <button type="button" className="mw-orbit" onClick={askOrbitApp}><Icon name="screen" size={16} />오르빗으로 일하기</button>
          )}
          <AccountMenu {...account} />
        </div>
      )}
     </div>
    </header>
  )
}

/**
 * 내 계정 메뉴: 아바타를 누르면 열려요. 자주 안 쓰는 것(둘러보기 · 약관 · 로그아웃)을 여기로 모아서
 * 위 막대에는 메뉴 · 전환 · 일 맡기기만 남겨요.
 */
function AccountMenu({ user, purpose, onTour, onApp }) {
  const [open, setOpen] = useState(false)
  const box = useRef(null)
  const studio = useStudioMode()
  const { pathname } = useLocation()
  useEffect(() => setOpen(false), [pathname])
  useEffect(() => {
    if (!open) return undefined
    const away = (e) => { if (!box.current?.contains(e.target)) setOpen(false) }
    const esc = (e) => { if (e.key === 'Escape') setOpen(false) }
    document.addEventListener('pointerdown', away)
    document.addEventListener('keydown', esc)
    return () => { document.removeEventListener('pointerdown', away); document.removeEventListener('keydown', esc) }
  }, [open])
  const run = (fn) => () => { setOpen(false); fn() }

  return (
    <div className="mw-acct" ref={box}>
      <button type="button" className="mw-acct-btn" aria-haspopup="menu" aria-expanded={open} onClick={() => setOpen((v) => !v)} title="내 계정">
        <Avatar user={user} size="sm" />
        <span className="mw-user-name">{user.name}</span>
        <Icon name="chevronDown" size={14} />
      </button>
      {open && (
        <div className="mw-acct-pop" role="menu">
          <div className="mw-acct-head">
            <b>{user.name}</b>
            {purpose && !isAdminPath(pathname) && <span>지금은 <em>{studio ? '전문가' : '의뢰인'}</em> 화면으로 보고 있어요</span>}
          </div>
          {onTour && <button type="button" role="menuitem" onClick={run(onTour)}><Icon name="play" size={16} />튜토리얼 다시 보기</button>}
          {onApp && <button type="button" className="mw-acct-app" role="menuitem" onClick={run(onApp)}><Icon name="screen" size={16} />오르빗으로 일하기</button>}
          <Link to="/market/notifications" role="menuitem" onClick={() => setOpen(false)}><Icon name="bell" size={16} />마켓 알림 설정</Link>
          <Link to="/market/reports" role="menuitem" onClick={() => setOpen(false)}><Icon name="flag" size={16} />내 신고 내역</Link>
          <Link to="/market/terms" role="menuitem" onClick={() => setOpen(false)}><Icon name="file" size={16} />마켓 약관</Link>
          <hr />
          <button type="button" role="menuitem" onClick={run(askLogout)}><Icon name="logout" size={16} />로그아웃</button>
        </div>
      )}
    </div>
  )
}

/**
 * 로그인해야 볼 수 있는 화면. 로그인 화면은 Orbit 쪽에 있어서 주소를 통째로 옮겨요(navigate 로는 못 가요).
 * 로그인하면 Orbit 이 ?redirect= 로 이 마켓 주소에 돌아와요 (paths.js 의 isOutsideApp).
 */
function RequireLogin({ children }) {
  const user = useLoginUser()
  const { pathname, search } = useLocation()
  const to = `/login?${wasExpired() ? 'expired=1&' : ''}redirect=${encodeURIComponent(pathname + search)}`
  useEffect(() => {
    if (!user) window.location.replace(to)
  }, [user, to])
  return user ? children : null
}

/**
 * 마켓에 들어가기 전에 "무엇을 하러 오셨나요?" (12/14 정기회의). 마켓 첫 화면으로 막 들어왔고 아직 안 골랐으면
 * /market/start 로 보내요 (from: 고른 뒤 이어서 갈 원래 주소). 한번 들어온 뒤에는 어느 메뉴를 눌러도 보내지 않아요.
 */
const WANDER = 'orbit.market.wandering' // 이번 창에서 기억해서 새로고침해도 그대로예요
let wandering = false
try { wandering = sessionStorage.getItem(WANDER) === '1' } catch { /* 저장이 막힌 브라우저 */ }
function startWandering() {
  wandering = true
  try { sessionStorage.setItem(WANDER, '1') } catch { /* 저장이 막힌 브라우저 */ }
}
function PurposeGate({ children }) {
  const purpose = useMarketPurpose()
  const { pathname, search } = useLocation()
  return purpose || wandering ? children : <Navigate to="/market/start" replace state={{ from: pathname + search }} />
}

/** 관리자 페이지: 관리자가 아니면 없는 화면처럼 보여요 (서버도 요청마다 403 으로 막아요) */
function RequireAdmin({ children }) {
  const { ready, admin } = useMarketAdmin()
  if (!ready) return null
  return admin ? children : <NotFound />
}

/** 없앤 작업자 "일감 찾기"(/studio/requests) 의 옛 주소: 검색·거르기를 그대로 들고 마켓의 개별 의뢰로 보내요 */
function OldStudioRequests() {
  return <Navigate to={`/market/requests${useLocation().search}`} replace />
}

/** 없앤 "내 의뢰 · 내 지원 내역" 의 옛 주소(예전 알림·즐겨찾기): 지원한 의뢰는 의뢰함 탭으로, 올린 의뢰는 내가 올린 일 목록으로 */
function OldMyRequests() {
  const applied = new URLSearchParams(useLocation().search).get('tab') === 'applications'
  return <Navigate to={applied ? '/studio?from=applied' : '/contracts?tab=REQUESTS'} replace />
}

/** 예전 "작업 소식" 화면: 지금은 맡긴 일의 단계 안에 있어요 (이미 보낸 알림이 이 주소로 와요) */
function OldDevlogs() {
  const id = Number(new URLSearchParams(useLocation().search).get('c'))
  return <Navigate to={id ? `/contracts/${id}?tab=log` : '/contracts?tab=CLIENT'} replace />
}

/** 의뢰인·작업자로 나눴던 주소(/market/work/… · /market/projects …)를 지금 주소로. ?물음표 값은 그대로 가져가요 */
function OldSplitPath() {
  const { pathname, search } = useLocation()
  const work = pathname.startsWith('/market/work/') || pathname === '/market/work'
  const [area = '', id = ''] = pathname.replace(/^\/market\/(work(\/|$))?/, '').split('/')
  const q = new URLSearchParams(search)
  let to = work ? '/studio' : '/market'
  if (area === 'requests') to = `/market/requests${id && `/${id}`}`
  else if (area === 'workers' && id) to = `/market/teams/${id}`
  else if (area === 'messages') to = '/messages'
  else if (area === 'applications') q.set('from', 'applied')
  else if (area === 'projects' && id) to = id === 'logs' ? '/market/devlogs' : `/contracts/${id}`
  else if (area === 'projects') { to = '/contracts'; q.set('tab', work ? 'WORKER' : 'CLIENT') }
  else if (area === 'studio') {
    to = { services: q.has('edit') || q.has('new') ? '/market/sell' : '/market/products', profile: '/market/profile', earnings: '/studio/earnings' }[id] ?? '/market/portfolio'
  }
  return <Navigate to={`${to}${q.size ? `?${q}` : ''}`} replace />
}

/**
 * 마켓 밖 주소(/login, /teams/… 등 Orbit 화면)는 주소를 통째로 옮겨서 Orbit 이 그리게 해요.
 * 마켓 주소인데 없는 화면이면 "찾을 수 없어요".
 */
function OutsideOrNotFound() {
  const { pathname, search, hash } = useLocation()
  const outside = !isMarketPath(pathname)
  useEffect(() => {
    if (outside) window.location.replace(pathname + search + hash)
  }, [outside, pathname, search, hash])
  return outside ? null : <NotFound />
}

function NotFound() {
  return (
    <main className="page">
      <section className="sheet empty-state">
        <h2>요청한 화면을 찾을 수 없어요</h2>
        <p className="muted">주소가 바뀌었거나 없는 페이지예요.</p>
        <Link className="btn btn-primary" to="/market">마켓 첫 화면으로</Link>
      </section>
    </main>
  )
}

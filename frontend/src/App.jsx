import { Link, Navigate, Route, Routes, useLocation, useParams } from 'react-router-dom'
import { useLoginUser } from './auth.js'
import AppShell from './components/AppShell.jsx'
import { DesktopStandaloneChrome } from './components/DesktopChrome.jsx'
import RequireLogin from './components/RequireLogin.jsx'
import useScrollPlace from './components/useScrollPlace.js'
import LoginPage from './pages/auth/LoginPage.jsx'
import SignupPage from './pages/auth/SignupPage.jsx'
import OAuthCallbackPage from './pages/auth/OAuthCallbackPage.jsx'
import AppLoginPage from './pages/auth/AppLoginPage.jsx'
import KakaoChoicePage from './pages/auth/KakaoChoicePage.jsx'
import PasswordResetPage from './pages/auth/PasswordResetPage.jsx'
import HomePage from './pages/home/HomePage.jsx'
import AppOnlyPage from './pages/home/AppOnlyPage.jsx'
import JoinPage from './pages/join/JoinPage.jsx'
import JoinQrPage from './pages/join/JoinQrPage.jsx'
import LegacyInvitePage from './pages/join/LegacyInvitePage.jsx'
import MyInfoPage from './pages/user/MyInfoPage.jsx'
import TaskBoardPage from './pages/task/TaskBoardPage.jsx'
import ContributionPage from './pages/contribution/ContributionPage.jsx'
import DashboardPage from './pages/dashboard/DashboardPage.jsx'
import TeamSettingsPage from './pages/team/TeamSettingsPage.jsx'
import MyTeamsPage from './pages/team/MyTeamsPage.jsx'
import TeamCreatePage from './pages/team/TeamCreatePage.jsx'
import TeamWorkspacePage from './pages/workspace/TeamWorkspacePage.jsx'
import NotificationSettingsPage from './pages/notification/NotificationSettingsPage.jsx'
import WeeklyReportPage from './pages/report/WeeklyReportPage.jsx'
import TripPage from './pages/trip/TripPage.jsx'
import TimerWatcher from './pages/overview/TimerWatcher.jsx'
// 공개 소개·다운로드 페이지 (/about, /download …)
import { MARKETING_ROUTES, MarketingRoute, isMarketingPath } from './pages/marketing/routes.jsx'
// 마켓·나의 스튜디오는 따로 떨어진 웹 페이지예요 (market/index.html). Orbit 에서는 새 창으로 열어요
import MarketMovedPage from './pages/market/MarketMovedPage.jsx'
import { APP_HOME } from './paths.js'
import { WEB_ONLY, blocksOrbit, isOpenOnWeb, isOpenedForDrafts } from './lib/webGate.js'

export default function App() {
  const user = useLoginUser()
  const { pathname } = useLocation()
  useScrollPlace()

  // 윈도우 브라우저에서는 Orbit 화면을 앱에서 열게 안내해요. AppShell·TimerWatcher 는 어떤 주소에서도 안 그려요
  // (이 브라우저에 저장 못 한 글이 있을 때만 빼고. 앱에서는 그 글을 못 꺼내요)
  const openPath = isMarketingPath(pathname) || isOpenOnWeb(pathname)
  // 웹에서 여는 주소에서는 새로 판정하지 않아요 (로그인 전에 남의 글만 보고 탭이 열리지 않게)
  const blocked = openPath ? WEB_ONLY && !isOpenedForDrafts() : blocksOrbit(user?.id)
  if (blocked && !openPath) return <AppOnlyPage />

  // 인증·초대·비로그인 홈은 집중된 단독 화면으로 보여 줘요
  const standalone =
    pathname === '/login' ||
    pathname === '/login/oauth' ||
    pathname === '/login/kakao' ||
    pathname === '/login/app' ||
    pathname === '/signup' ||
    pathname === '/password-reset' ||
    pathname.startsWith('/join/') ||
    pathname.startsWith('/invite/') ||
    isMarketingPath(pathname) ||
    (!user && pathname === APP_HOME)

  const routes = (
    <Routes>
      {/* / 는 소개 사이트(MARKETING_ROUTES), 앱 첫 화면은 /app */}
      <Route path="/app" element={<HomePage />} />
      {MARKETING_ROUTES.map(([path, page]) => (
        <Route key={path} path={path} element={<MarketingRoute page={page} />} />
      ))}
      <Route path="/login" element={<LoginPage />} />
      <Route path="/login/oauth" element={<OAuthCallbackPage />} />
      <Route path="/login/kakao" element={<KakaoChoicePage />} />
      {/* 웹에서 연 데스크톱 앱이 로그인을 이어받는 곳 */}
      <Route path="/login/app" element={<AppLoginPage />} />
      <Route path="/signup" element={<SignupPage />} />
      <Route path="/password-reset" element={<PasswordResetPage />} />
      {/* 팀 가입 QR. 팀 주소는 3글자부터라 qr 과 겹치지 않아요 */}
      <Route path="/join/qr" element={<JoinQrPage />} />
      <Route path="/join/:slug" element={<JoinPage />} />
      <Route path="/invite/:code" element={<LegacyInvitePage />} />
      <Route path="/me" element={<MyInfoPage />} />
      <Route path="/teams/:teamId/settings" element={<TeamSettingsPage />} />
      <Route path="/teams/:teamId/board" element={<TaskBoardPage />} />
      <Route path="/teams/:teamId/dashboard" element={<DashboardPage />} />
      <Route path="/teams/:teamId/reports" element={<WeeklyReportPage />} />
      {/* 예전 [외주] 팀 공간의 진행 상황 탭: 보드 맨 위 띠로 옮겼어요 */}
      <Route path="/teams/:teamId/devlog" element={<Navigate to="../board" relative="path" replace />} />
      <Route path="/teams/:teamId/contribution" element={<ContributionPage />} />
      <Route path="/teams/:teamId/chat" element={<TeamWorkspacePage tab="chat" />} />
      <Route path="/teams/:teamId/cloud" element={<TeamWorkspacePage tab="cloud" />} />
      {/* 문서: 개인 공간에만 있어요. 일반 팀이면 클라우드로 보내요 */}
      <Route path="/teams/:teamId/docs" element={<TeamWorkspacePage tab="docs" />} />
      <Route path="/teams/:teamId/docs/:fileId" element={<TeamWorkspacePage tab="docs" />} />
      <Route path="/teams/:teamId/meeting" element={<TeamWorkspacePage tab="meeting" />} />
      <Route path="/teams/:teamId/code" element={<TeamWorkspacePage tab="code" />} />
      <Route path="/teams/:teamId/calendar" element={<TeamWorkspacePage tab="calendar" />} />
      {/* 여행 템플릿 (여행 팀에서만 메뉴가 보여요) */}
      {/* 다른 팀 화면은 로그인 카드를 따로 보여 주지만 여행 화면은 없어서, 로그인으로 먼저 보내요 */}
      <Route path="/teams/:teamId/:tripMenu" element={<RequireLogin><TripPage /></RequireLogin>} />
      <Route path="/teams" element={<MyTeamsPage />} />
      {/* 예전 맡긴 외주 화면: 의뢰인은 마켓에서만 봐요 */}
      <Route path="/projects" element={<Navigate to="/teams" replace />} />
      <Route path="/projects/:contractId" element={<OldProject />} />
      <Route path="/teams/new" element={<TeamCreatePage />} />
      <Route path="/notifications/settings" element={<NotificationSettingsPage />} />
      {/* 마켓 주소: 새로 고치면 마켓 웹 페이지가 뜨고, Orbit 안에서 이 주소로 옮겨 오면 새 창으로 열어 줘요 */}
      <Route path="/market/*" element={<MarketMovedPage />} />
      <Route path="/studio/*" element={<MarketMovedPage />} />
      <Route path="/messages" element={<MarketMovedPage />} />
      <Route path="/contracts/*" element={<MarketMovedPage />} />
      {/* 예전 테스트 주소는 새 화면으로 보내요 */}
      <Route path="/test/templates" element={<Navigate to="/teams/new" replace />} />
      <Route path="/test/teams" element={<Navigate to="/teams/new" replace />} />
      <Route path="*" element={<NotFound />} />
    </Routes>
  )

  if (standalone || !user || blocked) {
    return (
      <>
        <DesktopStandaloneChrome />
        {routes}
      </>
    )
  }

  // TimerWatcher: 대시보드 타이머·알림이 다른 화면에 있을 때 끝나도 알려 줘요
  return (
    <>
      {/* 로그아웃 없이 다른 계정으로 바뀌면 화면을 통째로 새로 열어요 (앞 계정의 회의·마이크가 이어지지 않게) */}
      <AppShell key={user.id}>{routes}</AppShell>
      <TimerWatcher />
    </>
  )
}

function OldProject() {
  return <Navigate to={`/contracts/${useParams().contractId}`} replace />
}

function NotFound() {
  return (
    <main className="page">
      <section className="sheet empty-state">
        <h2>요청한 화면을 찾을 수 없어요</h2>
        <p className="muted">주소가 바뀌었거나 없는 페이지예요.</p>
        <Link className="btn btn-primary" to={APP_HOME}>홈으로 돌아가기</Link>
      </section>
    </main>
  )
}

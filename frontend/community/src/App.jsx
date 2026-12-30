import { Component, lazy, Suspense, useEffect } from 'react'
import { Navigate, Route, Routes, useLocation, useNavigationType, useParams } from 'react-router-dom'
import { USE_FIXTURES } from './client.js'
import Header from './components/Header.jsx'
import { CardsSkeleton, DetailSkeleton, PageSkeleton } from './components/Skeleton.jsx'
import { useBackScroll } from './lib/back.js'
import RequireLogin from './lib/RequireLogin.jsx'
// 나중에 받는 화면들의 CSS 는 여기서 먼저 불러요. 화면 파일과 함께 늦게 붙으면 motion.css 보다 뒤에 와서
// 움직임 규칙을 덮어요. 순서는 예전에 화면을 바로 불러오던 때와 같아요
import './pages/contest/contest.css'
import './pages/admin/admin.css'
import './components/OrbitCover.css'
import './pages/list/list.css'
import './pages/detail/detail.css'
import './pages/edit/edit.css'
import './pages/profile/profile.css'
import './pages/help/help.css'
import ListPage from './pages/list/ListPage.jsx'
import NotFoundPage from './pages/NotFoundPage.jsx'

// 첫 화면(목록)만 바로 싣고, 나머지 화면은 들어갈 때 받아요. 첫 화면이 빨리 떠요.
const loadDetail = () => import('./pages/detail/DetailPage.jsx')
const DetailPage = lazy(loadDetail)
const EditPage = lazy(() => import('./pages/edit/EditPage.jsx'))
const AdminPage = lazy(() => import('./pages/admin/AdminPage.jsx'))
const ProfilePage = lazy(() => import('./pages/profile/ProfilePage.jsx'))
const MinePage = lazy(() => import('./pages/mine/MinePage.jsx'))
const SavedPage = lazy(() => import('./pages/saved/SavedPage.jsx'))
const FollowingPage = lazy(() => import('./pages/following/FollowingPage.jsx'))
const ContestListPage = lazy(() => import('./pages/contest/ContestListPage.jsx'))
const ContestPage = lazy(() => import('./pages/contest/ContestPage.jsx'))
const HelpPage = lazy(() => import('./pages/help/HelpPage.jsx'))

/** 화면 파일을 받는 동안 보여 줄 뼈대. 끝내 못 받으면 안내와 새로고침 버튼 */
const wait = (page, skeleton = <PageSkeleton />) => (
  <PageLoadError><Suspense fallback={skeleton}>{page}</Suspense></PageLoadError>
)

class PageLoadError extends Component {
  state = { failed: false }
  static getDerivedStateFromError() {
    return { failed: true }
  }
  render() {
    if (!this.state.failed) return this.props.children
    return (
      <div className="cm-state" role="alert">
        <p>화면을 불러오지 못했어요. 인터넷 연결을 확인하고 새로고침해 주세요.</p>
        <button type="button" className="btn btn-surface" onClick={() => window.location.reload()}>새로고침</button>
      </div>
    )
  }
}

function LegacyContestRedirect() {
  const { id } = useParams()
  return <Navigate to={`/contests/${id}`} replace />
}

// 예전 주소 /r/:id(/edit) → 새 주소 /blueprint/:id(/edit) (이미 공유된 링크용)
function LegacyRecipeRedirect({ edit = false }) {
  const { id } = useParams()
  const { search, hash } = useLocation()
  return <Navigate to={`/blueprint/${id}` + (edit ? '/edit' : '') + search + hash} replace />
}

export default function App() {
  // 첫 화면이 뜬 뒤 한가할 때 상세 화면을 미리 받아 둬요 (목록에서 카드를 누르면 바로 열리게)
  useEffect(() => {
    const idle = window.requestIdleCallback ?? ((fn) => setTimeout(fn, 1500))
    const cancel = window.cancelIdleCallback ?? clearTimeout
    const handle = idle(() => loadDetail().catch(() => {}))
    return () => cancel(handle)
  }, [])

  // 새 화면으로 가면 맨 위에서 시작해요. 뒤로 · 앞으로 가기(POP)는 useBackScroll 이 전 위치로 돌려 두고,
  // #주소(화면 안 위치)로 가는 경우도 그대로 둬요. 알림을 눌러 온 것은 자료가 온 뒤에 내려가서, 먼저 맨 위로 가요
  const { pathname, hash, state } = useLocation()
  const navType = useNavigationType()
  useBackScroll()
  useEffect(() => {
    if (navType !== 'POP' && (!hash || state?.notice)) window.scrollTo(0, 0)
  }, [pathname])

  return (
    <div className="cm-app">
      <Header />
      <main className="cm-main">
        <Routes>
          <Route path="/" element={<ListPage />} />
          <Route path="/help" element={wait(<HelpPage />)} />
          <Route path="/blueprint/:id" element={wait(<DetailPage />, <DetailSkeleton />)} />
          <Route path="/new" element={<RequireLogin>{wait(<EditPage />)}</RequireLogin>} />
          <Route path="/blueprint/:id/edit" element={<RequireLogin>{wait(<EditPage />)}</RequireLogin>} />
          <Route path="/r/:id" element={<LegacyRecipeRedirect />} />
          <Route path="/r/:id/edit" element={<LegacyRecipeRedirect edit />} />
          <Route path="/admin" element={<RequireLogin>{wait(<AdminPage />)}</RequireLogin>} />
          <Route path="/user/:handle" element={wait(<ProfilePage />)} />
          <Route path="/mine" element={<RequireLogin>{wait(<MinePage />, <CardsSkeleton />)}</RequireLogin>} />
          <Route path="/saved" element={<RequireLogin>{wait(<SavedPage />, <CardsSkeleton />)}</RequireLogin>} />
          <Route path="/following" element={<RequireLogin>{wait(<FollowingPage />, <CardsSkeleton />)}</RequireLogin>} />
          <Route path="/contests" element={wait(<ContestListPage />)} />
          <Route path="/contests/:id" element={wait(<ContestPage />)} />
          <Route path="/contests/:id/worldcup" element={<LegacyContestRedirect />} />
          <Route path="*" element={<NotFoundPage />} />
        </Routes>
      </main>
      {USE_FIXTURES && <footer className="cm-fixture-note">예시 자료예요</footer>}
    </div>
  )
}

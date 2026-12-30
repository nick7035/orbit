import { lazy, Suspense, useEffect, useRef } from 'react'
import { useLocation, useNavigate } from 'react-router-dom'
import { refreshPush } from './me/Push.jsx'
import ErrorBoundary from './shell/Broken.jsx'
import { pushPath } from './lib/rules.js'
import Open from './shell/Open.jsx'
import { getLoginUser, logout, useLoginUser, wasExpired } from '../../src/auth.js'
import { confirmLogout } from '../../src/components/askLogout.js'
import { touchPhone } from '../../src/phonePass.js'
import MobileProvider from './shell/MobileProvider.jsx'
import Home from './home/Home.jsx'
import ChatList from './chat/ChatList.jsx'
import Me from './me/Me.jsx'

const Files = lazy(() => import('./files/Files.jsx'))
const Viewer = lazy(() => import('./files/Viewer.jsx'))
const Scan = lazy(() => import('./qr/Scan.jsx'))
const NewTeam = lazy(() => import('./team/NewTeam.jsx'))
const Room = lazy(() => import('./chat/Room.jsx'))
const Conversation = lazy(() => import('./dm/Conversation.jsx'))
const Notifications = lazy(() => import('./me/Notifications.jsx'))
const Password = lazy(() => import('./me/Password.jsx'))
const Alerts = lazy(() => import('./alerts/Alerts.jsx'))
const TaskPage = lazy(() => import('./task/TaskPage.jsx'))
const NoticePage = lazy(() => import('./notice/NoticePage.jsx'))

export default function MobileApp() {
  const user = useLoginUser()
  const { pathname, search, hash } = useLocation()
  const leaving = useRef(false)
  const navigate = useNavigate()
  useEffect(() => {
    if (!user || !navigator.serviceWorker) return
    refreshPush(user)
    let permission
    let disposed = false
    let lastPermission = window.Notification?.permission
    function changed() {
      if (!window.Notification) return
      if (Notification.permission !== lastPermission) {
        lastPermission = Notification.permission
        window.dispatchEvent(new Event('orbit:push'))
      }
      if (lastPermission !== 'granted') refreshPush(user)
    }
    function returned() {
      if (!document.hidden) changed()
    }
    navigator.permissions?.query({ name: 'notifications' }).then(status => {
      if (disposed) return
      permission = status
      permission.addEventListener('change', changed)
      if (window.Notification?.permission !== lastPermission) changed()
    }).catch(() => {})
    document.addEventListener('visibilitychange', returned)
    function receive({ data }) {
      const path = data?.type === 'orbit-push' && pushPath(data)
      if (path) navigate(path)
    }
    const online = () => refreshPush(user)
    window.addEventListener('online', online)
    navigator.serviceWorker.addEventListener('message', receive)
    return () => {
      disposed = true
      permission?.removeEventListener('change', changed)
      document.removeEventListener('visibilitychange', returned)
      window.removeEventListener('online', online)
      navigator.serviceWorker.removeEventListener('message', receive)
    }
  }, [user?.id, user?.token, navigate])
  useEffect(() => {
    if (!user) return
    // 앱은 며칠씩 안 꺼질 수 있어서, 열 때 말고도 돌아올 때와 인터넷이 돌아올 때 알려요.
    function opened() {
      if (!document.hidden) touchPhone(user.id).catch(() => {}) // 실패하면 다음에 다시 해요.
    }
    opened()
    document.addEventListener('visibilitychange', opened)
    window.addEventListener('online', opened)
    return () => {
      document.removeEventListener('visibilitychange', opened)
      window.removeEventListener('online', opened)
    }
  }, [user?.id, user?.token])
  useEffect(() => {
    // 401은 api.js가 logout() 직후 페이지를 떠나요. 그 이동의 expired=1을 덮지 않아요.
    const mark = () => { if (!getLoginUser()) leaving.current = true }
    const reset = () => { leaving.current = false }
    window.addEventListener('beforeunload', mark)
    window.addEventListener('pageshow', reset)
    return () => {
      window.removeEventListener('beforeunload', mark)
      window.removeEventListener('pageshow', reset)
    }
  }, [])
  useEffect(() => {
    if (user) return
    queueMicrotask(() => {
      if (leaving.current || getLoginUser()) return
      const redirect = encodeURIComponent(pathname + search + hash)
      window.location.replace(`/login?redirect=${redirect}${wasExpired() ? '&expired=1' : ''}`)
    })
  }, [user, pathname, search, hash])

  async function signOut() {
    if (!(await confirmLogout())) return
    leaving.current = true
    logout()
    window.location.replace('/login?redirect=/m')
  }
  if (!user) return null
  if (pathname === '/m/open') return <div className="m-app"><Open search={search} /></div>
  const match = pathname.match(/^\/m\/t\/(\d+)\/(chat|dm|files|tasks|notices)(?:\/(\d+))?$/)
  const [, teamId, kind, id] = match ?? []
  const standalone = ['/m/me', '/m/alerts', '/m/notifications', '/m/password', '/m/scan', '/m/new-team'].includes(pathname)
  const folder = new URLSearchParams(search).get('folder')
  const valid = pathname === '/m' || standalone || (match && (['chat', 'files'].includes(kind) || id))
  return <div className="m-app">
    <MobileProvider key={user.id} user={user} routeTeam={teamId} valid={valid}
      roomId={kind === 'chat' ? Number(id) || null : null} tabs={!id && !(kind === 'files' && folder) && (!standalone || pathname === '/m/me')} profile={standalone} kind={kind}>
      <ErrorBoundary key={pathname}><Suspense fallback={<p>불러오고 있어요…</p>}>
        {pathname === '/m/me' ? <Me signOut={signOut} />
          : pathname === '/m/alerts' ? <Alerts />
          : pathname === '/m/notifications' ? <Notifications />
          : pathname === '/m/password' ? <Password />
          : pathname === '/m/scan' ? <Scan />
          : pathname === '/m/new-team' ? <NewTeam />
          : kind === 'files' ? id ? <Viewer key={id} id={Number(id)} /> : <Files key={folder} folder={folder ? Number(folder) : null} />
          : kind === 'tasks' ? <TaskPage id={Number(id)} />
          : kind === 'notices' ? <NoticePage id={Number(id)} />
          : kind === 'dm' ? <Conversation peerId={Number(id)} />
          : id ? <Room roomId={Number(id)} />
          : kind === 'chat' ? <ChatList /> : <Home />}
      </Suspense></ErrorBoundary>
    </MobileProvider>
  </div>
}

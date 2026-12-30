import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { createBrowserRouter, RouterProvider } from 'react-router-dom'
// 공통 모양(community.css 가 불러오는 index.css)을 먼저 둬야 화면마다 쓴 CSS 가 그 위에 덮여요
import './community.css'
import App from './App.jsx'
// 화면별 CSS 다음에 둬야 움직임 규칙이 덮여요
import './motion.css'
import { startMotion } from '../../src/motion/springs.js'

startMotion()

// 화면은 들어갈 때 파일을 받아요. 창을 열어 둔 사이 새로 배포되면 예전 파일이 없어서 못 받으니,
// 그때는 새로고침해서 새 파일로 열어요 (계속 실패해도 10초에 한 번만)
window.addEventListener('vite:preloadError', (event) => {
  try {
    const last = Number(sessionStorage.getItem('cm-reload-at') ?? 0)
    if (Date.now() - last < 10_000) return
    sessionStorage.setItem('cm-reload-at', String(Date.now()))
  } catch {
    return // 저장이 막힌 브라우저에서는 새로고침을 되풀이하지 않게 그냥 둬요
  }
  event.preventDefault()
  window.location.reload()
})

// 주소는 App 안의 <Routes> 가 나눠요. createBrowserRouter 로 감싼 건 useBlocker 를 쓰려고예요
// (설계도 올리기 · 고치기에서 저장 안 한 글이 있으면 다른 화면으로 가기 전에 물어요)
const router = createBrowserRouter([{ path: '*', element: <App /> }], { basename: '/community' })

createRoot(document.getElementById('root')).render(
  <StrictMode>
    <RouterProvider router={router} />
  </StrictMode>,
)

import { StrictMode } from 'react'
import { createRoot, hydrateRoot } from 'react-dom/client'
import { BrowserRouter } from 'react-router-dom'
import App from './App.jsx'
import AppUpdateAsk from './components/AppUpdateAsk.jsx'
import TooltipLayer from './components/Tooltip.jsx'
import './index.css'
import './motion/motion.css'
import './desktop/board.css'
import './desktop/rooms.css'
import './desktop/account.css'
import { startMotion } from './motion/springs.js'
import { startDatePickerOnClick } from './datePickerOnClick.js'

// 탭·사이드바의 선택 표시를 스프링으로 옮겨요 (화면 코드는 그대로)
startMotion()
// 날짜 칸은 칸 아무 데나 눌러도 달력이 열려요
startDatePickerOnClick()

const tree = (
  <StrictMode>
    <BrowserRouter>
      <App />
    </BrowserRouter>
    {/* 아이콘 버튼·data-tip 에 마우스를 올리면 뜨는 말풍선 (앱 전체에 하나) */}
    <TooltipLayer />
    {/* 데스크톱 앱이 옛 버전일 때만 뜨는 설치 안내 */}
    <AppUpdateAsk />
  </StrictMode>
)

// 소개 사이트(/, /about …)는 빌드할 때 HTML 로 미리 그려 둬요 (scripts/prerender.mjs).
// 그 HTML 이 지금 주소의 것이면 그대로 이어받고(hydrate), 아니면 비우고 새로 그려요.
const root = document.getElementById('root')
const here = window.location.pathname.replace(/\/+$/, '') || '/'
if (root.dataset.ssr && root.dataset.ssr === here) {
  hydrateRoot(root, tree)
} else {
  root.replaceChildren()
  delete root.dataset.ssr
  createRoot(root).render(tree)
}

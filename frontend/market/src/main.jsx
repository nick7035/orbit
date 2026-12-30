import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { BrowserRouter } from 'react-router-dom'
import MarketApp from './MarketApp.jsx'
import TooltipLayer from '../../src/components/Tooltip.jsx'
import '../../src/index.css'
import '../../src/motion/motion.css'
import { startMotion } from '../../src/motion/springs.js'
import { startDatePickerOnClick } from '../../src/datePickerOnClick.js'
import './market-theme.css'
import './market-app.css'
import './desktop.css'
import { lockLight } from '../../src/theme.js'

/**
 * 마켓 웹 페이지 (외주 마켓 · 나의 스튜디오). Orbit 과 따로 떨어진 화면이에요.
 * Orbit 의 "마켓" 버튼을 누르면 새 창으로 열려요 (src/paths.js 의 openMarket).
 * 화면 코드는 Orbit 에서 쓰던 src/features/market 을 그대로 써요.
 */
lockLight()
startMotion()
startDatePickerOnClick()

createRoot(document.getElementById('root')).render(
  <StrictMode>
    <BrowserRouter>
      <MarketApp />
    </BrowserRouter>
    <TooltipLayer />
  </StrictMode>,
)

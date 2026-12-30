import { createRoot } from 'react-dom/client'
import { createBrowserRouter, RouterProvider } from 'react-router-dom'
import '../../src/index.css'
import '../../src/motion/motion.css'
import MobileApp from './MobileApp.jsx'
import { RouteBroken } from './shell/Broken.jsx'
import './mobile.css'

// 꾹 누를 때 크롬의 링크 메뉴와 글자 고르기가 뜨지 않게 해요. 입력칸과 .m-select 의 글은 그대로예요.
document.addEventListener('contextmenu', (event) => {
  const { target } = event
  if (target.closest('input, textarea') || (target.closest('.m-select') && !target.closest('a, img'))) return
  event.preventDefault()
})

const router = createBrowserRouter([{ path: '*', element: <MobileApp />, errorElement: <RouteBroken /> }])
createRoot(document.getElementById('root')).render(<RouterProvider router={router} />)

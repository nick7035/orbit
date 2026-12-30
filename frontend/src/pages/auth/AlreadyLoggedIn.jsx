import { useEffect } from 'react'
import { Navigate } from 'react-router-dom'
import { isOutsideApp } from '../../paths.js'

/** Orbit 화면 밖 주소(/community)로 나가요. <Navigate> 는 Orbit 안에서만 움직여요 */
function LeaveApp({ to }) {
  useEffect(() => {
    window.location.replace(to)
  }, [to])
  return null
}

/** 이미 로그인한 사람이 로그인 · 회원가입 화면을 열면 가려던 곳(기본은 앱)으로 바로 보내요. redirect 는 safeRedirect 를 거친 주소예요 */
export default function AlreadyLoggedIn({ redirect }) {
  return isOutsideApp(redirect) ? <LeaveApp to={redirect} /> : <Navigate to={redirect} replace />
}

import { Navigate, useLocation } from 'react-router-dom'
import { useLoginUser, wasExpired } from '../auth.js'

/**
 * 로그인해야 볼 수 있는 화면을 감싸요. 로그인 안 했으면 로그인 화면으로 보내고,
 * 로그인하면 보던 주소로 돌아와요 (/login?redirect=...).
 *
 *   <Route path="/contracts" element={<RequireLogin><ContractListPage /></RequireLogin>} />
 */
export default function RequireLogin({ children }) {
  const user = useLoginUser()
  const { pathname, search } = useLocation()
  if (!user) {
    // 출입증이 저절로 끝나 나온 경우면 로그인 화면에 "로그인 시간이 지났어요" 를 띄워요
    const expired = wasExpired() ? 'expired=1&' : ''
    return <Navigate to={`/login?${expired}redirect=${encodeURIComponent(pathname + search)}`} replace />
  }
  return children
}

import { useEffect } from 'react'
import { useLoginUser } from '../../../src/auth.js'
import { loginUrl } from './links.js'

/** 로그인해야 볼 수 있는 화면을 감싸요. 로그인 화면은 Orbit 것이라 window.location 으로 가요 */
export default function RequireLogin({ children }) {
  const user = useLoginUser()
  useEffect(() => {
    if (!user) window.location.replace(loginUrl())
  }, [user])
  return user ? children : null
}

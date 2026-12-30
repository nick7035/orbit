import { Link } from 'react-router-dom'
import OrbitLogo from '../../components/OrbitLogo.jsx'
import { BRAND_HOME, isMarketPath } from '../../paths.js'

/** 로그인·가입·비밀번호 찾기의 왼쪽 위 로고. 마켓에서 왔으면(redirect 가 마켓 주소) "orbit마켓" 이고 마켓 첫 화면으로 가요 (점 색은 마켓 화면과 같은 주황) */
export default function AuthBrand({ redirect, home = BRAND_HOME }) {
  if (isMarketPath(redirect)) {
    return (
      <a href="/market" className="ws-brand-link" aria-label="orbit 마켓 첫 화면" style={{ '--brand-dot': '#ff582e' }}>
        <OrbitLogo variant="lockup" height={24} suffix="마켓" />
      </a>
    )
  }
  return (
    <Link to={home} className="ws-brand-link" aria-label="Orbit 홈">
      <OrbitLogo variant="lockup" height={24} />
    </Link>
  )
}

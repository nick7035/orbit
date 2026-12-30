import ThemeToggle from '../../components/ThemeToggle.jsx'
import { isMarketPath } from '../../paths.js'
import AuthBrand from './AuthBrand.jsx'
import './auth-market.css'

const MARKET_FONT = 'https://cdn.jsdelivr.net/gh/orioncactus/pretendard@v1.3.9/dist/web/variable/pretendardvariable-dynamic-subset.min.css'

/**
 * 로그인·가입·비밀번호 찾기의 바깥 틀.
 * 마켓에서 왔으면(redirect 가 마켓 주소) 구조는 그대로 두고 색과 모양만 마켓에 맞춰요 (auth-market.css). 마켓은 늘 라이트라 다크 모드 버튼도 없어요.
 * @param top false 면 위 줄(로고) 없이 카드만 그려요 (소셜 로그인에서 돌아오는 화면)
 */
export default function AuthShell({ redirect, home, top = true, children }) {
  const market = isMarketPath(redirect)
  return (
    <div className={`auth-shell${market ? ' is-market' : ''}`}>
      {market && <link rel="stylesheet" href={MARKET_FONT} />}
      {top && (
        <header className="auth-top">
          <AuthBrand redirect={redirect} home={home} />
          {!market && <ThemeToggle />}
        </header>
      )}
      <main className="auth-main">{children}</main>
    </div>
  )
}

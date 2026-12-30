import { useEffect, useRef, useState } from 'react'
import { Link, useLocation } from 'react-router-dom'
import Icon from '../../components/Icon.jsx'
import { APP_HOME, openMarket } from '../../paths.js'

/**
 * Orbit 안에서 마켓 주소(/market · /studio · /messages · /contracts)로 옮겨 왔을 때.
 * 마켓은 따로 떨어진 웹 페이지라 이 자리에서 그리지 않고 새 창으로 열어요.
 * (주소창에 직접 치거나 새로 고치면 서버가 마켓 웹 페이지를 바로 내려 줘서 이 화면은 안 보여요)
 */
export default function MarketMovedPage() {
  const { pathname, search, hash } = useLocation()
  const target = pathname + search + hash
  const tried = useRef(null)
  const [blocked, setBlocked] = useState(false)

  // 들어오자마자 한 번 열어 봐요. 브라우저가 팝업을 막으면 아래 버튼으로 열어요
  useEffect(() => {
    if (tried.current === target) return
    tried.current = target
    setBlocked(!openMarket(target))
  }, [target])

  return (
    <main className="page">
      <section className="sheet empty-state">
        <h2>마켓은 새 창에서 열려요</h2>
        <p className="muted">
          외주 마켓은 Orbit 과 따로 떨어진 웹 페이지예요.
          {blocked && ' 브라우저가 새 창을 막았어요. 아래 버튼을 눌러 열어 주세요.'}
        </p>
        <div style={{ display: 'flex', gap: 8, justifyContent: 'center' }}>
          <button type="button" className="btn btn-primary" onClick={() => setBlocked(!openMarket(target))}>
            <Icon name="maximize" size={14} /> 마켓 새 창으로 열기
          </button>
          <Link className="btn btn-secondary" to={APP_HOME}>홈으로</Link>
        </div>
      </section>
    </main>
  )
}

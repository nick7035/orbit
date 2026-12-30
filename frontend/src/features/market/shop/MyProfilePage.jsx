import { useLoginUser } from '../../../auth.js'
import MarketShell from '../common/layout.jsx'
import AppealPanel from './AppealPanel.jsx'
import { askMarketLogin } from '../terms/MarketLoginAsk.jsx'
import './shop.css'

/**
 * 공개 프로필 (/market/profile): 프로필 사진·소개·분야·기술·공개 여부를 고쳐요.
 * 포트폴리오와 판매 상품은 마이룸(MyRoomPages)에서 따로 꾸며요.
 */
export default function MyProfilePage() {
  const user = useLoginUser()
  return (
    <MarketShell
      title="내 프로필"
      description="의뢰인이 내 프로필에서 처음 보는 소개예요. 사진·한 줄 소개·분야·기술을 정리해요."
    >
      {user ? <div className="mk-page"><AppealPanel /></div> : (
        <section className="card mk-empty-card">
          <p className="muted">로그인하면 내 프로필을 꾸밀 수 있어요.</p>
          <button type="button" className="btn btn-primary" onClick={() => askMarketLogin('/market/profile')}>로그인 / 회원가입</button>
        </section>
      )}
    </MarketShell>
  )
}

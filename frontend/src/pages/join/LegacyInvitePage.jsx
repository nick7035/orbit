import { Link } from 'react-router-dom'
import { APP_HOME } from '../../paths.js'

/** 예전 초대 링크(/invite/:code)로 들어온 사람에게 보여 줘요 */
export default function LegacyInvitePage() {
  return (
    <div className="auth-shell">
      <main className="auth-main">
        <section className="invite-card">
          <h1 className="invite-team">예전 초대 링크는 더 이상 쓰지 않아요</h1>
          <p className="muted">팀원에게 새 팀 주소(/join/…)를 받아 주세요.</p>
          <Link className="btn btn-secondary" to={APP_HOME} style={{ marginTop: 8 }}>홈으로</Link>
        </section>
      </main>
    </div>
  )
}

import { Link, useLocation } from 'react-router-dom'

/**
 * 마켓 첫날 뼈대: 아직 안 만든 화면의 빈 페이지 ("준비 중").
 * 나의 스튜디오·의뢰(B), 외주 진행·결제(C)가 자기 화면을 만들면 App.jsx 라우트만 바꾸면 돼요.
 */
export default function MarketComingSoon({ title, owner }) {
  const { search } = useLocation()
  const order = new URLSearchParams(search).get('order')
  return (
    <main className="page">
      <section className="card">
        <h2>{title}</h2>
        <p className="muted">준비 중이에요{owner ? ` (${owner} 담당)` : ''}.</p>
        {order && <p className="muted small">결제 번호 <span className="mono">{order}</span></p>}
        <Link className="btn btn-surface" to="/market">마켓으로</Link>
      </section>
    </main>
  )
}

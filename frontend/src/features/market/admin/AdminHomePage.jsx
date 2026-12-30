import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import Icon from '../../../components/Icon.jsx'
import { useLoginUser } from '../../../auth.js'
import { keep, recall } from '../common/kept.js'
import MarketShell from '../common/layout.jsx'
import { ErrorBanner } from '../common/parts.jsx'
import { fetchAdminSummary } from './adminApi.js'
import { ReadOnlyNote } from './AdminParts.jsx'

/** 관리자 첫 화면 (/market/admin): 관리자가 직접 처리할 일 셋 → 마켓 전체 숫자. 돈은 수수료·출금, 외주 목록은 외주에서 봐요 */
export default function AdminHomePage() {
  const userId = useLoginUser()?.id
  const [d, setD] = useState(() => recall('admin-summary'))
  const [error, setError] = useState('')
  useEffect(() => {
    let alive = true
    setD(recall('admin-summary'))
    const load = () => fetchAdminSummary().then((r) => alive && (setD(r), keep('admin-summary', r), setError(''))).catch((e) => alive && setError(e.message))
    load()
    window.addEventListener('market:counts', load) // 새 문의가 오면 바로 다시 세요
    return () => {
      alive = false
      window.removeEventListener('market:counts', load)
    }
  }, [userId])

  return (
    <MarketShell title="관리자 대시보드" description="기다리는 일부터 처리하고, 마켓이 얼마나 쓰이는지 봐요.">
      <ReadOnlyNote />
      <ErrorBanner error={error} />
      {!d && !error && <p className="muted mk-wait">불러오는 중…</p>}
      {d && (
        <>
          <h2 className="ad-h2">처리할 일</h2>
          <div className="ad-todos">
            <Todo to="/market/admin/inquiries?status=OPEN" icon="info" n={d.openInquiries} label="답변할 문의" />
            <Todo to="/market/admin/reports?status=OPEN" icon="flag" n={d.openReports} label="처리할 신고" />
            <Todo to="/market/admin/inquiries?status=HELD" icon="alert" n={d.heldInquiries} label="돈이 멈춘 문의" />
          </div>

          <h2 className="ad-h2">마켓 숫자</h2>
          <dl className="sheet ad-stats">
            <Stat to="/market/admin/members" label="마켓 회원" value={d.members} plus={d.newMembers7} />
            <Stat to="/market/admin/services?status=PUBLISHED" label="판매 중인 서비스" value={d.services} />
            <Stat to="/market/admin/requests?status=OPEN" label="견적 받는 의뢰" value={d.openRequests} />
            <Stat to="/market/admin/contracts?status=IN_PROGRESS" label="진행 중인 외주" value={d.activeContracts} />
          </dl>
          <p className="muted small ad-foot">회원 옆의 + 숫자는 최근 7일 안에 가입한 사람이에요.</p>
        </>
      )}
    </MarketShell>
  )
}

function Todo({ to, icon, n, label }) {
  return (
    <Link to={to} className={`sheet ad-todo${n > 0 ? ' is-hot' : ''}`}>
      <span className="ad-todo-label"><Icon name={icon} size={17} />{label}</span>
      <strong className="num">{n.toLocaleString()}</strong>
    </Link>
  )
}

function Stat({ to, label, value, plus }) {
  return (
    <div>
      <dt><Link to={to}>{label}</Link></dt>
      <dd className="num">{value.toLocaleString()}{plus > 0 && <em>+{plus.toLocaleString()}</em>}</dd>
    </div>
  )
}

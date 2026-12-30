import { useEffect, useState } from 'react'
import { useLoginUser } from '../../../auth.js'
import { formatFull } from '../../../format.js'
import { fetchAdminFees, won } from '../contract/contractApi.js'
import { fetchAdminList } from '../admin/adminApi.js'
import { AdminTable } from '../admin/AdminParts.jsx'
import Pagination from '../common/Pagination.jsx'
import { recall, useKept } from '../common/kept.js'
import MarketShell from '../common/layout.jsx'
import { ErrorBanner, StatusBadge } from '../common/parts.jsx'
import './earnings.css'

const WITHDRAW_STATUS = { REQUESTED: ['신청', 'warn'], PAID: ['지급 완료', 'good'], REJECTED: ['반려', 'bad'] }

/** 관리자용 수수료·돈 흐름과 출금 내역 (/market/admin/fees). 관리자로 정한 계정만 볼 수 있어요 */
export default function AdminFeesPage() {
  const user = useLoginUser()
  const userId = user?.id ?? null
  const [d, setD] = useKept('admin-fees')
  const [error, setError] = useState('')
  // 다른 탭에서 계정을 바꾸면 관리자 숫자를 바로 지우고 새 계정으로 다시 받아요
  useEffect(() => {
    setD(recall('admin-fees'))
    setError('')
    if (userId == null) return undefined
    let alive = true
    fetchAdminFees().then((r) => alive && setD(r)).catch((e) => alive && setError(e.message))
    return () => { alive = false }
  }, [userId, setD])

  return (
    <MarketShell title="수수료·출금" description="안전결제로 들어온 돈과 수수료 수입, 전문가의 출금 내역을 봐요.">
      <ErrorBanner error={error} />
      {!d && !error && <p className="muted mk-wait">불러오는 중…</p>}
      {d && (
        <>
          <section className="sheet er-summary">
            <div>
              <span className="muted small">수수료 수입 ({d.feePct}%)</span>
              <strong className="er-big num">{won(d.totals.fee)}</strong>
            </div>
            <dl className="er-stats">
              <div><dt>결제로 들어온 돈</dt><dd className="num">{won(d.totals.paidIn)}</dd></div>
              <div><dt>환불한 돈</dt><dd className="num">{won(d.totals.refunded)}</dd></div>
              <div><dt>보관 중</dt><dd className="num">{won(d.totals.held)}</dd></div>
              <div><dt>단계 확정으로 풀린 돈</dt><dd className="num">{won(d.totals.released)}</dd></div>
              <div><dt>전문가 몫 (수수료 제외)</dt><dd className="num">{won(d.totals.paidToWorkers)}</dd></div>
              <div><dt>출금된 돈</dt><dd className="num">{won(d.totals.withdrawn)}</dd></div>
            </dl>
          </section>
          <section className="sheet er-history">
            <h2>월별</h2>
            {d.monthly.length === 0 ? <p className="muted small">아직 지급이 없어요.</p> : (
              <ul className="er-list">
                {d.monthly.map((m) => (
                  <li key={m.month}>
                    <strong>{m.month}</strong>
                    <span className="small">지급 {won(m.gross)} · 수수료 <strong className="num">{won(m.fee)}</strong> · {m.count}건</span>
                  </li>
                ))}
              </ul>
            )}
          </section>
          <Withdrawals key={userId} />
        </>
      )}
    </MarketShell>
  )
}

/** 전문가들이 수익을 계좌로 출금한 내역. 계좌번호는 서버가 뒤 4자리만 보내요 */
function Withdrawals() {
  const [page, setPage] = useState(1)
  const [d, setD] = useState(null)
  const [error, setError] = useState('')
  useEffect(() => {
    let alive = true
    fetchAdminList('withdrawals', { page }).then((r) => alive && setD(r)).catch((e) => alive && setError(e.message))
    return () => { alive = false }
  }, [page])
  return (
    <>
      <h2 className="ad-h2" style={{ marginTop: 28 }}>출금 내역</h2>
      <ErrorBanner error={error} />
      {d?.items.length === 0 && <div className="mk-empty">아직 출금이 없어요.</div>}
      {d?.items.length > 0 && (
        <AdminTable rows={d.items} label="출금 내역" columns={[
          { label: '전문가', wide: true, cell: (r) => r.name },
          { label: '계좌', cell: (r) => <span className="num">{r.bank} {r.accountNo}</span> },
          { label: '상태', cell: (r) => <StatusBadge map={WITHDRAW_STATUS} value={r.status} /> },
          { label: '금액', end: true, cell: (r) => <strong className="num">{won(r.amount)}</strong> },
          { label: '신청일', end: true, cell: (r) => <span className="muted num">{formatFull(r.requestedAt)}</span> },
        ]} />
      )}
      {d && <Pagination page={d.page} total={d.total} size={d.size} onChange={setPage} />}
    </>
  )
}

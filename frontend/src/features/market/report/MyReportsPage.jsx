import { useEffect, useState } from 'react'
import { get } from '../../../api.js'
import { useLoginUser } from '../../../auth.js'
import { formatFull } from '../../../format.js'
import MarketShell from '../common/layout.jsx'
import { ErrorBanner, StatusBadge } from '../common/parts.jsx'
import { REPORT_TARGET, reasonLabel } from './reportText.js'
import './report.css'

const STATUS = { OPEN: ['확인하는 중', 'warn'], ACTIONED: ['조치했어요', 'good'], DISMISSED: ['문제 없음', ''] }

/** 내 신고 내역 (/market/reports): 내가 한 신고와 처리 결과. 최근 100개 */
export default function MyReportsPage() {
  const userId = useLoginUser()?.id
  const [rows, setRows] = useState(null)
  const [error, setError] = useState('')
  useEffect(() => {
    let alive = true
    setRows(null)
    setError('')
    get('/api/market/reports/mine').then((r) => alive && setRows(r)).catch((e) => alive && setError(e.message))
    return () => { alive = false }
  }, [userId])
  return (
    <MarketShell title="내 신고 내역" description="관리자가 확인하면 결과를 알림으로도 알려 드려요. 신고한 사실은 상대에게 알리지 않아요.">
      <ErrorBanner error={error} />
      {!rows && !error && <p className="muted mk-wait">불러오는 중…</p>}
      {rows?.length === 0 && <div className="mk-empty">아직 신고한 것이 없어요.</div>}
      {rows?.length > 0 && (
        <ul className="sheet rp-list">
          {rows.map((r) => (
            <li key={r.id}>
              <div>
                <strong>{r.targetLabel}</strong>
                <span className="muted small">{REPORT_TARGET[r.targetType]} · {reasonLabel(r.reason)} · {formatFull(r.createdAt)}</span>
                {r.detail && <p>{r.detail}</p>}
              </div>
              <StatusBadge map={STATUS} value={r.status} />
            </li>
          ))}
        </ul>
      )}
    </MarketShell>
  )
}

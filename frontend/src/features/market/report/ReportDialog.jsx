import { useState, useSyncExternalStore } from 'react'
import { Link } from 'react-router-dom'
import { post } from '../../../api.js'
import { getLoginUser } from '../../../auth.js'
import Icon from '../../../components/Icon.jsx'
import Modal from '../../../components/Modal.jsx'
import { ErrorBanner } from '../common/parts.jsx'
import { askMarketLogin } from '../terms/MarketLoginAsk.jsx'
import { REPORT_TARGET, reasonsFor } from './reportText.js'
import './report.css'

/**
 * 신고 창. 어디서든 부르면 떠요: 사유 고르기 → 자세한 내용(선택) → 접수.
 *   askReport({ type: 'SERVICE', id: 3, label: '홈페이지 제작' })
 *   onLeave 를 주면 접수한 뒤 "대화방 나가기" 도 권해요 (메시지·대화방)
 * 창은 MarketApp 이 한 번만 그려요 (<ReportDialog />).
 */
let target = null
const listeners = new Set()
const set = (next) => {
  target = next
  listeners.forEach((fn) => fn())
}
const subscribe = (fn) => {
  listeners.add(fn)
  return () => listeners.delete(fn)
}

export function askReport(what) {
  if (!getLoginUser()) askMarketLogin(window.location.pathname + window.location.search)
  else set(what)
}

/** 우클릭 메뉴에 넣는 신고 항목 */
export const reportItem = (what) => ({ key: `report-${what.type}-${what.id}`, label: `${REPORT_TARGET[what.type]} 신고하기`, icon: 'flag', danger: true, onSelect: () => askReport(what) })

/** 신고 버튼. icon 이면 깃발만 보여요 */
export function ReportButton({ type, id, label, onLeave, icon = false, className = '' }) {
  const name = `${REPORT_TARGET[type]} 신고하기`
  return (
    <button type="button" className={`${icon ? 'rp-flag' : 'rp-btn'} ${className}`} title={name} aria-label={name} onClick={() => askReport({ type, id, label, onLeave })}>
      <Icon name="flag" size={icon ? 15 : 14} />{!icon && '신고'}
    </button>
  )
}

export default function ReportDialog() {
  const what = useSyncExternalStore(subscribe, () => target)
  return what ? <Report key={`${what.type}-${what.id}`} what={what} onClose={() => set(null)} /> : null
}

/** 관리자에게 무엇이 같이 가는지 미리 알려요 */
const SENT = {
  THREAD: '이 대화방의 최근 메시지 20개가 관리자에게 함께 전달돼요.',
  MESSAGE: '이 메시지 하나만 관리자에게 전달돼요. 다른 대화는 보이지 않아요.',
}

function Report({ what, onClose }) {
  const [reason, setReason] = useState('')
  const [detail, setDetail] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [done, setDone] = useState(false)
  const needText = reason === 'OTHER'

  const submit = async () => {
    setBusy(true)
    setError('')
    try {
      await post('/api/market/reports', { targetType: what.type, targetId: what.id, reason, detail })
      setDone(true)
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy(false)
    }
  }

  if (done) {
    return (
      <Modal title="신고를 접수했어요" width={440} onClose={onClose}
        footer={(
          <>
            {what.onLeave && <button type="button" className="btn btn-secondary" onClick={() => { onClose(); what.onLeave() }}>대화방 나가기</button>}
            <button type="button" className="btn btn-primary" onClick={onClose}>확인</button>
          </>
        )}>
        <p className="rp-done">관리자가 확인한 뒤 결과를 알림으로 알려 드려요. 신고한 사실은 상대에게 알리지 않아요.</p>
        <p className="muted small rp-done">진행 상황은 <Link to="/market/reports" onClick={onClose}>내 신고 내역</Link>에서 볼 수 있어요.</p>
      </Modal>
    )
  }

  return (
    <Modal title={`${REPORT_TARGET[what.type]} 신고하기`} width={480} onClose={() => !busy && onClose()}
      footer={(
        <>
          <button type="button" className="btn btn-secondary" disabled={busy} onClick={onClose}>취소</button>
          <button type="button" className="btn btn-danger-solid" disabled={busy || !reason || (needText && !detail.trim())} onClick={submit}>
            {busy ? '접수하는 중…' : '신고하기'}
          </button>
        </>
      )}>
      {what.label && <p className="rp-what">{what.label}</p>}
      <fieldset className="rp-reasons is-grid">
        <legend>어떤 문제인가요?</legend>
        {reasonsFor(what.type).map((r) => (
          <label key={r.value} className={`rp-reason${reason === r.value ? ' is-on' : ''}`}>
            <input type="radio" name="report-reason" value={r.value} checked={reason === r.value} onChange={() => setReason(r.value)} />
            <b>{r.label}</b>
          </label>
        ))}
      </fieldset>
      {reason && <p className="rp-note" role="status">{reasonsFor(what.type).find((r) => r.value === reason).hint}</p>}
      {reason && (
        <label className="field"><span>자세한 내용 {needText ? '' : '(선택)'}</span>
          <textarea value={detail} maxLength={500} rows={3} onChange={(e) => setDetail(e.target.value)} placeholder="언제 무슨 일이 있었는지 적어 주시면 더 빨리 확인할 수 있어요" />
        </label>
      )}
      <p className="rp-note">{SENT[what.type] ?? '지금 보이는 내용이 관리자에게 함께 전달돼요.'} 일부러 거짓으로 신고하면 마켓 이용이 제한될 수 있어요.</p>
      <ErrorBanner error={error} />
    </Modal>
  )
}

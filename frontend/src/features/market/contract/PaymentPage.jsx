import { useEffect, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { formatFull } from '../../../format.js'
import { fetchPayment, markDepositSent, payEscrow, won } from './contractApi.js'
import MarketShell from '../common/layout.jsx'
import './contract.css'

const METHODS = [
  { value: 'CARD', label: '신용·체크카드' },
  { value: 'TRANSFER', label: '계좌이체' },
]

/**
 * 결제하기 (/market/pay/:orderId). 새 외주는 안전결제: 총액을 결제하면 Orbit 이 보관하고,
 * 단계를 승인할 때마다 수수료를 뺀 돈이 작업자에게 지급돼요. (지금은 연습용 모의 결제 — 실제 돈이 나가지 않아요)
 *
 * 예전 외주(payMode DIRECT)는 아래처럼 직접 송금이에요.
 * 계약금 보내기 (/market/pay/:orderId). 의뢰인만 열 수 있어요.
 * A(서비스 구매)·B(이 팀으로 결정, 견적 수락)가 계약을 만든 뒤 이 주소로 보내요.
 *
 * Orbit 은 돈을 받거나 보관하지 않아요. 의뢰인이 작업자의 송금 안내대로 직접 보내고 "보냈어요" 를 누르면,
 * 작업자가 통장을 확인하고 "받았어요" 를 눌러 작업을 시작해요.
 */
/** 결제 상태를 영어 원문 대신 우리말로 */
const PAY_STATE_LABEL = { CANCELLED: '취소됨', REFUNDED: '환불됨', PARTIAL_REFUNDED: '일부 환불됨', EXPIRED: '기한 지남', FAILED: '결제 실패' }

export default function PaymentPage() {
  const { orderId } = useParams()
  return <PaymentView key={orderId} orderId={orderId} />
}

function PaymentView({ orderId }) {
  const navigate = useNavigate()
  const [info, setInfo] = useState(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [method, setMethod] = useState('CARD')
  const [agree, setAgree] = useState(false)

  useEffect(() => {
    let alive = true
    fetchPayment(orderId)
      .then((p) => alive && setInfo(p))
      .catch((e) => alive && setError(e.message))
    return () => {
      alive = false
    }
  }, [orderId])

  const sent = async () => {
    setBusy(true)
    setError('')
    try {
      const contract = await markDepositSent(orderId)
      navigate(`/contracts/${contract.id}?sent=1`, { replace: true })
    } catch (e) {
      setError(e.message)
      setBusy(false)
    }
  }

  const pay = async () => {
    setBusy(true)
    setError('')
    try {
      const contract = await payEscrow(orderId, method)
      navigate(`/contracts/${contract.id}?paid=1`, { replace: true })
    } catch (e) {
      setError(e.message)
      setBusy(false)
    }
  }

  if (error && !info) {
    return (
      <MarketShell><div className="ct-page">
        <p className="error-banner" role="alert">{error}</p>
        <Link className="btn btn-surface" to="/contracts">외주 관리로</Link>
      </div></MarketShell>
    )
  }
  if (!info) {
    return <MarketShell><div className="ct-page"><p className="muted mk-wait">불러오는 중…</p></div></MarketShell>
  }

  if (info.payMode === 'ESCROW') {
    return (
      <MarketShell><div className="ct-page">
        <section className="sheet ct-pay">
          <p className="muted small">안전결제</p>
          <h1 className="title">{info.title}</h1>
          <p className="muted">{info.workerName}</p>

          <dl className="ct-pay-total">
            <dt>결제 금액</dt>
            <dd className="num">{won(info.amount)}</dd>
          </dl>

          <table className="ct-pay-table">
            <caption className="ct-pay-caption muted small">단계를 확정할 때마다 이만큼이 전문가에게 지급돼요</caption>
            <thead>
              <tr><th>단계</th><th className="num">비율</th><th className="num">확정하면 지급</th></tr>
            </thead>
            <tbody>
              {info.milestones.map((m) => (
                <tr key={m.id}>
                  <td>{m.sortOrder}. {m.title}</td>
                  <td className="num">{m.ratioPct}%</td>
                  <td className="num">{won(m.gross)}</td>
                </tr>
              ))}
            </tbody>
          </table>

          {info.status === 'READY' && (
            <fieldset className="ct-pay-methods" style={{ border: 0, padding: 0, margin: 0 }}>
              <legend className="muted small">결제 수단</legend>
              <div className="seg">
                {METHODS.map((m) => (
                  <button key={m.value} type="button" className={`seg-btn${method === m.value ? ' is-on' : ''}`}
                    onClick={() => setMethod(m.value)}>{m.label}</button>
                ))}
              </div>
            </fieldset>
          )}

          <ul className="ct-pay-notes muted small">
            <li><strong>결제한 돈은 Orbit 이 보관해요.</strong> 전문가는 단계가 확정되기 전에는 돈을 받지 못해요.</li>
            <li>단계를 확정하면 그 단계 금액에서 수수료 {info.feePct}%를 뺀 돈이 전문가에게 지급돼요. 수수료는 전문가가 내요.</li>
            <li>작업물을 받은 뒤 {info.autoApproveDays}일 동안 응답이 없으면 자동으로 확정돼요.</li>
            <li className="warn-text"><strong>지금은 연습용 결제예요.</strong> 결제하기를 눌러도 실제로 돈이 나가지 않아요.</li>
            {info.dueAt && <li><strong>{formatFull(info.dueAt)}</strong>까지 결제하지 않으면 외주가 자동으로 취소돼요.</li>}
          </ul>

          {error && <p className="error-banner" role="alert">{error}</p>}
          {info.status === 'READY' ? (
            <>
              <label className="check">
                <input type="checkbox" checked={agree} onChange={(e) => setAgree(e.target.checked)} />
                <span>외주 내용과 결제·지급 방식을 확인했어요</span>
              </label>
              <button type="button" className="btn btn-primary ct-pay-btn" onClick={pay} disabled={busy || !agree}>
                {busy ? '결제하는 중…' : `${won(info.amount)} 결제하기`}
              </button>
            </>
          ) : info.status === 'PAID' ? (
            <div className="row">
              <span className="pill good">결제 완료</span>
              <Link className="btn btn-primary" to={`/contracts/${info.contractId}`}>외주 진행 보기</Link>
            </div>
          ) : (
            <p className="muted">결제할 수 없는 외주예요 ({PAY_STATE_LABEL[info.status] ?? info.status})</p>
          )}
        </section>
      </div></MarketShell>
    )
  }

  const balance = info.totalAmount - info.amount
  return (
    <MarketShell><div className="ct-page">
      <section className="sheet ct-pay">
        <p className="muted small">계약금 보내기</p>
        <h1 className="title">{info.title}</h1>
        <p className="muted">{info.workerName}</p>

        <dl className="ct-pay-total">
          <dt>계약금 ({info.depositPct}%)</dt>
          <dd className="num">{won(info.amount)}</dd>
        </dl>

        <div className="ct-guide">
          <span className="muted small">보낼 곳 (전문가가 적었어요)</span>
          {info.transferGuide
            ? <p className="ct-guide-text">{info.transferGuide}</p>
            : <p className="muted">전문가가 아직 송금 안내를 적지 않았어요. 메시지로 물어봐 주세요.</p>}
        </div>

        <table className="ct-pay-table">
          <caption className="ct-pay-caption muted small">
            총액 {won(info.totalAmount)} = 계약금 {won(info.amount)} + 잔금 {won(balance)}
          </caption>
          <thead>
            <tr><th>잔금 (단계를 확정할 때마다)</th><th className="num">비율</th><th className="num">금액</th></tr>
          </thead>
          <tbody>
            {info.milestones.map((m) => (
              <tr key={m.id}>
                <td>{m.sortOrder}. {m.title}</td>
                <td className="num">{m.ratioPct}%</td>
                <td className="num">{won(m.gross)}</td>
              </tr>
            ))}
          </tbody>
        </table>

        <ul className="ct-pay-notes muted small">
          <li><strong>Orbit 은 돈을 받거나 보관하지 않아요.</strong> 위 안내대로 전문가에게 직접 보내 주세요.</li>
          <li>보낸 뒤 "보냈어요" 를 누르면 전문가에게 알려요. 전문가가 받았다고 확인하면 작업이 시작돼요.</li>
          <li>단계를 확정할 때마다 그 단계 잔금을 보내요. 작업물을 받은 뒤 {info.autoApproveDays}일 동안 응답이 없으면 자동으로 확정돼요.</li>
          <li>보내기 전에 받는 사람 이름이 전문가와 같은지 꼭 확인해 주세요.</li>
          {info.dueAt && <li><strong>{formatFull(info.dueAt)}</strong>까지 보내지 않으면 외주가 자동으로 취소돼요.</li>}
        </ul>

        {error && <p className="error-banner" role="alert">{error}</p>}
        {info.status === 'READY' ? (
          <button type="button" className="btn btn-primary ct-pay-btn" onClick={sent} disabled={busy}>
            {busy ? '알리는 중…' : `${won(info.amount)} 보냈어요`}
          </button>
        ) : info.status === 'SENT' || info.status === 'PAID' ? (
          <div className="row">
            <span className={`pill ${info.status === 'PAID' ? 'good' : 'warn'}`}>
              {info.status === 'PAID' ? '전문가가 받았어요' : `보냈어요 · ${formatFull(info.sentAt)}`}
            </span>
            <Link className="btn btn-primary" to={`/contracts/${info.contractId}`}>외주 진행 보기</Link>
          </div>
        ) : (
          <p className="muted">보낼 수 없는 외주예요 ({PAY_STATE_LABEL[info.status] ?? info.status})</p>
        )}
      </section>
    </div></MarketShell>
  )
}

import { workerMessages } from '../common/studioPaths.js'
import { useState } from 'react'
import { useNavigate } from 'react-router-dom'
import Modal from '../../../components/Modal.jsx'
import { acceptOrder, declineOrder } from './contractApi.js'

/**
 * 서비스 주문 수락 · 거절 버튼 (작업자, 결제 뒤 수락 대기일 때).
 * 수락하면 작업이 시작되고 진행 중인 일들로 옮겨 가요.
 * 거절은 사유를 적어야 하고, 사유가 대화방 메시지로 의뢰인에게 가요 (결제한 돈은 전액 환불).
 *   <OrderDecision contract={c} onError={setError} />
 */
export default function OrderDecision({ contract, onError, size = '' }) {
  const navigate = useNavigate()
  const [declining, setDeclining] = useState(false)
  const [reason, setReason] = useState('')
  const [busy, setBusy] = useState(false)

  const toWorking = () => navigate('/contracts?tab=WORKER')
  const toThread = (r) => navigate(r?.threadId ? workerMessages(r.threadId) : `/contracts/${contract.id}`)
  const run = async (fn, next) => {
    setBusy(true)
    onError?.('')
    try {
      next(await fn())
    } catch (e) {
      onError?.(e.message)
      setBusy(false)
    }
  }
  const btn = size ? ` btn-${size}` : ''

  return (
    <>
      <button type="button" className={`btn btn-primary${btn}`} disabled={busy}
        onClick={(e) => { e.preventDefault(); run(() => acceptOrder(contract.id), toWorking) }}>수락</button>
      <button type="button" className={`btn btn-secondary${btn}`} disabled={busy}
        onClick={(e) => { e.preventDefault(); setDeclining(true) }}>거절</button>
      {declining && (
        <Modal title="외주를 거절할까요?" width={440} onClose={() => !busy && setDeclining(false)}
          footer={(
            <>
              <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => setDeclining(false)}>취소</button>
              <button type="button" className="btn btn-danger-solid" disabled={busy || !reason.trim()}
                onClick={() => run(() => declineOrder(contract.id, reason.trim()), toThread)}>{busy ? '보내는 중…' : '거절하고 사유 보내기'}</button>
            </>
          )}>
          <p className="muted small" style={{ marginTop: 0 }}>
            '{contract.title}' 외주를 거절하면 의뢰인이 결제한 금액은 전액 환불되고 외주는 취소돼요. 적은 사유는 메시지로 의뢰인에게 보내요.
          </p>
          <label className="field"><span>거절 사유</span>
            <textarea value={reason} maxLength={1000} autoFocus onChange={(e) => setReason(e.target.value)}
              placeholder="거절 사유" />
          </label>
        </Modal>
      )}
    </>
  )
}

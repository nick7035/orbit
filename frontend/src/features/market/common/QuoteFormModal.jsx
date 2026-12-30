import { useRef, useState } from 'react'
import Modal from '../../../components/Modal.jsx'
import MilestoneEditor, { stepsProblem, suggestSteps, toStepPayload } from './MilestoneEditor.jsx'
import { ErrorBanner } from './parts.jsx'
import MoneyInput from './MoneyInput.jsx'

/**
 * 견적 보내기 창 (대화방·나의 스튜디오 공통).
 *   <QuoteFormModal defaultTitle="..." onSubmit={(body) => post(...)} onClose={...} />
 * onSubmit 은 Promise 를 돌려줘요. 실패하면 창에 오류를 보여 줘요.
 * initial 을 주면 (AI 견적 초안 등) 금액·기간·단계·메시지를 미리 채워요. category 를 주면 단계를 분야 추천으로 채워요.
 */
export default function QuoteFormModal({ defaultTitle = '', initial, category, onSubmit, onClose }) {
  const [form, setForm] = useState({
    title: defaultTitle, price: initial?.price ?? '', days: initial?.days ?? '', revisions: 2,
    message: initial?.message ?? '', validDays: 14,
  })
  const [steps, setSteps] = useState(initial?.milestones?.length
    ? initial.milestones.map((m) => ({ title: m.title, ratioPct: m.ratioPct, days: m.days ?? '' }))
    : suggestSteps(category)) // 분야별 추천 단계로 시작
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const set = (k) => (e) => setForm({ ...form, [k]: e.target.value })

  const sendingRef = useRef(false) // 빠르게 두 번 눌러도 견적은 한 번만 가요
  const submit = async (e) => {
    e.preventDefault()
    if (sendingRef.current) return
    const stepError = stepsProblem(steps)
    if (stepError) {
      setError(stepError)
      return
    }
    sendingRef.current = true
    setBusy(true)
    setError('')
    try {
      await onSubmit({
        title: form.title,
        price: Number(form.price) || 0,
        days: Number(form.days) || 0,
        revisions: Number(form.revisions) || 0,
        message: form.message,
        validDays: Number(form.validDays) || 14,
        milestones: toStepPayload(steps),
      })
      onClose()
    } catch (err) {
      setError(err.message)
    } finally {
      sendingRef.current = false
      setBusy(false)
    }
  }

  return (
    <Modal title="견적 보내기" onClose={onClose} wide>
      <form className="form" onSubmit={submit}>
        <ErrorBanner error={error} />
        <label className="field"><span>견적 제목</span>
          <input value={form.title} onChange={set('title')} required maxLength={200} />
        </label>
        <div className="mk-grid2">
          <label className="field"><span>금액 (원)</span>
            <MoneyInput value={form.price} onChange={set('price')} required />
          </label>
          <label className="field"><span>작업 기간 (일)</span>
            <input type="number" min="1" value={form.days} onChange={set('days')} required />
          </label>
          <label className="field"><span>무료 수정 횟수</span>
            <input type="number" min="0" value={form.revisions} onChange={set('revisions')} />
          </label>
          <label className="field"><span>견적 유효 기간 (일)</span>
            <input type="number" min="1" max="90" value={form.validDays} onChange={set('validDays')} />
          </label>
        </div>
        <div className="field"><span>단계별 금액 비율</span>
          <MilestoneEditor value={steps} onChange={setSteps} />
        </div>
        <label className="field"><span>메시지</span>
          <textarea value={form.message} onChange={set('message')} maxLength={5000} placeholder="작업 범위, 포함 내용 등을 적어 주세요" />
        </label>
        <div className="row end">
          <button type="button" className="btn btn-secondary" onClick={onClose}>취소</button>
          <button type="submit" className="btn btn-primary" disabled={busy}>{busy ? '보내는 중…' : '견적 보내기'}</button>
        </div>
      </form>
    </Modal>
  )
}

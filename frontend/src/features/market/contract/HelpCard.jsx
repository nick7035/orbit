import { useState } from 'react'
import { Link } from 'react-router-dom'
import Icon from '../../../components/Icon.jsx'
import { askConfirm } from '../../../components/AskDialog.jsx'
import { formatFull } from '../../../format.js'
import { ErrorBanner } from '../common/parts.jsx'
import PhotoField from '../inquiry/PhotoField.jsx'
import { askHelp, closeDispute, fetchContract } from './contractApi.js'
import { helpLabel, helpReasons } from './helpText.js'
import '../inquiry/inquiry.css'

const inquiries = (c) => `${c.role === 'CLIENT' ? '/market' : '/studio'}/inquiries?tab=mine`
const CANCEL = 'CANCEL'

/**
 * 도움이 필요해요: 이유를 고르면 그 자리에서 문의를 써요. 글은 문의 사항에 남고, 외주 이름과 단계는 서버가 붙여요.
 * "일을 취소하고 싶어요" 를 고르면 취소 칸(cancel)이 나와요. cancel 이 없으면 그 선택지도 없어요.
 */
export function HelpCard({ c, act, cancel }) {
  const [reason, setReason] = useState('')
  const [body, setBody] = useState('')
  const [images, setImages] = useState([])
  const [uploading, setUploading] = useState(false)
  const [sending, setSending] = useState(false)
  const [error, setError] = useState('')
  const [sent, setSent] = useState(false)
  const paused = c.disputes.some((d) => d.status === 'OPEN')
  const reasons = [...helpReasons(c), ...(cancel ? [{ value: CANCEL, label: '일을 취소하고 싶어요' }] : [])]
  const chosen = reasons.find((r) => r.value === reason)
  const notes = c.disputes.filter((d) => d.status !== 'OPEN')

  const send = async (e) => {
    e.preventDefault()
    if (!body.trim() || uploading || sending) return
    setSending(true)
    setError('')
    let made = null
    try {
      made = await askHelp(c.id, { reason, body, images })
    } catch (err) {
      setError(err.message)
    }
    setSending(false)
    if (!made) return
    setReason('')
    setBody('')
    setImages([])
    setSent(true)
    if (made.held) act(() => fetchContract(c.id), '문의를 보냈어요. 해결될 때까지 자동 확정을 멈춰 둘게요.')
  }

  return (
    <div className="ct-help">
      {sent && <p className="iq-sent" role="status">문의를 보냈어요. 답변이 오면 알림으로 알려 드려요. <Link to={inquiries(c)}>보낸 문의 보기</Link></p>}
      <fieldset>
        <legend>무엇을 도와드릴까요?</legend>
        {reasons.map((r) => (
          <label key={r.value} className={reason === r.value ? 'is-on' : undefined}>
            <input type="radio" name={`help-${c.id}`} checked={reason === r.value} onChange={() => { setReason(r.value); setSent(false); setError('') }} />
            {r.label}
          </label>
        ))}
      </fieldset>
      {reason === CANCEL && cancel}
      {chosen && reason !== CANCEL && (
        <form onSubmit={send}>
          {chosen.hold && !paused && <p className="ct-help-hold"><Icon name="lock" size={16} /> 보내면 해결될 때까지 자동 확정이 멈춰서 돈이 지급되지 않아요. 전문가에게는 멈췄다는 것만 알려요.</p>}
          <label className="field"><span>내용</span>
            <textarea className="textarea" rows={4} maxLength={2000} value={body} onChange={(e) => setBody(e.target.value)} placeholder={chosen.ask} />
          </label>
          <PhotoField images={images} onChange={setImages} onBusy={setUploading} onError={setError} />
          <ErrorBanner error={error} />
          <div className="ct-help-send">
            <p className="muted small">외주 이름과 지금 단계는 자동으로 같이 보내요.</p>
            <button type="submit" className="btn btn-primary" disabled={!body.trim() || uploading || sending}>{sending ? '보내는 중…' : '문의 보내기'}</button>
          </div>
        </form>
      )}
      {notes.length > 0 && (
        <details className="ct-fold">
          <summary>지난 도움 요청 {notes.length}개</summary>
          <ul className="ct-subs">
            {notes.map((d) => (
              <li key={d.id}>
                <p>{d.reason ? helpLabel(d.reason) : `${d.openedRole === 'CLIENT' ? '의뢰인이' : '전문가가'} 도움을 요청했어요`} <span className="muted small">· {formatFull(d.createdAt)}</span></p>
                <p className="muted">{d.resolution ? `관리자 안내: ${d.resolution}` : '요청한 쪽이 해결됐다고 했어요.'}</p>
              </li>
            ))}
          </ul>
        </details>
      )}
    </div>
  )
}

/** 자동 확정이 멈춰 있는 동안 위에 보이는 안내. 도움을 청한 쪽은 여기서 바로 풀 수 있어요 */
export function HoldCard({ c, act }) {
  const d = c.disputes.find((x) => x.status === 'OPEN')
  if (!d) return null
  const mine = d.openedRole === c.role
  const solved = async () => {
    if (await askConfirm({ title: '해결됐나요?', confirmText: '해결됐어요', cancelText: '아직이에요', description: '자동 확정이 다시 시작돼요. 확인 기한이 지났어도 하루는 더 확인할 수 있어요.' })) {
      act(() => closeDispute(c.id), '해결됐다고 알렸어요. 자동 확정이 다시 시작돼요.')
    }
  }
  return (
    <section className="sheet ct-hold">
      <div>
        <h2>{mine ? '보내 주신 문의를 확인하고 있어요' : '관리자가 확인할 일이 있어 자동 확정을 잠시 멈췄어요'}</h2>
        <p>{mine ? `'${helpLabel(d.reason)}' · 해결될 때까지 돈이 자동으로 지급되지 않아요.` : '작업은 그대로 이어서 해도 돼요. 해결되면 알려 드려요.'}</p>
      </div>
      {mine && (
        <div className="row">
          <Link className="btn btn-surface btn-sm" to={inquiries(c)}>문의 보기</Link>
          <button type="button" className="btn btn-secondary btn-sm" onClick={solved}>해결됐어요</button>
        </div>
      )}
    </section>
  )
}

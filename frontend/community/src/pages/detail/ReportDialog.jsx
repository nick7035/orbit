import { useEffect, useRef, useState } from 'react'
import { getLoginUser } from '../../../../src/auth.js'
import { reportComment, reportRecipe, reportResult } from '../../client.js'
import { REPORT_REASONS } from '../../lib/labels.js'

const NOTE_MAX = 200

/** 신고할 수 있는 것. 설계도 · 질문 · 답글(댓글) · 결과물은 번호가 따로라서 "신고함" 기록도 따로 둬요 */
const KINDS = {
  recipe: { title: '설계도 신고', send: reportRecipe, store: 'cm.reported' },
  question: { title: '질문 신고', send: reportComment, store: 'cm.reported-comments' },
  reply: { title: '답글 신고', send: reportComment, store: 'cm.reported-comments' },
  result: { title: '결과물 신고', send: reportResult, store: 'cm.reported-results' },
}

/*
 * 내가 신고한 설계도 · 댓글 번호 (이 브라우저에만, 계정마다).
 * 서버는 같은 사람의 신고를 한 번만 세지만 "이미 신고했는지"는 알려 주지 않아서, 버튼을 "신고함"으로 두려고 여기 적어요
 */
const reportedKey = (kind) => {
  const id = getLoginUser()?.id
  return id == null ? null : `${KINDS[kind].store}.${id}`
}
function readReported(kind) {
  try {
    const key = reportedKey(kind)
    const records = key ? JSON.parse(localStorage.getItem(key) ?? '[]') : []
    return records.filter((x) => x?.at > Date.now() - 24 * 60 * 60 * 1000)
  } catch {
    return []
  }
}
export const wasReported = (id, kind = 'recipe') => readReported(kind).some((x) => x.id === String(id))
function markReported(id, kind) {
  const key = reportedKey(kind)
  if (!key) return
  const ids = [{ id: String(id), at: Date.now() }, ...readReported(kind).filter((x) => x.id !== String(id))].slice(0, 500)
  try {
    localStorage.setItem(key, JSON.stringify(ids))
  } catch {
    // 저장이 막힌 브라우저: 이번 화면에서만 "신고함"
  }
}

/**
 * 신고 창. 보여 줄 때만 그려요. kind: recipe(설계도) · question(질문) · reply(답글), id 는 설계도 번호나 댓글 번호.
 * 신고했거나 이미 신고한 것이면 onDone 을 불러요. 창은 "닫기"를 누를 때 닫혀요.
 */
export default function ReportDialog({ kind = 'recipe', id, onDone, onClose }) {
  const { title, send } = KINDS[kind]
  const dialog = useRef(null)
  const [reason, setReason] = useState('')
  const [note, setNote] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [done, setDone] = useState('')

  useEffect(() => {
    const el = dialog.current
    if (!el.open) el.showModal()
  }, [])

  const submit = async (e) => {
    e.preventDefault()
    if (busy) return
    if (!reason) return setError('신고 이유를 골라 주세요.')
    if (reason === 'OTHER' && !note.trim()) return setError('어떤 문제인지 적어 주세요.')

    setBusy(true)
    setError('')
    try {
      // 같은 사람이 또 신고해도 서버는 성공으로 답하고 한 번만 세요
      await send(id, { reason, note: note.trim() || null })
      markReported(id, kind)
      setDone('신고했어요. 운영자가 확인할게요.')
      onDone()
    } catch (err) {
      if (err.status !== 401) {
        // 401 이면 needLogin 이 로그인 화면으로 보내요
        setError(err.message)
      }
    } finally {
      setBusy(false)
    }
  }

  return (
    <dialog
      ref={dialog}
      className="cm-report"
      aria-labelledby="cm-report-title"
      onCancel={(e) => busy && e.preventDefault()}
      onClose={onClose}
    >
      <h2 id="cm-report-title">{title}</h2>
      {done ? (
        <>
          <p role="status">{done}</p>
          <div className="cm-report-buttons">
            <button type="button" className="btn btn-primary" autoFocus onClick={() => dialog.current.close()}>닫기</button>
          </div>
        </>
      ) : (
        <>
          <p>운영자가 확인하고, 문제가 있으면 숨겨요. 누가 신고했는지는 쓴 사람에게 알리지 않아요.</p>
          <form onSubmit={submit} noValidate>
            <fieldset>
              <legend className="sr-only">신고 이유</legend>
              {REPORT_REASONS.map(([value, label]) => (
                <label key={value} className="cm-report-reason">
                  <input
                    type="radio"
                    name="cm-report-reason"
                    value={value}
                    checked={reason === value}
                    onChange={() => {
                      setReason(value)
                      setError('')
                    }}
                  />
                  {label}
                </label>
              ))}
            </fieldset>
            <label htmlFor="cm-report-note" className="cm-report-label">
              자세한 내용 {reason === 'OTHER' ? '(꼭 적어 주세요)' : '(적지 않아도 돼요)'}
            </label>
            <textarea
              id="cm-report-note"
              rows={3}
              maxLength={NOTE_MAX}
              value={note}
              onChange={(e) => {
                setNote(e.target.value)
                setError('')
              }}
              placeholder="어디가 문제인지 알려 주면 빨리 확인할 수 있어요"
            />
            <p className="cm-report-count">{note.length}/{NOTE_MAX}</p>
            {error && <p className="cm-report-error" role="alert">{error}</p>}
            <div className="cm-report-buttons">
              <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => dialog.current.close()}>취소</button>
              <button type="submit" className="btn btn-primary" disabled={busy}>{busy ? '보내는 중…' : '신고하기'}</button>
            </div>
          </form>
        </>
      )}
    </dialog>
  )
}

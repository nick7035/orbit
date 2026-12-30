import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../../api.js'
import { askConfirm } from '../../components/AskDialog.jsx'
import Icon from '../../components/Icon.jsx'
import Modal from '../../components/Modal.jsx'
import { DISCARD } from '../../unsaved.jsx'
import { draftText } from './draftText.js'

const STYLES = [
  { key: 'SUBMIT', label: '제출용', hint: '과제·보고서에 붙일 담담한 글' },
  { key: 'PORTFOLIO', label: '포트폴리오용', hint: '맡은 일이 잘 보이는 소개 글' },
]

/**
 * 내가 한 일 글로 정리. 본인 활동만 쓰고, 버튼을 누를 때만 AI 를 불러요 (창을 여는 것만으로는 부르지 않아요).
 * 결과는 저장하지 않아요: 여기서 고친 뒤 복사하거나 내려받아요.
 */
export default function WriteDialog({ teamId, teamName, days, periodText, onClose }) {
  const [style, setStyle] = useState('SUBMIT')
  const [result, setResult] = useState(null)
  const [text, setText] = useState('')
  const [made, setMade] = useState('') // AI 가 준 그대로 (고쳤는지 보려고)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [copied, setCopied] = useState(false)
  const edited = result != null && text !== made

  const working = useRef(false) // 만드는 중이거나 확인 창이 떠 있어요 (연타 막기)
  const alive = useRef(true)
  useEffect(() => {
    alive.current = true
    return () => { alive.current = false }
  }, [])

  /** 직접 고친 글은 어디에도 저장되지 않아서 닫기 전에 물어봐요 */
  const close = async () => {
    if (working.current) return
    if (!edited) return onClose()
    working.current = true
    const ok = await askConfirm({ ...DISCARD, title: '고친 글을 버릴까요?', description: '이 글은 저장되지 않아요. 남기려면 복사하거나 내려받아 주세요.' })
    working.current = false
    if (ok) onClose()
  }

  const write = async () => {
    if (working.current) return
    working.current = true
    setBusy(true)
    setError('')
    setCopied(false)
    try {
      const r = await api(`/api/teams/${teamId}/contribution/write`, { method: 'POST', body: JSON.stringify({ days, style }) })
      if (!alive.current) return
      const draft = draftText(r.sections)
      setResult(r)
      setMade(draft)
      setText(draft)
    } catch (e) {
      setError(e.message)
    } finally {
      working.current = false
      setBusy(false)
    }
  }

  const copy = async () => {
    try {
      await navigator.clipboard.writeText(text)
      setCopied(true)
    } catch {
      setError('복사하지 못했어요. 글을 직접 골라 복사해 주세요')
    }
  }

  const download = () => {
    const a = document.createElement('a')
    a.href = URL.createObjectURL(new Blob(['\uFEFF' + text.replaceAll('\n', '\r\n')], { type: 'text/plain;charset=utf-8' }))
    a.download = `내가_한_일_${teamName}.txt`
    document.body.appendChild(a)
    a.click()
    a.remove()
    setTimeout(() => URL.revokeObjectURL(a.href), 1000)
  }

  return (
    <Modal title="내가 한 일 글로 정리" onClose={close} width={720}
      footer={result && (
        <>
          <button type="button" className="btn btn-surface" disabled={busy || !text.trim()} onClick={download}><Icon name="download" size={14} /> 내려받기</button>
          <button type="button" className="btn btn-primary" disabled={busy || !text.trim()} onClick={copy}>{copied ? '복사했어요' : '복사'}</button>
        </>
      )}>
      <div className="cg-write">
        <p className="muted small">{periodText} · 내 활동만 모아 비슷한 일끼리 묶어요. 점수나 다른 팀원과의 비교는 넣지 않아요.</p>
        <div className="cg-write-row">
          <div className="seg" role="group" aria-label="글 종류">
            {STYLES.map((s) => (
              <button key={s.key} type="button" className="seg-btn" aria-selected={style === s.key} aria-pressed={style === s.key} title={s.hint}
                disabled={busy} onClick={() => setStyle(s.key)}>{s.label}</button>
            ))}
          </div>
          <button type="button" className={`btn btn-sm ${result ? 'btn-surface' : 'btn-primary'}`} disabled={busy} onClick={write}>
            <Icon name="edit" size={14} /> {busy ? '쓰는 중…' : result ? '다시 만들기' : '글 만들기'}
          </button>
          {edited && !busy && <span className="muted small">다시 만들면 고친 내용이 사라져요</span>}
        </div>
        {error && <p className="error-banner" role="alert">{error}</p>}
        {result && (
          <>
            <textarea aria-label="정리한 글" value={text} disabled={busy} rows={12} onChange={(e) => { setText(e.target.value); setCopied(false) }} />
            <p className="muted small">
              활동 {result.used}개로 썼어요{result.truncated && ' (많아서 최근 것만 썼어요)'}. AI 가 쓴 초안이니 사실과 맞는지 확인하고 고쳐 주세요.
            </p>
            <details className="cg-write-src">
              <summary>근거가 된 활동 보기</summary>
              {result.sections.map((s, i) => (
                <div key={i}>
                  <b>{s.title}</b>
                  <ul>
                    {s.sources.map((a, n) => (
                      <li key={n}>
                        {a.taskId != null
                          ? <Link to={`/teams/${teamId}/board?task=${a.taskId}`} target="_blank" rel="noreferrer"><span className="num">#{a.taskNumber}</span> {a.fileName ?? a.refTitle ?? a.taskTitle}</Link>
                          : a.fileName ?? a.refTitle}
                      </li>
                    ))}
                  </ul>
                </div>
              ))}
            </details>
          </>
        )}
      </div>
    </Modal>
  )
}

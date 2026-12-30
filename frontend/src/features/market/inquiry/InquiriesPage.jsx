import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useLocation, useSearchParams } from 'react-router-dom'
import { get, post } from '../../../api.js'
import { useLoginUser } from '../../../auth.js'
import Icon from '../../../components/Icon.jsx'
import { formatFull } from '../../../format.js'
import { subscribe } from '../../../realtime.js'
import { useKept } from '../common/kept.js'
import MarketShell from '../common/layout.jsx'
import { ErrorBanner } from '../common/parts.jsx'
import { isStudioPath } from '../common/studioPaths.js'
import InquiryPhotos from './InquiryPhotos.jsx'
import PhotoField from './PhotoField.jsx'
import { INQUIRY_CATEGORIES, inquiryLabel, inquiryState } from './inquiryText.js'
import './inquiry.css'

const EMPTY = { category: '', title: '', body: '', images: [] }
const MAX_BODY = 2000

/**
 * 문의 사항 (/market/inquiries 마켓 · /studio/inquiries 전문가). 두 메뉴에서 같은 화면을 봐요.
 *   문의하기: 종류 → 제목 → 내용 → 사진(선택) → 보내기
 *   내 문의: 보낸 문의와 답변. 안 읽은 답변이 있으면 이 칸부터 열리고, 펼치면 읽음이 돼요
 * 답변 알림을 누르면 ?id= 로 들어와서 그 문의가 바로 펼쳐져요.
 */
export default function InquiriesPage() {
  const userId = useLoginUser()?.id
  const [params, setParams] = useSearchParams()
  const { pathname } = useLocation()
  const [rows, setRows] = useKept('inquiries')
  const [error, setError] = useState('')
  const [form, setForm] = useState(EMPTY)
  const [sent, setSent] = useState(false)
  const opened = Number(params.get('id')) || null
  const unread = rows?.filter((r) => r.unread).length ?? 0
  const asked = params.get('tab')
  // 처음 들어왔을 때 안 읽은 답변이 있으면 "내 문의" 부터. 그 뒤로는 고른 칸을 그대로 둬요
  const firstOf = (list) => (list.some((x) => x.unread) ? 'mine' : 'write')
  const [first, setFirst] = useState(() => rows && firstOf(rows))
  const fetched = useRef(false) // 아까 본 목록으로 시작했으면, 새로 받은 첫 목록으로 한 번 더 정해요
  const tab = asked ?? (opened ? 'mine' : first)

  const load = useCallback(() => (
    get('/api/market/inquiries').then((r) => {
      setRows(r)
      const settled = fetched.current
      fetched.current = true
      setFirst((cur) => (settled && cur) || firstOf(r))
      setError('')
    }).catch((e) => {
      setError(e.message)
      setFirst((cur) => cur ?? 'write')
    })
  ), [setRows])
  useEffect(() => { load() }, [load, userId])
  useEffect(() => subscribe('/user/queue/market', (ev) => { if (ev.type === 'INQUIRY') load() }), [load])

  const go = (next) => setParams({ tab: next }, { replace: true })
  const toggle = (id) => setParams(opened === id ? { tab: 'mine' } : { tab: 'mine', id: String(id) }, { replace: true })

  // 펼친 문의에 안 읽은 답변이 있으면 읽음으로. 메뉴의 빨간 숫자도 다시 세요
  const openRow = rows?.find((r) => r.id === opened)
  const toRead = openRow?.unread ? openRow.id : null
  useEffect(() => {
    if (!toRead) return
    post(`/api/market/inquiries/${toRead}/read`).then(() => {
      setRows((cur) => cur?.map((r) => (r.id === toRead ? { ...r, unread: false } : r)))
      window.dispatchEvent(new Event('market:counts'))
    }).catch(() => {})
  }, [toRead, setRows])

  const again = (r) => {
    setForm({ ...EMPTY, category: r.category, title: `[추가 문의] ${r.title}`.slice(0, 100) })
    go('write')
    window.scrollTo({ top: 0 })
  }

  return (
    <MarketShell title="문의 사항" description="궁금하거나 불편한 점을 관리자에게 보내 주세요. 답변이 오면 메뉴에 빨간 숫자로 알려 드려요.">
      <div className="iq-tabs" role="tablist" aria-label="문의 사항">
        <button type="button" role="tab" aria-selected={tab === 'write'} onClick={() => go('write')}>문의하기</button>
        <button type="button" role="tab" aria-selected={tab === 'mine'} onClick={() => go('mine')}>
          내 문의{rows?.length > 0 && <span className="num">{rows.length}</span>}
          {unread > 0 && <em className="mk-gnb-badge is-alert num" aria-label={`새 답변 ${unread}개`}>{unread}</em>}
        </button>
      </div>
      <ErrorBanner error={error} />
      {!tab && <p className="muted mk-wait">불러오는 중…</p>}

      {tab === 'write' && (
        <InquiryForm form={form} setForm={setForm} role={isStudioPath(pathname) ? 'WORKER' : 'CLIENT'}
          onSent={() => {
            setForm(EMPTY)
            setSent(true)
            load()
            go('mine')
            window.scrollTo({ top: 0 })
          }} onEdit={() => setSent(false)} />
      )}

      {tab === 'mine' && (
        <>
          {sent && <p className="iq-sent" role="status">문의를 보냈어요. 관리자가 답변하면 여기와 알림으로 알려 드려요.</p>}
          {!rows && !error && <p className="muted mk-wait">불러오는 중…</p>}
          {rows?.length === 0 && <div className="mk-empty">아직 보낸 문의가 없어요.</div>}
          {rows?.length > 0 && (
            <ul className="sheet iq-list">
              {rows.map((r) => <Row key={r.id} r={r} open={r.id === opened} onToggle={() => toggle(r.id)} onAgain={() => again(r)} />)}
            </ul>
          )}
        </>
      )}
    </MarketShell>
  )
}

function Row({ r, open, onToggle, onAgain }) {
  const [label, tone] = inquiryState(r)
  return (
    <li>
      <button type="button" className="iq-row" aria-expanded={open} onClick={onToggle}>
        <span>
          <strong>{r.title}{r.unread && <i className="iq-new">새 답변</i>}</strong>
          <small>{r.contract ? r.contract.title : inquiryLabel(r.category)} · {formatFull(r.createdAt)}</small>
        </span>
        <span className={`pill ${tone}`}>{label}</span>
        <Icon name="chevronDown" size={16} />
      </button>
      {open && (
        <div className="iq-body">
          {r.contract && (
            <p className="iq-from">
              <Link to={`/contracts/${r.contract.contractId}`}>{r.contract.title}</Link>{r.contract.step && ` · ${r.contract.step}`}
              {r.contract.held && <small>해결될 때까지 자동 확정이 멈춰 있어요. 해결됐으면 외주 화면에서 알려 주세요.</small>}
            </p>
          )}
          <p>{r.body}</p>
          {r.images.length > 0 && <div className="iq-photos"><InquiryPhotos urls={r.images} /></div>}
          {r.answer ? (
            <div className="iq-answer">
              <b>관리자 답변</b> <span className="muted small">{formatFull(r.answeredAt)}</span>
              <p>{r.answer}</p>
              <button type="button" className="btn btn-secondary btn-sm" onClick={onAgain}>추가로 문의하기</button>
            </div>
          ) : <p className="muted small">{r.contract?.solved ? '해결됐다고 알려 주셔서 끝난 문의예요.' : '관리자가 확인하고 있어요.'}</p>}
        </div>
      )}
    </li>
  )
}

function InquiryForm({ form, setForm, role, onSent, onEdit }) {
  const [uploading, setUploading] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const set = (patch) => {
    onEdit()
    setForm((f) => ({ ...f, ...patch }))
  }
  const hint = INQUIRY_CATEGORIES.find((c) => c.value === form.category)?.hint
  const ready = form.category && form.title.trim() && form.body.trim()

  const submit = async (e) => {
    e.preventDefault()
    if (!ready || busy || uploading) return
    setBusy(true)
    setError('')
    try {
      await post('/api/market/inquiries', { role, ...form })
      onSent()
    } catch (err) {
      setError(err.message)
      setBusy(false)
    }
  }

  return (
    <form className="sheet iq-form" onSubmit={submit}>
      <fieldset>
        <legend>무엇에 대한 문의인가요?</legend>
        <div className="iq-cats">
          {INQUIRY_CATEGORIES.map((c) => (
            <label key={c.value} className={form.category === c.value ? 'is-on' : undefined}>
              <input type="radio" name="inquiry-category" checked={form.category === c.value} onChange={() => set({ category: c.value })} />
              {c.label}
            </label>
          ))}
        </div>
        {hint && <p className="iq-hint" role="status">{hint}</p>}
      </fieldset>
      <label className="field"><span>제목</span>
        <input type="text" value={form.title} maxLength={100} onChange={(e) => set({ title: e.target.value })} placeholder="한 줄로 요약해 주세요" />
      </label>
      <label className="field"><span>내용</span>
        <textarea value={form.body} maxLength={MAX_BODY} rows={8} onChange={(e) => set({ body: e.target.value })} placeholder="언제, 어디에서, 어떤 일이 있었는지 적어 주세요" />
        <small className="muted num iq-count">{form.body.length.toLocaleString()} / {MAX_BODY.toLocaleString()}</small>
      </label>
      <PhotoField images={form.images} onBusy={setUploading} onError={setError}
        onChange={(next) => { onEdit(); setForm((f) => ({ ...f, images: next(f.images) })) }}
        hint="화면 사진이 있으면 더 빨리 확인할 수 있어요. PNG·JPG·GIF·WEBP, 한 장에 5MB 까지" />
      <ErrorBanner error={error} />
      <div className="iq-send">
        <p className="muted small">비밀번호, 카드 번호, 계좌 번호, 주민등록번호는 적지 마세요.</p>
        <button type="submit" className="btn btn-primary" disabled={!ready || busy || uploading}>{busy ? '보내는 중…' : '문의 보내기'}</button>
      </div>
    </form>
  )
}

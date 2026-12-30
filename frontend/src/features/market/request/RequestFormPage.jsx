import { useEffect, useRef, useState } from 'react'
import { useLocation, useNavigate, useParams } from 'react-router-dom'
import { del, get, post, put, upload } from '../../../api.js'
import { useLoginUser } from '../../../auth.js'
import { formatBytes, formatDay } from '../../../format.js'
import { BUDGET_TYPES, CATEGORIES, SCOPES } from '../common/codes.js'
import MarketShell, { RequestCover } from '../common/layout.jsx'
import { ErrorBanner } from '../common/parts.jsx'
import ImageUpload from '../common/ImageUpload.jsx'
import { AiCheckPanel } from '../common/AiParts.jsx'
import { isImage, SavedImageThumb } from '../common/AttachmentThumbs.jsx'
import MoneyInput from '../common/MoneyInput.jsx'
import MoneyAdd from '../common/MoneyAdd.jsx'
import DatePicker from '../common/DatePicker.jsx'
import BudgetHint from './BudgetHint.jsx'
import RequestChat from './RequestChat.jsx'
import BriefFields from './BriefFields.jsx'
import FilePick from './FilePick.jsx'
import { tidyBrief } from './brief.js'
import { clearRequestDraft, loadRequestDraft, saveRequestDraft } from './requestDraft.js'
import { askMarketLogin } from '../terms/MarketLoginAsk.jsx'
import Icon from '../../../components/Icon.jsx'
import { askConfirm, showAlert } from '../../../components/AskDialog.jsx'

/** 오늘부터 n일 뒤 (YYYY-MM-DD, 내 시간대) */
const daysLater = (n) => {
  const d = new Date(); d.setDate(d.getDate() + n)
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}
const RECRUIT_PRESETS = [7, 14, 30]
const WORK_PRESETS = [[7, '1주'], [14, '2주'], [30, '한 달']]

const EMPTY = {
  category: 'DEV_WEB', title: '', description: '', deliverables: [''],
  recruitUntil: '', workDays: '', // 모집 마감일(비우면 전문가를 고를 때까지, 30일 뒤 알아서 끝나요) · 희망 작업 기간(비우면 협의)
  budgetType: 'RANGE', budgetMin: '', budgetMax: '', scope: 'ALL', coverUrl: '',
  brief: [], skills: [], // 자세한 질문에 답한 것 (brief.js) 과 고른 기술
}

/**
 * 예산 최소를 바꾸면 최대도 일단 같은 금액으로 채워요. 최대를 따로 올려 적었으면 그대로 두고, 최소보다 작아질 때만 맞춰요.
 */
const withMin = (f, min) => {
  const follow = f.budgetMax === '' || String(f.budgetMax) === String(f.budgetMin) || Number(f.budgetMax) < Number(min)
  return { ...f, budgetMin: min, budgetMax: follow ? min : f.budgetMax }
}

const STEPS = [
  { label: '무엇을 맡기나요', hint: '제목과 설명' },
  { label: '조건', hint: '예산·기간·견적 받을 대상' },
  { label: '더하기', hint: '작업물·자료·사진 (선택)' },
]

/** 일 맡기기 (/market/requests/new) · 고치기 (/market/requests/:id/edit) */
export default function RequestFormPage() {
  const { requestId } = useParams()
  return <RequestForm key={requestId ?? 'new'} requestId={requestId} /> // 고치기 ↔ 새로 올리기를 오갈 때 내용을 비워요
}

function RequestForm({ requestId }) {
  const editing = !!requestId
  const navigate = useNavigate()
  // 전문가 프로필의 "의뢰 맡기기" 로 들어오면 그 전문가에게만 보내는 의뢰로 시작해요 (받을 대상은 바꿀 수 있어요)
  const inviteFrom = useLocation().state?.inviteProfile
  const guest = !useLoginUser() // 로그인하지 않아도 쓸 수 있고, 올릴 때 로그인해요
  // 쓰던 글 이어 쓰기. 다른 전문가에게 맡기러 들어왔으면 그 글은 꺼내지 않아요
  const [draft] = useState(() => {
    const d = editing ? null : loadRequestDraft()
    return d?.form && (!inviteFrom || d.direct?.some((p) => p.id === inviteFrom.id)) ? d : null
  })
  const [resumed, setResumed] = useState(!!draft)
  const [form, setForm] = useState(() => (draft ? { ...EMPTY, ...draft.form } : !editing && inviteFrom ? { ...EMPTY, scope: 'INVITED_ONLY' } : EMPTY))
  const [direct, setDirect] = useState(() => draft?.direct ?? (!editing && inviteFrom ? [inviteFrom] : [])) // 콕 집어 보내는 전문가 (ProfileBrief[]). 보통 의뢰는 비어 있어요
  const [attachments, setAttachments] = useState([]) // 이미 올린 것 (고칠 때)
  const [files, setFiles] = useState([]) // 새로 올릴 것
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [step, setStep] = useState(draft?.step ?? 0)
  const [forbidden, setForbidden] = useState(false)
  const [bad, setBad] = useState(null) // 고쳐야 다음으로 갈 수 있는 칸 { field, text }
  const page = useRef(null)
  const [chat, setChat] = useState(draft ? draft.chat : !editing) // 새 의뢰는 질문에 답하면서 시작해요. 고칠 때는 양식으로
  const [talk, setTalk] = useState(draft?.talk ?? null) // 질문에 답한 것 { answers, draft }
  const [round, setRound] = useState(0) // 처음부터 다시 쓸 때 질문 화면을 새로 만들어요

  // 쓰는 대로 이 브라우저에 저장해요 (파일은 빼고). 올리면 지워요
  const posted = useRef(false)
  const started = chat ? talk?.answers?.category !== undefined : !!(form.title.trim() || form.description.trim() || form.brief.length)
  useEffect(() => {
    if (editing || !started || posted.current) return
    saveRequestDraft({ chat, form, talk, direct, step })
  }, [editing, started, chat, form, talk, direct, step])
  const startOver = () => {
    clearRequestDraft()
    setForm(direct.length ? { ...EMPTY, scope: 'INVITED_ONLY' } : EMPTY)
    setTalk(null); setFiles([]); setStep(0); setChat(true); setResumed(false); setError(''); setRound((n) => n + 1)
  }

  /** 질문 화면의 "다시 쓰기": 버튼이 크고 "이대로 올리기" 옆에도 있어서, 쓰던 글을 지우기 전에 한 번 물어봐요 */
  const askStartOver = async () => {
    const ok = await askConfirm({ title: '처음부터 다시 쓸까요?', description: '지금까지 답한 내용과 고른 파일이 모두 지워져요.', confirmText: '다시 쓰기', danger: true })
    if (!ok) return
    startOver()
    window.scrollTo({ top: 0, behavior: 'smooth' })
  }

  useEffect(() => {
    if (!editing) return
    get(`/api/market/requests/${requestId}`)
      .then((d) => {
        // 주소로 남의 의뢰를 고치러 들어오면 폼을 채우지 않아요 (저장도 서버가 막지만 헷갈리지 않게)
        if (!d.mine) {
          setError('내 의뢰만 고칠 수 있어요')
          setForbidden(true)
          return
        }
        const s = d.summary
        // 모집 중이 아니면 저장이 안 되니 다 적기 전에 알려 줘요
        if (s.status !== 'OPEN') {
          setError('견적을 받는 중인 의뢰만 고칠 수 있어요')
          setForbidden(true)
          return
        }
        setForm({
          category: s.category ?? '', title: s.title, description: d.description,
          recruitUntil: s.recruitAuto ? '' : s.recruitUntil ?? '', workDays: s.workDays ?? '',
          deliverables: s.deliverables.length ? s.deliverables : [''], budgetType: s.budgetType,
          budgetMin: s.budgetMin ?? '', budgetMax: s.budgetMax ?? '', scope: s.scope, coverUrl: s.coverUrl ?? '',
          brief: s.brief ?? [], skills: s.skills ?? [],
        })
        setDirect(s.scope === 'INVITED_ONLY' ? d.invites : [])
        setAttachments(d.attachments)
      })
      .catch((e) => setError(e.message))
  }, [editing, requestId])

  // 막힌 칸으로 화면을 옮기고 바로 고칠 수 있게 커서를 둬요. 고치기 시작하면 안내는 사라져요
  useEffect(() => {
    if (!bad) return
    const box = page.current?.querySelector(`[data-field="${bad.field}"]`)
    if (!box) return
    const still = window.matchMedia('(prefers-reduced-motion: reduce)').matches
    box.scrollIntoView({ block: 'center', behavior: still ? 'auto' : 'smooth' })
    box.querySelector('input, textarea')?.focus({ preventScroll: true })
  }, [bad])
  useEffect(() => setBad(null), [form])
  const badge = (field) => (bad?.field === field ? <p className="rq-bad" id="rq-bad" role="alert"><Icon name="info" size={15} />{bad.text}</p> : null)
  const mark = (field) => (bad?.field === field ? { 'aria-invalid': true, 'aria-describedby': 'rq-bad' } : null)
  const box = (field) => ({ 'data-field': field, className: `field${bad?.field === field ? ' is-bad' : ''}` })

  const set = (k) => (e) => setForm({ ...form, [k]: e.target.value })

  /** 단계마다 꼭 필요한 것만 확인해요. 고칠 곳이 있으면 { field: 어느 칸, text: 이유 }, 없으면 null */
  const problem = (n, form) => {
    if (n === 0) {
      if (!form.title.trim()) return { field: 'title', text: '제목을 적어 주세요' }
      if (!form.description.trim()) return { field: 'description', text: '무엇을 맡기고 싶은지 설명을 적어 주세요' }
    }
    if (n === 1) {
      // 금액은 1,000원 ~ 10억 원의 정수만 (음수·소수점·아주 큰 수는 서버에서 막히기 전에 여기서)
      const bad = (v) => v !== '' && v != null && !(Number.isInteger(Number(v)) && Number(v) >= 1000 && Number(v) <= 1_000_000_000)
      const range = form.budgetType === 'RANGE'
      for (const field of form.budgetType === 'QUOTE' ? [] : range ? ['budgetMin', 'budgetMax'] : ['budgetMin']) {
        if (form[field] === '' || form[field] == null) return { field, text: range ? `${field === 'budgetMin' ? '최소' : '최대'} 금액을 적어 주세요` : '금액을 적어 주세요' }
        if (bad(form[field])) return { field, text: '금액은 1,000원 ~ 10억 원 사이로 적어 주세요' }
      }
      if (range && Number(form.budgetMin) > Number(form.budgetMax)) return { field: 'budgetMax', text: '최대 금액이 최소보다 작아요' }
      if (form.recruitUntil && form.recruitUntil < daysLater(0)) return { field: 'recruitUntil', text: '견적 마감일이 지났어요. 오늘 이후로 다시 골라 주세요' }
      if (form.recruitUntil > daysLater(60)) return { field: 'recruitUntil', text: '견적 받는 기간은 60일까지 정할 수 있어요' }
      if (form.workDays !== '' && !(Number.isInteger(Number(form.workDays)) && Number(form.workDays) >= 1 && Number(form.workDays) <= 365)) {
        return { field: 'workDays', text: '희망 작업 기간은 1 ~ 365일로 적어 주세요' }
      }
    }
    return null
  }
  const goNext = () => {
    const m = problem(step, form)
    setError('')
    setBad(m)
    if (!m) setStep(step + 1)
  }
  const goTo = (n) => {
    if (n <= step) { setError(''); setBad(null); setStep(n); return }
    for (let i = step; i < n; i++) {
      const m = problem(i, form)
      if (m) { setError(''); setBad(m); setStep(i); return }
    }
    setError('')
    setBad(null)
    setStep(n)
  }

  const submitting = useRef(false)
  const submit = (e) => {
    e.preventDefault()
    // 등록은 "등록하기"(고칠 때는 "저장"·"지금 저장") 버튼을 직접 눌렀을 때만 해요.
    // 입력 칸에서 Enter 를 눌렀거나 "다음" 을 누른 클릭이 이어져 들어온 제출은 다음 단계로만 넘겨요
    const byButton = e.nativeEvent?.submitter?.dataset?.save === '1'
    if (!byButton || (!editing && step < STEPS.length - 1)) {
      if (step < STEPS.length - 1) goNext()
      return
    }
    save(form)
  }

  /** 의뢰 저장 (양식의 등록하기 · 질문으로 쓴 글의 "이대로 올리기") */
  const save = async (form) => {
    if (submitting.current) return // 등록을 두 번 눌러도 의뢰는 하나만
    for (let i = 0; i < 2; i++) {
      const m = problem(i, form)
      if (m) { if (chat) setError(m.text); else { setError(''); setBad(m); setStep(i) } return }
    }
    if (guest) {
      // 쓴 글은 저장해 뒀으니 로그인하고 돌아오면 이어서 올려요
      saveRequestDraft({ chat, form, talk, direct, step })
      askMarketLogin('/market/requests/new')
      return
    }
    submitting.current = true
    setBusy(true)
    setError('')
    const body = {
      ...form,
      ...tidyBrief(form.category, form.brief, form.skills), // 분야를 바꿨으면 그 분야의 답만
      recruitUntil: form.recruitUntil || null,
      workDays: form.workDays === '' ? null : Number(form.workDays),
      deliverables: form.deliverables.filter((d) => d.trim()),
      budgetMin: form.budgetType === 'QUOTE' || form.budgetMin === '' ? null : Number(form.budgetMin),
      budgetMax: form.budgetType !== 'RANGE' || form.budgetMax === '' ? null : Number(form.budgetMax),
      inviteProfileIds: form.scope === 'INVITED_ONLY' ? direct.map((p) => p.id) : [],
    }
    try {
      const saved = editing
        ? await put(`/api/market/requests/${requestId}`, body)
        : await post('/api/market/requests', body)
      const id = saved.summary.id
      if (!editing) { posted.current = true; clearRequestDraft() }
      // 의뢰는 이미 저장됐어요. 파일 하나가 실패해도 다시 저장(중복 의뢰)하지 않게 알려만 줘요
      const failed = []
      for (const f of files) {
        try {
          await upload(`/api/market/requests/${id}/attachments`, f).promise
        } catch (upErr) {
          failed.push(`${f.name}: ${upErr.message}`)
        }
      }
      if (failed.length) await showAlert({ title: '파일을 올리지 못했어요', description: ['의뢰는 저장했지만 파일을 올리지 못했어요.', ...failed].join('\n') })
      navigate(`/market/requests/${id}`, { state: editing ? null : { justPosted: true } })
    } catch (err) {
      setError(err.message)
      setBusy(false)
      submitting.current = false
    }
  }

  const removeAttachment = async (a) => {
    try {
      await del(`/api/market/requests/attachments/${a.id}`)
      setAttachments((list) => list.filter((x) => x.id !== a.id))
    } catch (err) {
      setError(err.message)
    }
  }

  const preview = {
    category: form.category, title: form.title || '의뢰 제목이 여기에 보여요', scope: form.scope,
    budgetType: form.budgetType, budgetMin: form.budgetMin === '' ? null : Number(form.budgetMin),
    budgetMax: form.budgetMax === '' ? null : Number(form.budgetMax),
    deliverables: form.deliverables.filter((d) => d.trim()), coverUrl: form.coverUrl || null,
  }
  const last = step === STEPS.length - 1
  const directOnly = !editing && direct.length > 0 && form.scope === 'INVITED_ONLY'
  // "○○에게만" 은 그 전문가의 프로필에서 들어왔을 때만 고를 수 있어요
  const directName = direct.length > 1 ? `${direct[0].name} 외 ${direct.length - 1}곳` : direct[0]?.name
  const scopes = SCOPES.filter((sc) => sc.value !== 'INVITED_ONLY' || direct.length > 0)
    .map((sc) => (sc.value === 'INVITED_ONLY' ? { ...sc, label: `${directName}에게만`, hint: '이 전문가만 의뢰를 보고 견적을 보낼 수 있어요' } : sc))
  const draftLine = !editing && started && (
    <p className="rq-draft">
      {resumed ? '쓰던 글을 이어서 보여 드려요. 쓰는 대로 저장돼요.' : '쓰는 대로 저장돼요. 나갔다 와도 이어서 쓸 수 있어요.'}
      {!chat && <button type="button" disabled={busy} onClick={startOver}>처음부터 쓰기</button>}
    </p>
  )
  if (chat) {
    return (
      <MarketShell title="일 맡기기" description="몇 가지만 답해 주시면 의뢰 글을 정리해 드려요. 올리기 전에 고칠 수 있어요.">
        {directOnly && <p className="ok-banner small">{directName}에게만 보이는 의뢰로 써요.</p>}
        {draftLine}
        <ErrorBanner error={error} />
        <RequestChat key={round} busy={busy} saved={talk} onChange={setTalk} files={files} onFiles={setFiles}
          onSave={() => saveRequestDraft({ chat, form, talk, direct, step })} onRestart={askStartOver}
          onWrite={(values) => { setForm((f) => ({ ...f, ...values })); setError(''); setChat(false); window.scrollTo(0, 0) }}
          onPost={(values) => { const next = { ...form, ...values }; setForm(next); save(next) }} />
      </MarketShell>
    )
  }
  return (
    <MarketShell
      title={editing ? '의뢰 고치기' : '일 맡기기'}
      description="제목·설명·예산만 적어도 올릴 수 있어요. 나머지는 천천히 채워도 괜찮아요."
      actions={!editing && !form.title && !form.description ? <button type="button" className="btn btn-surface" onClick={() => { setError(''); setChat(true) }}>질문에 답하면서 쓰기</button> : null}
    >
      {draftLine}
      <form className="mk-split" onSubmit={submit} ref={page} noValidate>
        <div className="mk-steps" style={{ gap: 18 }}>
          <section className="flow sheet" aria-label="의뢰 올리는 순서">
            <ol className="flow-steps">
              {STEPS.map((st, i) => (
                <li key={st.label} className={`flow-step is-${i < step ? 'done' : i === step ? 'now' : 'todo'}`}
                  aria-current={i === step ? 'step' : undefined}>
                  <button type="button" onClick={() => goTo(i)}
                    style={{ all: 'unset', cursor: 'pointer', display: 'flex', flexDirection: 'column', alignItems: 'center', gap: 4 }}>
                    <span className="flow-dot">{i < step ? '✓' : i + 1}</span>
                    <span className="flow-label">{st.label}</span>
                  </button>
                </li>
              ))}
            </ol>
          </section>
          <ErrorBanner error={error} />
          {directOnly && (
            <p className="ok-banner small">{directName}에게만 보이는 의뢰로 써요. 다른 전문가의 견적도 받고 싶으면 '조건' 단계에서 견적 받을 대상을 바꿔 주세요.</p>
          )}

          {step === 0 && (
            <section className="sheet form" style={{ margin: 0 }}>
              <h2>무엇을 맡기고 싶으세요?</h2>
              <label {...box('title')}><span>제목</span>
                <input {...mark('title')} value={form.title} onChange={set('title')} maxLength={200} autoFocus placeholder="의뢰 제목" />
                {badge('title')}
              </label>
              <label className="field"><span>분야</span>
                <select value={form.category} onChange={set('category')}>
                  {CATEGORIES.map((c) => <option key={c.value} value={c.value}>{c.label}</option>)}
                  <option value="">기타</option>
                </select>
              </label>
              <label {...box('description')}><span>설명</span>
                <textarea {...mark('description')} value={form.description} onChange={set('description')} rows={9}
                  placeholder="만들고 싶은 것과 꼭 필요한 기능을 편하게 적어 주세요. 자세할수록 딱 맞는 견적이 와요" />
                {badge('description')}
              </label>
              {!guest && <AiCheckPanel form={{ ...form, deliverables: form.deliverables.filter((x) => x.trim()) }}
                onAdd={(text) => setForm((f) => ({ ...f, description: `${f.description.trimEnd()}\n${text}`.trimStart() }))} />}
            </section>
          )}
          {step === 0 && (
            <section className="sheet form" style={{ margin: 0 }}>
              <h2>조금 더 알려 주세요 <span className="muted small">(선택)</span></h2>
              <BriefFields category={form.category} brief={form.brief} skills={form.skills}
                onBrief={(brief) => setForm((f) => ({ ...f, brief }))} onSkills={(skills) => setForm((f) => ({ ...f, skills }))} />
            </section>
          )}

          {step === 1 && (
            <>
              <section className="sheet form" style={{ margin: 0 }}>
                <h2>예산</h2>
                <div className="seg">
                  {BUDGET_TYPES.map((b) => (
                    <button key={b.value} type="button" className={`seg-btn${form.budgetType === b.value ? ' is-on' : ''}`}
                      onClick={() => setForm({ ...form, budgetType: b.value })}>{b.label}</button>
                  ))}
                </div>
                {form.budgetType === 'FIXED' && (
                  <div>
                    <label {...box('budgetMin')}><span>금액 (원)</span>
                      <MoneyInput {...mark('budgetMin')} value={form.budgetMin} onChange={set('budgetMin')} />
                      {badge('budgetMin')}
                    </label>
                    <MoneyAdd label="금액" value={form.budgetMin} onChange={(v) => setForm((f) => ({ ...f, budgetMin: v }))} />
                  </div>
                )}
                {form.budgetType === 'RANGE' && (
                  <div className="mk-grid2">
                    <div>
                      <label {...box('budgetMin')}><span>최소 (원)</span>
                        <MoneyInput {...mark('budgetMin')} value={form.budgetMin} onChange={(e) => setForm((f) => withMin(f, e.target.value))} />
                        {badge('budgetMin')}
                      </label>
                      <MoneyAdd label="최소" value={form.budgetMin} onChange={(v) => setForm((f) => withMin(f, v))} />
                    </div>
                    <div>
                      <label {...box('budgetMax')}><span>최대 (원)</span>
                        <MoneyInput {...mark('budgetMax')} value={form.budgetMax} onChange={set('budgetMax')} />
                        {badge('budgetMax')}
                      </label>
                      <MoneyAdd label="최대" value={form.budgetMax} from={form.budgetMin} onChange={(v) => setForm((f) => ({ ...f, budgetMax: v }))} />
                    </div>
                  </div>
                )}
                {form.budgetType === 'QUOTE' && <p className="hint muted">전문가가 금액을 적어 견적을 보내요.</p>}
                <BudgetHint category={form.category} budgetType={form.budgetType} budgetMin={form.budgetMin} budgetMax={form.budgetMax}
                  onUse={(lo, hi) => setForm((f) => ({ ...f, budgetType: 'RANGE', budgetMin: lo, budgetMax: hi }))}
                  onUseFixed={(n) => setForm((f) => ({ ...f, budgetMin: n }))}
                  onUseDays={(d) => setForm((f) => ({ ...f, workDays: d }))} />
              </section>
              <section className="sheet form" style={{ margin: 0 }}>
                <h2>기간</h2>
                <div {...box('recruitUntil')}>
                  <span>언제까지 견적을 받을까요?</span>
                  <div className="rq-presets" role="group" aria-label="견적 받는 기간">
                    <button type="button" className={`mk-fchip${form.recruitUntil ? '' : ' is-on'}`} aria-pressed={!form.recruitUntil}
                      onClick={() => setForm({ ...form, recruitUntil: '' })}>전문가를 고를 때까지</button>
                    <button type="button" className={`mk-fchip${form.recruitUntil ? ' is-on' : ''}`} aria-pressed={!!form.recruitUntil}
                      onClick={() => !form.recruitUntil && setForm({ ...form, recruitUntil: daysLater(7) })}>마감일 정하기</button>
                  </div>
                  {form.recruitUntil && (
                    <div className="rq-presets" role="group" aria-label="견적 마감일">
                      {RECRUIT_PRESETS.map((n) => (
                        <button key={n} type="button" className={`mk-fchip${form.recruitUntil === daysLater(n) ? ' is-on' : ''}`}
                          aria-pressed={form.recruitUntil === daysLater(n)} onClick={() => setForm({ ...form, recruitUntil: daysLater(n) })}>{n}일</button>
                      ))}
                      <DatePicker label="견적 마감일" value={form.recruitUntil} min={daysLater(0)} max={daysLater(60)}
                        active={!RECRUIT_PRESETS.some((n) => form.recruitUntil === daysLater(n))}
                        onChange={(day) => setForm((f) => ({ ...f, recruitUntil: day }))} />
                    </div>
                  )}
                  {badge('recruitUntil')}
                  <span className="muted small">
                    {!form.recruitUntil ? '30일 동안 고르지 않으면 견적 받기가 끝나요. 끝나기 3일 전에 알려 드리고, 더 받을 수 있어요'
                      : form.recruitUntil < daysLater(0) ? '견적 마감일이 지났어요. 새로 골라 주세요'
                      : `${formatDay(form.recruitUntil)}까지 견적을 받아요. 지나면 일거리 찾기에서 내려가고, 받은 견적 중에서 골라요`}
                  </span>
                </div>
                <div {...box('workDays')}>
                  <span>작업은 얼마나 걸리면 좋을까요? <span className="muted small">(선택)</span></span>
                  <div className="rq-presets" role="group" aria-label="희망 작업 기간">
                    <button type="button" className={`mk-fchip${form.workDays === '' ? ' is-on' : ''}`} aria-pressed={form.workDays === ''}
                      onClick={() => setForm({ ...form, workDays: '' })}>협의</button>
                    {WORK_PRESETS.map(([n, label]) => (
                      <button key={n} type="button" className={`mk-fchip${Number(form.workDays) === n ? ' is-on' : ''}`}
                        aria-pressed={Number(form.workDays) === n} onClick={() => setForm({ ...form, workDays: n })}>{label}</button>
                    ))}
                    <label className="rq-days"><input {...mark('workDays')} type="number" min="1" max="365" value={form.workDays} placeholder="직접"
                      aria-label="희망 작업 기간(일)" onChange={set('workDays')} /><span>일</span></label>
                  </div>
                  {badge('workDays')}
                  <span className="muted small">전문가를 골라 외주가 시작된 날부터 세요. 고르는 데 오래 걸려도 작업 기간은 줄지 않아요</span>
                </div>
              </section>
              <section className="sheet form" style={{ margin: 0 }}>
                <h2>누가 견적을 보낼 수 있나요</h2>
                {scopes.map((sc) => (
                  <label key={sc.value} className="check" style={{ alignItems: 'flex-start' }}>
                    <input type="radio" name="scope" checked={form.scope === sc.value} onChange={() => setForm({ ...form, scope: sc.value })} />
                    <span><strong>{sc.label}</strong><br /><span className="muted small">{sc.hint}</span></span>
                  </label>
                ))}
              </section>
            </>
          )}

          {step === 2 && (
            <section className="sheet form" style={{ margin: 0 }}>
              <h2>더 알려 주면 좋아요 <span className="muted small">(모두 선택)</span></h2>
              <div className="field"><span>받고 싶은 작업물</span>
                <div className="mk-grid2">
                  {form.deliverables.map((d, i) => (
                    <div className="row" key={i}>
                      <input className="grow" value={d} placeholder="작업물"
                        onChange={(e) => setForm({ ...form, deliverables: form.deliverables.map((x, j) => (j === i ? e.target.value : x)) })} />
                      <button type="button" className="btn-ghost btn-sm" disabled={form.deliverables.length <= 1}
                        onClick={() => setForm({ ...form, deliverables: form.deliverables.filter((_, j) => j !== i) })}>×</button>
                    </div>
                  ))}
                </div>
                <button type="button" className="btn btn-secondary btn-sm" style={{ alignSelf: 'flex-start' }}
                  onClick={() => setForm({ ...form, deliverables: [...form.deliverables, ''] })}>+ 작업물 추가</button>
              </div>
              {!guest && <div className="field"><span>대표 사진 <em className="muted small">목록과 의뢰 글에 크게 보이는 한 장 · 비우면 분야 색 표지로 보여요</em></span>
                <ImageUpload value={form.coverUrl} onChange={(url) => setForm((f) => ({ ...f, coverUrl: url }))} label="대표 사진 올리기" />
              </div>}
              {!guest && <div className="field"><span>구성 사진 <em className="muted small">참고할 화면이나 예시 · 아래 파일과 합쳐 10개까지 · 한 장에 50MB</em></span>
                {/* 이미 올린 것 (고칠 때) */}
                {attachments.some((a) => isImage(a.mimeType, a.name)) && (
                  <div className="mk-thumbs">
                    {attachments.filter((a) => isImage(a.mimeType, a.name)).map((a) => (
                      <SavedImageThumb key={a.id} attachment={a} onRemove={() => removeAttachment(a)} />
                    ))}
                  </div>
                )}
                <FilePick only="photo" files={files} onChange={setFiles} />
              </div>}
              <div className="field"><span>참고 파일 <em className="muted small">기획서·문서 등 · 파일당 50MB</em></span>
                {attachments.filter((a) => !isImage(a.mimeType, a.name)).map((a) => (
                  <div className="row" key={a.id}>
                    <span className="grow small">{a.name} <span className="muted">{formatBytes(a.sizeBytes)}</span></span>
                    <button type="button" className="btn-ghost btn-sm" onClick={() => removeAttachment(a)}>지우기</button>
                  </div>
                ))}
                <FilePick only="file" files={files} onChange={setFiles} guest={guest} />
              </div>
            </section>
          )}

          <div className="row" style={{ justifyContent: 'space-between' }}>
            <button type="button" className="btn btn-secondary" disabled={busy}
              onClick={() => (step === 0 ? navigate(-1) : goTo(step - 1))}>{step === 0 ? '취소' : '이전'}</button>
            <div className="row">
              {editing && !last && <button key="save-now" type="submit" data-save="1" className="btn btn-secondary" disabled={busy || forbidden}>{busy ? '저장하는 중…' : '지금 저장'}</button>}
              {/* key 를 달리해서 "다음" 버튼이 같은 자리에서 제출 버튼으로 바뀌지 않게 해요 (누른 클릭이 바로 등록으로 이어지던 문제) */}
              {last
                ? <button key="save" type="submit" data-save="1" className="btn btn-primary" disabled={busy || forbidden}>{busy ? '저장하는 중…' : editing ? '저장' : '등록하기'}</button>
                : <button key="next" type="button" className="btn btn-primary" onClick={goNext}>다음</button>}
            </div>
          </div>
        </div>

        <aside className="mk-aside">
          <section className="sheet" style={{ margin: 0 }}>
            <h2>목록에 보일 모습</h2>
            <RequestCover r={preview} />
            <div className="mk-card-text" style={{ marginTop: 12 }}>
              <div className="mk-card-kicker">{CATEGORIES.find((c) => c.value === form.category)?.label ?? '기타'}</div>
              <div className="mk-card-title">{preview.title}</div>
              <div className="mk-card-meta">
                <span>{form.workDays ? `작업 ${form.workDays}일` : '작업 기간 협의'}</span>
                <span>{form.recruitUntil ? `${formatDay(form.recruitUntil)}까지 받아요` : '전문가를 고를 때까지'}</span>
                <span>{scopes.find((x) => x.value === form.scope)?.label}</span>
              </div>
            </div>
          </section>
        </aside>
      </form>
    </MarketShell>
  )
}

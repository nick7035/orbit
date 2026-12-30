import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useSearchParams, useNavigate } from 'react-router-dom'
import { get, post } from '../../../api.js'
import Modal from '../../../components/Modal.jsx'
import { CATEGORIES, INBOX_SOURCE, INBOX_STATUS, REQUEST_STATUS, inboxStatusKey, labelOf, orderStep } from '../common/codes.js'
import { workerMessages } from '../common/studioPaths.js'
import { keep, recall, useKept } from '../common/kept.js'
import MarketShell, { CATEGORY_ITEMS } from '../common/layout.jsx'
import PickMenu from '../common/PickMenu.jsx'
import { CategoryBadge, ErrorBanner, formatDate, ProfileName, StatusBadge, won } from '../common/parts.jsx'
import QuoteFormModal from '../common/QuoteFormModal.jsx'
import { AiAnalysisPanel } from '../common/AiParts.jsx'
import FlowSteps, { inboxFlow } from '../common/FlowSteps.jsx'
import { fetchMyContracts } from '../contract/contractApi.js'
import OrderDecision from '../contract/OrderDecision.jsx'
import { askConfirm } from '../../../components/AskDialog.jsx'
import { menuScope } from '../../../components/AppContextMenu.jsx'

const STATUS_FILTERS = ['', 'NEW', 'QUESTION', 'QUOTED', 'DECLINED', 'ARCHIVED']

/**
 * 의뢰가 어디서 왔는지: 내가 견적을 보낸 것 / 의뢰인이 나를 콕 집어 보낸 것.
 * 같은 목록에 섞여 있어서 위쪽 탭과 칸마다 붙는 표시로 나눠 보여요.
 */
const ORIGINS = [
  { value: '', label: '전체' },
  { value: 'invited', label: '나에게 온 의뢰' },
  { value: 'applied', label: '내가 견적 보낸 의뢰' },
]
function originOf(i) {
  if (i.applicationStatus) return 'applied'
  return 'invited'
}
/** 탭마다 비었을 때 안내 */
const EMPTY = {
  '': '아직 들어온 일이 없어요. 견적을 보내거나, 나에게 온 의뢰나 서비스 주문이 있으면 여기에 모여요.',
  invited: '아직 나에게 온 의뢰가 없어요. 의뢰인이 내 프로필에서 의뢰를 맡기거나 내 서비스를 주문하면 바로 알려 드릴게요.',
  applied: '아직 견적을 보낸 의뢰가 없어요. 일거리 찾기에서 마음에 드는 일을 골라 보세요.',
}
/** 목록 칸마다 붙는 출처 표시 */
function originTag(i) {
  if (i.order) return ['서비스 주문', 'is-invited']
  if (originOf(i) === 'applied') return ['견적 보냄', 'is-applied']
  if (i.source === 'LINK') return ['내 링크로 들어옴', 'is-invited']
  if (i.source === 'REPEAT') return ['다시 맡김', 'is-invited']
  return ['나에게 온 의뢰', 'is-invited']
}

/** 아직 수락하지 않은 서비스 주문(외주)을 의뢰함 목록 한 칸의 모양으로 */
const orderItem = (c) => ({
  id: `order-${c.id}`, order: c, title: c.title, clientName: c.counterpart, threadId: c.threadId,
  budgetMin: null, budgetMax: null, createdAt: c.createdAt,
})

/**
 * 나의 스튜디오 의뢰함 (/studio): 내 프로필로 들어온 의뢰를 모아 봐요. 아직 결정 전인 것만 있어요:
 * 내가 지원한 의뢰, 의뢰인이 나에게 보낸 의뢰, 의뢰인이 산 내 서비스(수락 전).
 * 수락하거나 선정되면 의뢰함에서 빠지고 진행 중인 일들(/contracts?tab=WORKER)로 옮겨 가요.
 * 모두 자동으로 들어와요. 외부 사이트 의뢰는 받지 않아요.
 */
export default function StudioPage() {
  const [params, setParams] = useSearchParams()
  const [profiles, setProfiles] = useKept('studio-profiles')
  const profileId = Number(params.get('profile')) || profiles?.[0]?.id || null
  const [category, setCategory] = useState('')
  const [status, setStatus] = useState('')
  // 고른 탭은 주소에 남아요 (?from=invited). 새로고침해도 그대로예요
  const origin = ORIGINS.some((o) => o.value === params.get('from')) ? params.get('from') : ''
  const setOrigin = (v) => {
    const next = new URLSearchParams(params)
    if (v) next.set('from', v)
    else next.delete('from')
    setParams(next, { replace: true })
    setSelected(null)
  }
  const [items, setItems] = useState(() => (profileId ? recall(`inbox:${profileId}`) : null))
  const [selected, setSelected] = useState(null)
  const [error, setError] = useState('')
  const [adding, setAdding] = useState(false)
  const navigate = useNavigate()
  const running = useRef(false) // 우클릭 메뉴를 연달아 눌러도 한 번만
  const run = (fn) => {
    if (running.current) return
    running.current = true
    setError('')
    fn().then(() => loadRef.current()).catch((e) => setError(e.message)).finally(() => { running.current = false })
  }
  const loadRef = useRef(() => {})

  useEffect(() => {
    get('/api/market/studio/profiles').then(setProfiles).catch((e) => setError(e.message))
  }, [setProfiles])

  const seq = useRef(0) // 조건을 빠르게 바꾸면 늦게 온 이전 결과는 버려요
  const load = useCallback(() => {
    if (!profileId) return
    const mine = ++seq.current
    setError('')
    const qs = new URLSearchParams({ profileId: String(profileId) })
    if (category) qs.set('category', category)
    if (status) qs.set('status', status)
    // 서비스 주문에는 분야·질문 같은 상태가 없어서, 거르기를 고르지 않았을 때만 (맨 위에) 보여요
    const orders = category || status ? Promise.resolve([])
      : fetchMyContracts().then((all) => all.filter((c) => c.role === 'WORKER' && c.undecided && c.profileId === profileId)
        .sort((a, b) => b.waitingForMe - a.waitingForMe).map(orderItem)) // 내가 답할 주문부터
    Promise.all([orders, get(`/api/market/studio/inbox?${qs}`)])
      .then(([waiting, inbox]) => {
        if (mine !== seq.current) return
        const list = [...waiting, ...inbox]
        setItems(list)
        if (!category && !status) keep(`inbox:${profileId}`, list) // 거른 목록은 기억하지 않아요
        setSelected((cur) => {
          const found = cur ? list.find((x) => x.id === cur.id) : null
          return found ? { ...found, autoAnalyze: cur.autoAnalyze } : null
        })
      })
      .catch((e) => { if (mine === seq.current) setError(e.message) })
  }, [profileId, category, status])
  loadRef.current = load
  useEffect(load, [load])
  const shown = items?.filter((i) => !origin || originOf(i) === origin)

  if (profiles?.length === 0) {
    return (
      <MarketShell title="일이 들어왔어요">
        <section className="sheet empty-state">
          <h2>아직 전문가 프로필이 없어요</h2>
          <p className="muted">전문가 프로필을 만들면 나에게 온 의뢰와 내가 보낸 견적이 여기에 모여요. 만들기 전에도 다른 메뉴는 편하게 둘러보세요.</p>
          <div className="row wrap" style={{ justifyContent: 'center' }}>
            <Link className="btn btn-primary" to="/market/start?as=worker" state={{ from: '/studio' }}>전문가 프로필 만들기</Link>
            <Link className="btn btn-surface" to="/market/requests">일거리 둘러보기</Link>
          </div>
        </section>
      </MarketShell>
    )
  }

  return (
    <MarketShell
      title="일이 들어왔어요"
      description="견적을 보냈거나 나에게 온 의뢰를 모아 뒀어요. 수락하거나 견적이 선택되면 진행 중인 일들로 옮겨 가요."
      actions={profileId ? <button type="button" className="btn btn-primary" onClick={() => setAdding(true)}>의뢰 주소로 가져오기</button> : null}
    >
      {/* 왼쪽은 출처 탭(개수), 오른쪽은 상태·분야 고르기 */}
      <div className="ib-toolbar">
        <div className="mk-origin-tabs" role="group" aria-label="의뢰 출처">
          {ORIGINS.map((o) => (
            <button key={o.value || 'all'} type="button" aria-pressed={origin === o.value} onClick={() => setOrigin(o.value)}>
              {o.label}
              {items && <span className="num">{items.filter((i) => !o.value || originOf(i) === o.value).length}</span>}
            </button>
          ))}
        </div>
        <div className="ib-filters">
          {profiles?.length > 1 && (
            <PickMenu label="프로필" value={profileId} options={profiles.map((p) => ({ value: p.id, label: `${p.ownerType === 'TEAM' ? '팀' : '개인'} · ${p.name}` }))}
              onChange={(v) => { setParams({ profile: String(v), ...(origin ? { from: origin } : {}) }); setSelected(null) }} />
          )}
          <PickMenu label="상태" value={status} active={!!status} onChange={setStatus}
            options={STATUS_FILTERS.map((v) => ({ value: v, label: v ? INBOX_STATUS[v][0] : '모든 상태' }))} />
          <PickMenu label="분야" value={category} active={!!category} onChange={setCategory}
            options={CATEGORY_ITEMS.map((c) => (c.value ? c : { ...c, label: '모든 분야' }))} />
        </div>
      </div>
      <ErrorBanner error={error} />

      <div className="mk-split is-inbox">
        {/* 목록은 오른쪽 칸 높이를 넘지 않고, 넘치는 건 안에서 스크롤해요 */}
        <div className="mk-list-pane">
        <div className="mk-list">
          {!items && !error && <p className="muted mk-wait">불러오는 중…</p>}
          {shown?.length === 0 && <div className="mk-empty">{status || category ? '고른 조건에 맞는 의뢰가 없어요.' : EMPTY[origin]}</div>}
          {shown?.map((i) => (
            <button key={i.id} type="button" className={`mk-item ib-item${selected?.id === i.id ? ' is-on' : ''}`}
              aria-pressed={selected?.id === i.id}
              onClick={() => setSelected(i)}
              ref={menuScope(() => {
                if (i.order) {
                  return {
                    title: i.title,
                    items: [
                      { key: 'in-open', label: '의뢰 열기', icon: 'eye', onSelect: () => setSelected(i) },
                      { key: 'in-order', label: '주문 내용 보기', icon: 'file', onSelect: () => navigate(`/contracts/${i.order.id}`) },
                      i.threadId && { key: 'in-thread', label: '대화 보기', icon: 'chat', onSelect: () => navigate(workerMessages(i.threadId)) },
                    ],
                  }
                }
                const done = ['ACCEPTED', 'DECLINED', 'ARCHIVED'].includes(i.status)
                return {
                  title: i.title,
                  items: [
                    { key: 'in-open', label: '의뢰 열기', icon: 'eye', onSelect: () => setSelected(i) },
                    i.requestId && { key: 'in-origin', label: '의뢰 원문 보기', icon: 'file', onSelect: () => navigate(`/market/requests/${i.requestId}`) },
                    i.threadId && { key: 'in-thread', label: '대화 보기', icon: 'chat', onSelect: () => navigate(workerMessages(i.threadId)) },
                    { divider: true },
                    i.status !== 'ARCHIVED' && { key: 'in-archive', label: '보관', icon: 'folder', onSelect: () => run(() => post(`/api/market/studio/inbox/${i.id}/archive`)) },
                    !done && { key: 'in-decline', label: '의뢰 거절', icon: 'close', danger: true, onSelect: async () => { if (await askConfirm({ title: '의뢰 거절', description: '이 의뢰를 거절할까요?', confirmText: '거절', danger: true })) run(() => post(`/api/market/studio/inbox/${i.id}/decline`)) } },
                  ],
                }
              })}>
              <div className="ib-item-top">
                <span className={`mk-origin ${originTag(i)[1]}`}>{originTag(i)[0]}</span>
                <StatusBadge map={INBOX_STATUS} value={inboxStatusKey(i)} />
              </div>
              <h3>{i.title}</h3>
              <div className="ib-item-meta">
                {i.clientName && <span>{i.clientName}</span>}
                {i.category && <span>{labelOf(CATEGORIES, i.category)}</span>}
                {(i.budgetMin != null || i.budgetMax != null) && <span className="num">{budget(i)}</span>}
                {i.order && <span className="num">{won(i.order.totalAmount)}</span>}
                <span className="ib-item-date">{formatDate(i.createdAt)}</span>
              </div>
            </button>
          ))}
        </div>
        </div>
        {selected?.order ? (
          <OrderDetail key={selected.id} item={selected} profile={profiles?.find((p) => p.id === profileId)} />
        ) : selected ? (
          <InboxDetail key={selected.id} item={selected} profile={profiles?.find((p) => p.id === profileId)} onChanged={load} />
        ) : (
          <div className="sheet mk-inbox-prompt">
            <h2>어떤 의뢰부터 볼까요?</h2>
            <p className="muted">목록에서 의뢰를 고르면 내용을 보고 질문이나 견적을 보낼 수 있어요.</p>
          </div>
        )}
      </div>

      {adding && <ImportModal profileId={profileId} onClose={() => setAdding(false)} onSaved={(item) => { load(); setSelected({ ...item, autoAnalyze: true }) }} />}
    </MarketShell>
  )
}

const budget = (i) => {
  if (i.budgetMin != null && i.budgetMax != null) return `${won(i.budgetMin)} ~ ${won(i.budgetMax)}`
  return won(i.budgetMin ?? i.budgetMax)
}

const ORDER_GUIDE = {
  ACCEPT: '의뢰인이 결제를 마쳤어요. 수락하면 작업 공간이 생기고 진행 중인 일들로 옮겨 가요. 거절하면 전액 환불돼요.',
  DEPOSIT: '의뢰인이 계약금을 보냈대요. 주문 내용에서 입금을 확인하면 작업이 시작되고 진행 중인 일들로 옮겨 가요.',
  UNPAID: '의뢰인의 결제를 기다리고 있어요. 결제가 끝나면 수락하거나 거절할 수 있어요.',
}

/** 의뢰인이 산 내 서비스: 수락하거나 거절해요 */
function OrderDetail({ item, profile }) {
  const [error, setError] = useState('')
  const c = item.order
  const step = orderStep(c)
  return (
    <div className="mk-detail-col">
      <section className="sheet">
        <div className="mk-tags">
          <StatusBadge map={INBOX_STATUS} value={inboxStatusKey(item)} />
          <span className="pill">서비스 주문</span>
        </div>
        <h2 style={{ margin: '10px 0 6px', fontSize: 19 }}>{item.title}</h2>
        {profile && <div className="small muted">받은 프로필: <ProfileName profile={profile} /></div>}
        <ErrorBanner error={error} />
        <dl className="info-list" style={{ marginTop: 12 }}>
          <dt>의뢰인</dt><dd>{item.clientName}</dd>
          <dt>금액</dt><dd className="num">{won(c.totalAmount)}</dd>
          <dt>주문한 날</dt><dd>{formatDate(item.createdAt)}</dd>
        </dl>
        <p>{ORDER_GUIDE[step]}</p>
        <div className="mk-actions">
          <Link className="btn btn-secondary" to={`/contracts/${c.id}`}>주문 내용 보기</Link>
          {item.threadId && <Link className="btn btn-secondary" to={workerMessages(item.threadId)}>대화 보기</Link>}
          {step === 'ACCEPT' && <OrderDecision contract={c} onError={setError} />}
        </div>
      </section>
    </div>
  )
}

function InboxDetail({ item, profile, onChanged }) {
  const [error, setError] = useState('')
  const [asking, setAsking] = useState(false) // true 또는 미리 채울 질문 글
  const [quoting, setQuoting] = useState(false)
  const [sentQuote, setSentQuote] = useState(null)
  const [draft, setDraft] = useState(null) // AI 견적 초안으로 채울 값
  const done = ['ACCEPTED', 'DECLINED', 'ARCHIVED'].includes(item.status) || !!item.contractStatus
  // 내가 먼저 지원한 의뢰(마켓)면 거절이 아니라 지원 취소예요
  const applied = ['PENDING', 'ON_HOLD'].includes(item.applicationStatus)

  // 열어 봤으면 메뉴의 의뢰함 숫자에서 빼요 (새 의뢰일 때만 서버에 알려요)
  useEffect(() => {
    if (item.status !== 'NEW') return
    post(`/api/market/studio/inbox/${item.id}/seen`)
      .then(() => window.dispatchEvent(new Event('market:counts')))
      .catch(() => {})
  }, [item.id, item.status])

  const acting = useRef(false) // 버튼을 연달아 눌러도 한 번만 보내요
  const act = async (fn) => {
    if (acting.current) return
    acting.current = true
    setError('')
    try {
      await fn()
      onChanged()
    } catch (e) {
      setError(e.message)
    } finally {
      acting.current = false
    }
  }

  // 마켓 의뢰는 조건을 지원서 한 곳으로 보내요: 의뢰 화면으로 옮겨 가서 지원서(이미 지원했으면 지원 조건 바꾸기)를 열어요.
  // 의뢰인은 지원 비교에서 다른 팀과 나란히 보고 골라요. AI 초안이 있으면 지원서에 채워요.
  // 이어진 의뢰가 없는 항목은 견적서 화면이 없어서 여기서 견적만 저장해요.
  const navigate = useNavigate()
  const startQuote = (initial) => {
    if (item.requestId == null) {
      setDraft(initial)
      setQuoting(true)
      return
    }
    navigate(`/market/requests/${item.requestId}`, { state: { applyProfileId: item.profileId, applyDraft: initial } })
  }
  const quoteLabel = item.requestId == null ? '견적 만들기' : applied ? '견적 고치기' : '견적 보내기'

  return (
    // 진행 단계와 의뢰 내용을 한 칸(오른쪽)에 위아래로 둬요
    <div className="mk-detail-col">
    <FlowSteps {...inboxFlow(item)} />
    <section className="sheet">
      <div className="mk-tags">
        <StatusBadge map={INBOX_STATUS} value={inboxStatusKey(item)} />
        <span className="pill">{INBOX_SOURCE[item.source] ?? item.source}</span>
        {item.requestStatus && <StatusBadge map={REQUEST_STATUS} value={item.requestStatus} />}
        <CategoryBadge value={item.category} />
      </div>
      <h2 style={{ margin: '10px 0 6px', fontSize: 19 }}>{item.title}</h2>
      {profile && <div className="small muted">받은 프로필: <ProfileName profile={profile} /></div>}
      <ErrorBanner error={error} />

      <dl className="info-list" style={{ marginTop: 12 }}>
        {item.clientName && <><dt>의뢰인</dt><dd>{item.clientName}{item.clientContact && ` · ${item.clientContact}`}</dd></>}
        {(item.budgetMin != null || item.budgetMax != null) && <><dt>예산</dt><dd>{budget(item)}</dd></>}
        <dt>희망 작업 기간</dt><dd>{item.workDays ? `외주 시작 후 ${item.workDays}일` : '협의'}</dd>
        {item.recruitUntil && <><dt>견적 마감</dt><dd>{item.recruitAuto ? '전문가를 고를 때까지' : formatDate(item.recruitUntil)}</dd></>}
      </dl>
      {item.body && <div className="mk-section"><h2>내용</h2><p className="mk-pre">{item.body}</p></div>}
      {item.deliverables.length > 0 && (
        <div className="mk-section"><h2>받고 싶은 작업물</h2>
          <ul style={{ margin: 0, paddingLeft: 18 }}>{item.deliverables.map((d, i) => <li key={i}>{d}</li>)}</ul>
        </div>
      )}
      {!done && (
        <AiAnalysisPanel itemId={item.id} title={item.title} autoStart={item.autoAnalyze}
          useLabel={item.requestId == null ? undefined : '이 초안으로 견적서 채우기'}
          onAsk={(questions) => setAsking(`안녕하세요, 견적 전에 몇 가지 확인하고 싶어요.\n${questions.map((x, i) => `${i + 1}. ${x}`).join('\n')}`)}
          onUseQuote={(q, a) => startQuote({
            price: q.price, days: q.days, milestones: q.milestones,
            message: a.questions?.length ? `확인하고 싶은 점이 있어요.\n${a.questions.map((x) => `- ${x}`).join('\n')}` : '',
          })} />
      )}
      {sentQuote && item.source !== 'MARKET' && (
        <p className="ok-banner">견적을 저장했어요: {sentQuote.title} · {won(sentQuote.price)} · {sentQuote.days}일</p>
      )}

      <div className="mk-actions">
        {item.requestId && <Link className="btn btn-secondary" to={`/market/requests/${item.requestId}`}>의뢰 원문 보기</Link>}
        {item.threadId && <Link className="btn btn-secondary" to={workerMessages(item.threadId)}>대화 보기</Link>}
        {!done && <button type="button" className="btn btn-secondary" onClick={() => setAsking(true)}>질문 보내기</button>}
        {!done && <button type="button" className="btn btn-primary" onClick={() => startQuote(null)}>{quoteLabel}</button>}
        {!done && (applied
          ? <button type="button" className="btn btn-secondary" onClick={async () => { if (await askConfirm({ title: '견적 취소', description: '견적을 취소할까요?\n의뢰인의 견적 목록에서 빠져요.', confirmText: '견적 취소', danger: true, cancelText: '닫기' })) act(() => post(`/api/market/studio/inbox/${item.id}/decline`)) }}>견적 취소</button>
          : <button type="button" className="btn btn-secondary" onClick={async () => { if (await askConfirm({ title: '의뢰 거절', description: '이 의뢰를 거절할까요?', confirmText: '거절', danger: true })) act(() => post(`/api/market/studio/inbox/${item.id}/decline`)) }}>거절</button>)}
        {item.status !== 'ARCHIVED' && <button type="button" className="btn-ghost" onClick={() => act(() => post(`/api/market/studio/inbox/${item.id}/archive`))}>보관</button>}
      </div>

      {asking && <QuestionModal item={item} initial={typeof asking === 'string' ? asking : ''} onClose={() => setAsking(false)} onSent={onChanged} />}
      {quoting && (
        <QuoteFormModal defaultTitle={item.title} initial={draft} category={item.category} onClose={() => setQuoting(false)}
          onSubmit={async (body) => {
            const q = await post(`/api/market/studio/inbox/${item.id}/quote`, body)
            setSentQuote(q)
            onChanged()
          }} />
      )}
    </section>
    </div>
  )
}

function QuestionModal({ item, initial = '', onClose, onSent }) {
  const [body, setBody] = useState(initial)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const market = item.requestId != null

  const submit = async (e) => {
    e.preventDefault()
    setBusy(true)
    try {
      await post(`/api/market/studio/inbox/${item.id}/question`, { body })
      onSent()
      onClose()
    } catch (err) {
      setError(err.message)
      setBusy(false)
    }
  }

  return (
    <Modal title="질문 보내기" onClose={onClose}>
      <form className="form" onSubmit={submit}>
        <ErrorBanner error={error} />
        {!market && <p className="hint muted">대화방이 없는 의뢰예요. 질문 내용을 기록하고 "질문 보냄" 으로 표시해요.</p>}
        <textarea value={body} onChange={(e) => setBody(e.target.value)} required maxLength={5000} rows={5}
          placeholder="질문 내용" />
        <div className="row end">
          <button type="button" className="btn btn-secondary" onClick={onClose}>취소</button>
          <button type="submit" className="btn btn-primary" disabled={busy}>{market ? '의뢰인에게 보내기' : '질문 보냄으로 표시'}</button>
        </div>
      </form>
    </Modal>
  )
}

/** Orbit 의뢰 주소(…/market/requests/14)를 붙여 넣어 의뢰함에 가져와요. 가져오면 AI 분석을 바로 돌려요 */
function ImportModal({ profileId, onClose, onSaved }) {
  const [url, setUrl] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  const submit = async (e) => {
    e.preventDefault()
    setBusy(true)
    setError('')
    try {
      const item = await post('/api/market/studio/inbox/import', { profileId, url })
      onSaved(item)
      onClose()
    } catch (err) {
      setError(err.message)
      setBusy(false)
    }
  }

  return (
    <Modal title="의뢰 주소로 가져오기" onClose={onClose}>
      <form className="form" onSubmit={submit}>
        <ErrorBanner error={error} />
        <p className="hint muted">
          Orbit 마켓의 의뢰 주소를 붙여 넣으면 여기에 담고 AI 가 바로 분석해요. 기능 설계 · 기술 스택 · 할 일 · 견적 초안을 보고 견적을 보낼 수 있어요.
          다른 외주 사이트 주소는 받지 않아요.
        </p>
        <label className="field"><span>의뢰 주소 또는 번호</span>
          <input value={url} onChange={(e) => setUrl(e.target.value)} placeholder={`${window.location.origin}/market/requests/14`} autoFocus required />
        </label>
        <div className="row end">
          <button type="button" className="btn btn-secondary" onClick={onClose}>취소</button>
          <button type="submit" className="btn btn-primary" disabled={busy || !url.trim()}>{busy ? '가져오는 중…' : '가져와서 분석'}</button>
        </div>
      </form>
    </Modal>
  )
}

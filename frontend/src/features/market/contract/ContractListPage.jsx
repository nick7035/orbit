import { useCallback, useEffect, useMemo, useState } from 'react'
import { Link, Navigate, useSearchParams, useNavigate } from 'react-router-dom'
import { del, get, post } from '../../../api.js'
import { formatDay } from '../../../format.js'
import { useKept } from '../common/kept.js'
import MarketShell, { SideList, recruitEnded } from '../common/layout.jsx'
import { budgetText, canDeleteRequest } from '../common/parts.jsx'
import { MoreEnd } from '../common/infinite.jsx'
import { CONTRACT_STATUS, fetchMyContracts, won } from './contractApi.js'
import OrderDecision from './OrderDecision.jsx'
import { clientMessages, workerMessages } from '../common/studioPaths.js'
import MyTurnCard from './MyTurnCard.jsx'
import './contract.css'
import { askConfirm } from '../../../components/AskDialog.jsx'
import Icon from '../../../components/Icon.jsx'
import { menuScope, openContextMenu, usePageMenu } from '../../../components/AppContextMenu.jsx'

/**
 * 맡긴 외주·맡은 외주 (/contracts): 내가 맡긴 외주(의뢰인)와 우리가 맡은 외주(작업자·팀원)를 한곳에.
 * "내 차례" = 의뢰인은 결제·납품 확인(예전 외주는 계약금·잔금 보내기), 작업자는 납품할 단계(예전 외주는 받은 돈 확인)가 있을 때.
 *
 * "내가 올린 일"(?tab=REQUESTS)는 아직 전문가를 정하지 않은 의뢰만, "맡긴 일"(?tab=CLIENT)는 맡긴 외주만 보여요
 * (12/24 에 나눴어요. 견적을 받는 중인 의뢰는 아직 산 게 아니라서요). 탭 없이 오면 의뢰와 외주를 한 목록에 섞어 보여요.
 * 상태(진행 중 → 모집 중 → 모집 끝남 → 완료·취소)별로 묶고, 한 칸에는 이름 · 지금 상태 하나 · 금액만 둬요. 고치기·지우기는 칸 오른쪽 위의 ⋯ (우클릭도 같아요).
 * 목록은 일거리 찾기처럼 6개씩 페이지로 나눠요 (?page=2).
 * 분류(?filter=): 전체 · 모집 중 · 모집 끝남 · 진행 중 · 완료·취소 (아래 ALL_FILTERS).
 */
const TABS = ['ALL', 'REQUESTS', 'CLIENT', 'WORKER']
const STEP = 12 // 처음에 보여 주고, 스크롤을 내릴 때마다 더 보여 주는 개수

/**
 * 분류: 모집 중(지금 지원을 받는 의뢰) · 모집 끝남(기간이 지났거나 마감했는데 아직 작업자를 안 정한 의뢰) · 진행 중(결제 대기~납품 확인) · 완료·취소. 전체에는 취소된 외주를 빼요.
 * 내가 올린 일에는 모집 분류만, 맡긴·맡은 외주에는 진행 분류만 있어요 (inTabGroups).
 */
const ALL_FILTERS = [['', '전체'], ['RECRUIT', '견적 받는 중'], ['ENDED', '견적 마감'], ['ACTIVE', '진행 중'], ['DONE', '끝난 일']]
const inTabGroups = (tab, group) => tab === 'ALL' || (tab === 'REQUESTS') === (group === 'RECRUIT' || group === 'ENDED')
const contractPct = (c) => c.progressPct ?? (c.milestoneCount ? Math.round((c.approvedCount / c.milestoneCount) * 100) : 0)
const recruiting = (r) => r.status === 'OPEN' && !recruitEnded(r.recruitUntil)
const groupOf = (row) => (row.kind === 'request' ? (recruiting(row.r) ? 'RECRUIT' : 'ENDED')
  : ['COMPLETED', 'CANCELLED'].includes(row.c.status) ? 'DONE' : 'ACTIVE')
const inFilter = (row, f) => (f ? groupOf(row) === f : !(row.kind === 'contract' && row.c.status === 'CANCELLED'))

/** 묶음 순서와 제목 */
const GROUPS = [['ACTIVE', '진행 중'], ['RECRUIT', '견적 받는 중'], ['ENDED', '견적 마감'], ['DONE', '끝난 일']]
const groupOrder = (row) => GROUPS.findIndex(([k]) => k === groupOf(row))

export default function ContractListPage() {
  const [params, setParams] = useSearchParams()
  const tab = TABS.includes(params.get('tab')) ? params.get('tab') : 'ALL'
  const FILTERS = ALL_FILTERS.filter(([v]) => !v || inTabGroups(tab, v))
  const filter = FILTERS.some(([v]) => v && v === params.get('filter')) ? params.get('filter') : ''
  const [list, setList] = useKept('contracts')
  const [requests, setRequests] = useKept('my-requests')
  const [error, setError] = useState('')

  const load = useCallback(() => {
    fetchMyContracts().then(setList).catch((e) => setError(e.message))
    get('/api/market/requests/mine').then(setRequests).catch(() => setRequests([]))
  }, [setList, setRequests])
  useEffect(load, [load])
  // 진행률·내 차례가 실제 작업을 따라가게: 화면으로 돌아올 때 + 보는 동안 5초마다 외주 목록을 새로 받아요
  useEffect(() => {
    const refresh = () => document.visibilityState !== 'hidden' && fetchMyContracts().then(setList).catch(() => {})
    const timer = setInterval(refresh, 5000)
    window.addEventListener('focus', refresh)
    document.addEventListener('visibilitychange', refresh)
    return () => {
      clearInterval(timer)
      window.removeEventListener('focus', refresh)
      document.removeEventListener('visibilitychange', refresh)
    }
  }, [setList])

  // 외주(계약)가 이미 살아 있는 의뢰는 외주 쪽에 보이니까 빼요
  const openRequests = useMemo(() => (requests ?? []).filter((r) => r.status !== 'AWARDED' || r.contractStatus === 'CANCELLED'), [requests])
  // 아직 수락하지 않은 서비스 주문은 의뢰함에 있어요. 수락하면 진행 중인 일들로 옮겨 와요
  const inTab = useMemo(() => (list ?? []).filter((c) => tab === 'ALL' || (c.role === tab && !(tab === 'WORKER' && c.undecided))), [list, tab])
  // 취소된 외주는 '완료·취소' 에서만 보여요 (거기서 한 번에 지울 수 있어요)
  const cancelled = useMemo(() => inTab.filter((c) => c.status === 'CANCELLED'), [inTab])
  const shownContracts = inTab
  const count = (role) => (list ?? []).filter((c) => c.role === role && !(role === 'WORKER' && c.undecided)).length

  // 의뢰와 외주를 한 목록으로: 상태별로 묶고, 그 안에서는 최근에 만든 것부터
  const rows = useMemo(() => {
    const reqRows = tab === 'WORKER' || tab === 'CLIENT' ? [] : openRequests.map((r) => ({ kind: 'request', key: `r-${r.id}`, at: r.createdAt, r }))
    const conRows = shownContracts.map((c) => ({ kind: 'contract', key: `c-${c.id}`, at: c.createdAt, c }))
    return [...reqRows, ...conRows].sort((a, b) => groupOrder(a) - groupOrder(b) || new Date(b.at ?? 0) - new Date(a.at ?? 0))
  }, [tab, openRequests, shownContracts])
  const filtered = useMemo(() => rows.filter((row) => inFilter(row, filter)), [rows, filter])
  // 목록은 한 번에 다 받아서, 스크롤을 내리는 만큼만 더 그려요. 탭·분류를 바꾸면 처음부터
  const view = `${tab}|${filter}`
  const [shown, setShown] = useState({ view, n: STEP })
  const limit = shown.view === view ? shown.n : STEP
  const pageRows = filtered.slice(0, limit)
  const rest = { more: filtered.length > limit, loadingMore: false, failed: false, loadMore: () => setShown({ view, n: limit + STEP }) }

  const setFilter = (v) => {
    const next = new URLSearchParams(params)
    if (v) next.set('filter', v)
    else next.delete('filter')
    setParams(next, { replace: true })
  }
  const side = (
    <SideList title="분류" value={filter} onChange={setFilter}
      items={FILTERS.map(([value, label]) => ({ value, label, count: list ? rows.filter((row) => inFilter(row, value)).length : undefined }))} />
  )

  const act = async (fn) => {
    setError('')
    try {
      await fn()
    } catch (e) {
      setError(e.message)
    } finally {
      load() // 여러 건 중 일부만 되었을 수 있어서 실패해도 새로 받아요
    }
  }
  // 올린 의뢰 지우기 (진행 중인 외주가 있으면 canDeleteRequest 가 막아요)
  const deleteRequest = async (r) => {
    if (await askConfirm({ title: '의뢰 삭제', description: `의뢰 "${r.title}" 를 삭제할까요?\n받은 견적·첨부도 함께 지워지고 되돌릴 수 없어요.`, confirmText: '삭제', danger: true })) act(() => del(`/api/market/requests/${r.id}`))
  }
  // 마감 희망일이 지난 의뢰: 모집 마감 (지원한 팀 중에서는 계속 고를 수 있어요)
  const closeRequest = async (r) => {
    if (await askConfirm({ title: '견적 그만 받기', description: `의뢰 "${r.title}" 의 견적을 그만 받을까요?\n이미 받은 견적은 그 뒤에도 고를 수 있어요.`, confirmText: '그만 받기' })) act(() => post(`/api/market/requests/${r.id}/close`))
  }
  const hideContract = async (c) => {
    if (await askConfirm({ title: '외주 지우기', description: `취소된 외주 "${c.title}" 를 내 목록에서 지울까요?\n상대의 기록은 그대로 남아요.`, confirmText: '지우기', danger: true })) act(() => post(`/api/market/contracts/${c.id}/hide`))
  }
  const hideAllCancelled = async () => {
    if (await askConfirm({ title: '취소된 외주 모두 지우기', description: `취소된 외주 ${cancelled.length}개를 내 목록에서 모두 지울까요?\n상대의 기록은 그대로 남아요.`, confirmText: '모두 지우기', danger: true })) {
      act(async () => { for (const c of cancelled) await post(`/api/market/contracts/${c.id}/hide`) })
    }
  }

  const navigate = useNavigate()
  const isRequests = tab === 'REQUESTS'
  usePageMenu(() => ({
    title: isRequests ? '내가 올린 일' : '외주 목록',
    items: [
      tab !== 'WORKER' && { key: 'ct-new', label: '일 맡기기', icon: 'plus', onSelect: () => navigate('/market/requests/new') },
      cancelled.length > 0 && filter !== 'DONE' && { key: 'ct-toggle', label: `취소된 외주 ${cancelled.length}개 보기`, icon: 'eye', onSelect: () => setFilter('DONE') },
      cancelled.length > 0 && { key: 'ct-clear', label: '취소된 외주 모두 지우기', icon: 'trash', danger: true, onSelect: hideAllCancelled },
    ],
  }))

  // 마켓 메뉴의 "맡긴 외주" = ?tab=CLIENT, 나의 스튜디오의 "맡은 외주" = ?tab=WORKER. 탭 없이 오면 둘 다
  const head = tab === 'WORKER'
    ? { title: '진행 중인 일들', description: '지금 하고 있는 일과 곧 들어올 돈을 모아 뒀어요.',
        actions: <Link className="btn btn-primary" to="/studio">들어온 의뢰 보기</Link> }
    : tab === 'CLIENT'
      ? { title: '맡긴 일', description: '전문가가 어디까지 했는지 여기서 볼 수 있어요.' }
      : isRequests ? { title: '내가 올린 일', description: '견적이 오면 천천히 비교해 보고 마음에 드는 분을 골라 주세요. 고르고 나면 맡긴 일에서 볼 수 있어요.',
          actions: <Link className="btn btn-primary" to="/market/requests/new">+ 일 맡기기</Link> }
      : { title: '외주 관리', description: '맡긴 외주(올린 의뢰 포함)와 우리가 맡은 외주의 진행·결제·지급을 한곳에서 봐요.',
          actions: <Link className="btn btn-primary" to="/market/requests/new">+ 일 맡기기</Link> }

  // 예전 주소(맡긴 일의 "견적 받는 의뢰") → 내가 올린 일
  if (tab === 'CLIENT' && ['RECRUIT', 'ENDED'].includes(params.get('filter'))) {
    return <Navigate to={`/contracts?tab=REQUESTS&filter=${params.get('filter')}`} replace />
  }

  return (
    <MarketShell title={head.title} description={head.description} actions={head.actions} side={side}><div className="ct-page">

      {/* 전체에서 탭을 눌러 들어왔으면(seg=1) 탭 바를 남겨 둬서 전체로 돌아갈 수 있어요 */}
      {(tab === 'ALL' || params.get('seg') === '1') && <div className="seg" role="tablist" aria-label="외주 구분">
        {[
          ['ALL', `전체 ${list ? list.length + openRequests.length : ''}`],
          ['REQUESTS', `내가 올린 일 ${list ? openRequests.length : ''}`],
          ['CLIENT', `맡긴 일 ${list ? count('CLIENT') : ''}`],
          ['WORKER', `진행 중인 일들 ${list ? count('WORKER') : ''}`],
        ].map(([key, label]) => (
          <button key={key} type="button" role="tab" className="seg-btn" aria-selected={tab === key}
            onClick={() => setParams(key === 'ALL' ? {} : { tab: key, seg: '1' }, { replace: true })}>
            {label}
          </button>
        ))}
      </div>}

      {error && <p className="error-banner" role="alert">{error}</p>}
      {/* 내 차례 모음은 전체에서만 보여요 (모집 중·진행 중·완료·취소에서는 목록만) */}
      {tab === 'CLIENT' && !filter && list && <MyTurnCard contracts={list.filter((c) => c.role === 'CLIENT')} />}
      {(!list || (isRequests && !requests)) && !error && <p className="muted mk-wait">불러오는 중…</p>}

      {cancelled.length > 0 && filter === 'DONE' && (
        <div className="row" style={{ gap: 8, justifyContent: 'flex-end', margin: '0 0 8px' }}>
          <button type="button" className="btn btn-ghost btn-sm" onClick={hideAllCancelled}>취소된 외주 {cancelled.length}개 모두 지우기</button>
        </div>
      )}

      {list && requests && rows.length === 0 && (
        <section className="sheet empty-state ct-empty">
          <h2>{isRequests ? '아직 올린 의뢰가 없어요' : tab === 'WORKER' ? '아직 진행 중인 일이 없어요' : '아직 맡긴 일이 없어요'}</h2>
          <p className="muted">{isRequests ? '필요한 일을 편하게 적어 올려 보세요. 전문가들이 견적을 보내 드려요.' : tab === 'WORKER'
            ? '들어온 의뢰를 수락하거나 의뢰인이 내 견적을 고르면 여기로 옮겨 와요.'
            : '마음에 드는 서비스를 고르거나 필요한 일을 올려 보세요.'}</p>
        </section>
      )}

      {list && rows.length > 0 && filtered.length === 0 && (
        <div className="mk-empty">
          {filter === 'RECRUIT' ? <>지금은 견적 받는 의뢰가 없어요. <Link to="/market/requests/new">일 맡기기</Link></>
            : filter === 'ENDED' ? '견적이 마감된 의뢰가 없어요.'
            : filter === 'DONE' ? '아직 끝난 외주가 없어요.' : '진행 중인 외주가 없어요.'}
        </div>
      )}

      {pageRows.length > 0 && (
        GROUPS.map(([key, label]) => {
          const inGroup = pageRows.filter((row) => groupOf(row) === key)
          if (!inGroup.length) return null
          return (
            <section key={key} className="ord-group" aria-label={label}>
              {/* 분류를 골랐으면 위 칩에 이미 이름이 있어서 제목은 전체에서만 */}
              {!filter && <h2>{label} <span className="num">{filtered.filter((row) => groupOf(row) === key).length}</span></h2>}
              <ul>
                {inGroup.map((row) => (row.kind === 'request'
                  ? <RequestRow key={row.key} r={row.r} navigate={navigate} onDelete={deleteRequest} onClose={closeRequest}
                    onExtend={(r) => act(() => post(`/api/market/requests/${r.id}/extend`))} />
                  : <ContractRow key={row.key} c={row.c} navigate={navigate} onHide={hideContract} onError={setError} />))}
              </ul>
            </section>
          )
        })
      )}

      <MoreEnd key={limit} list={rest} />
    </div></MarketShell>
  )
}

/** 목록 한 칸: 이름·설명, 그 아래 지금 상태와 금액, 오른쪽 위에 ⋯ */
function Row({ title, meta, to, state, status, amount, menu, foot, children }) {
  return (
    <li ref={menuScope(() => ({ title, items: menu }))}>
      <div className="ord-row">
        <Link className="ord-link" to={to} state={state}>
          <span className="ord-main">
            <strong>{title}</strong>
            <span className="ord-meta">{meta}</span>
          </span>
          <span className={`ord-state${status.tone ? ` is-${status.tone}` : ''}`}>
            <b>{status.label}</b>
            {status.pct != null && (
              <span className="ord-bar" role="progressbar" aria-valuenow={status.pct} aria-valuemin={0} aria-valuemax={100} aria-label="진행률">
                <span style={{ width: `${status.pct}%` }} />
              </span>
            )}
            {status.sub && <span className="ord-meta num">{status.sub}</span>}
          </span>
          <span className="ord-amount num">{amount}</span>
        </Link>
        <button type="button" className="ord-more" aria-label={`${title} 메뉴`} aria-haspopup="menu"
          onClick={(e) => openContextMenu(e, menu, title)}><Icon name="more" size={18} /></button>
      </div>
      {foot && <div className="ord-foot">{foot}</div>}
      {children}
    </li>
  )
}

/** 작업자를 정하기 전 의뢰의 지금 상태. 여러 개가 겹치면 의뢰인이 할 일이 먼저예요 */
function requestState(r, stale) {
  if (r.applicationCount > 0) {
    return { tone: 'todo', label: `견적 ${r.applicationCount}개가 왔어요`,
      sub: r.contractStatus === 'CANCELLED' ? '외주가 취소돼 다시 골라요' : '비교하고 골라 주세요' }
  }
  if (r.contractStatus === 'CANCELLED') return { label: '외주 취소됨' }
  if (stale) return { tone: 'bad', label: '견적 기간 끝남', sub: `${formatDay(r.recruitUntil)}까지였어요` }
  if (r.status === 'CLOSED') return { label: '견적 마감', sub: '받은 견적이 없어요' }
  return { label: '견적 기다리는 중', sub: r.recruitAuto ? '전문가를 고를 때까지 받아요' : r.recruitUntil ? `${formatDay(r.recruitUntil)}까지 받아요` : null }
}

function RequestRow({ r, navigate, onDelete, onClose, onExtend }) {
  const deletable = canDeleteRequest(r)
  const stale = r.status === 'OPEN' && recruitEnded(r.recruitUntil) // 모집 기간 끝남 → 개별 의뢰에서 내려감
  const menu = [
    { key: 'cr-open', label: '의뢰 보기', icon: 'eye', onSelect: () => navigate(`/market/requests/${r.id}`, { state: { mine: true } }) },
    r.applicationCount > 0 && { key: 'cr-apps', label: `받은 견적 비교 (${r.applicationCount})`, icon: 'users', onSelect: () => navigate(`/market/requests/${r.id}/applications`) },
    r.status === 'OPEN' && { key: 'cr-edit', label: stale && !r.recruitAuto ? '견적 기간 늘리기' : '의뢰 고치기', icon: 'edit', onSelect: () => navigate(`/market/requests/${r.id}/edit`) },
    stale && r.recruitAuto && { key: 'cr-extend', label: '30일 더 받기', icon: 'refresh', onSelect: () => onExtend(r) },
    stale && { key: 'cr-close', label: '견적 그만 받기', icon: 'lock', onSelect: () => onClose(r) },
    deletable && { divider: true },
    deletable && { key: 'cr-del', label: '의뢰 삭제', icon: 'trash', danger: true, onSelect: () => onDelete(r) },
  ]
  return (
    <Row title={r.title} meta={`${formatDay(r.createdAt)}에 올림`} state={{ mine: true }}
      to={r.applicationCount > 0 ? `/market/requests/${r.id}/applications` : `/market/requests/${r.id}`}
      status={requestState(r, stale)} amount={budgetText(r.budgetType, r.budgetMin, r.budgetMax)} menu={menu} />
  )
}

/** 외주의 지금 상태. 늦음 → 내 차례 → 그 밖의 순서로 하나만 */
function contractState(c) {
  const label = CONTRACT_STATUS[c.status]?.label ?? c.status
  if (c.status === 'PENDING_PAYMENT') return { tone: c.role === 'CLIENT' ? 'todo' : '', label, sub: c.role === 'CLIENT' ? '결제하면 시작돼요' : '의뢰인을 기다려요' }
  if (c.status === 'DISPUTED') return { tone: 'bad', label }
  if (c.status !== 'IN_PROGRESS') return { label }
  if (c.awaitingAcceptance) return c.role === 'WORKER' ? { tone: 'todo', label: '수락해 주세요', sub: '결제됐어요' } : { label: '전문가 수락 대기' }
  // 진행률(서버 계산): 승인·납품한 단계와 팀 공간 할 일 완료를 함께 봐요
  const pct = contractPct(c)
  const work = { pct, sub: `${pct}% 진행` }
  if (c.overdueDays > 0) return { ...work, tone: 'bad', label: `${c.overdueStep} ${c.overdueDays}일 늦음` }
  if (c.waitingForMe) return { ...work, tone: 'todo', label: '내 차례예요' }
  return { ...work, label: '작업 중' }
}

function ContractRow({ c, navigate, onHide, onError }) {
  // 진행 중인 일들: 목록에서 바로 지금 상황을 올려요 (외주 화면의 쓰는 칸이 바로 열려요)
  const news = c.role === 'WORKER' && c.status === 'IN_PROGRESS' && !c.awaitingAcceptance ? `/contracts/${c.id}?tab=log&write=1` : null
  const menu = [
    { key: 'cl-open', label: '외주 진행 보기', icon: 'eye', onSelect: () => navigate(`/contracts/${c.id}`) },
    news && { key: 'cl-news', label: '지금 상황 올리기', icon: 'image', onSelect: () => navigate(news) },
    { key: 'cl-msg', label: '채팅', icon: 'chat', onSelect: () => navigate(c.role === 'CLIENT' ? clientMessages(c.threadId) : workerMessages(c.threadId)) },
    c.status === 'CANCELLED' && { divider: true },
    c.status === 'CANCELLED' && { key: 'cl-hide', label: '목록에서 지우기', icon: 'trash', danger: true, onSelect: () => onHide(c) },
  ]
  return (
    <Row title={c.title} meta={`${c.role === 'CLIENT' ? '전문가' : '의뢰인'} ${c.counterpart}`} to={`/contracts/${c.id}`}
      status={contractState(c)} amount={won(c.totalAmount)} menu={menu}
      foot={news && <Link className="btn btn-surface btn-sm" to={news}><Icon name="image" size={14} /> 지금 상황 올리기</Link>}>
      {c.awaitingAcceptance && c.status === 'IN_PROGRESS' && c.role === 'WORKER' && (
        <div className="row ct-order-btns">
          <span className="muted small">서비스로 들어온 외주예요. 수락하면 작업이 시작돼요</span>
          <OrderDecision contract={c} onError={onError} size="sm" />
        </div>
      )}
    </Row>
  )
}

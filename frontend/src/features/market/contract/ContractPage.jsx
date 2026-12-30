import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useLocation, useParams, useSearchParams } from 'react-router-dom'
import { api } from '../../../api.js'
import Modal from '../../../components/Modal.jsx'
import Icon from '../../../components/Icon.jsx'
import { formatDay, formatFull } from '../../../format.js'
import {
  acceptCancel, addRevision, approveMilestone, cancelContract, declineCancel, requestCancel, withdrawCancel, confirmBalance, confirmDeposit, CONTRACT_STATUS, DEPOSIT_MAX, DEPOSIT_MIN,
  deleteReply, deleteReview, fetchContract, markBalanceSent, openWorkspace, replyReview, requestRevision,
  RESPONSE_LABEL, submitMilestone, updateDeposit, updateReview, won, writeReview,
} from './contractApi.js'
import MarketShell from '../common/layout.jsx'
import { useWorkerSide } from '../common/marketPurpose.js'
import { autoApprovePaused, contractFlow, pausedWhy } from '../common/FlowSteps.jsx'
import { openInOrbitApp } from '../common/OrbitApp.jsx'
import OrderDecision from './OrderDecision.jsx'
import { clientMessages, workerMessages } from '../common/studioPaths.js'
import StepTasks, { StepCount, useStepBoard } from './StepTasks.jsx'
import { HelpCard, HoldCard } from './HelpCard.jsx'
import { contractNow, stepCards, stepSay } from './contractNow.js'
import { PortfolioConsent, StepNews, useDevlogs } from './DevlogCard.jsx'
import { newsByStep } from './devlogText.js'
import { timeLeft } from './clientHelpers.js'
import './contract.css'
import { askConfirm } from '../../../components/AskDialog.jsx'
import { menuScope } from '../../../components/AppContextMenu.jsx'

/**
 * 외주 진행 (/contracts/:id). 같은 주소를 의뢰인과 작업자(팀원)가 함께 써요.
 * - 의뢰인(CLIENT): 계약금 보내기, 납품 확인(승인 / 수정 요청), 단계 잔금 보내기, 후기
 * - 작업자(WORKER): 계약금 비율·송금 안내, 계약금·잔금 받았어요, 단계 납품, 후기 답글
 * 화면 순서: 단계 이름 한 줄 → 고른 단계 하나 (할 일 · 지금 상황 · 작업물을 한 줄씩) → 금액·도움.
 * 지금 무엇을 할 차례인지는 단계 안에 한 번만 적어요. 맨 위 진한 줄(NowCard)은 결제·수락처럼 단계 밖의 일에만 나와요.
 */
export default function ContractPage() {
  const { id } = useParams()
  return <ContractView key={id} id={id} /> // 다른 외주로 가면 이전 내용·입력을 남기지 않아요
}

const WAIT = 1500

function ContractView({ id }) {
  const [search] = useSearchParams()
  // 내가 올린 일에서 들어왔으면 왼쪽 메뉴는 "내가 올린 일" 에 머물고, 뒤로 가기도 그 의뢰로
  const fromRequest = useLocation().state?.fromRequest
  const worker = useWorkerSide()
  const [c, setC] = useState(null)
  const logs = useDevlogs(id, !!c && c.status !== 'PENDING_PAYMENT') // 단계마다 보여 줄 지금 상황
  const tasks = useStepBoard(c) // 단계마다 보여 줄 할 일 (Orbit 보드)
  // 할 일·지금 상황까지 와야 한 번에 그려요. 먼저 그리면 작업물 버튼이 떴다가 아래로 밀려나요. 늦으면 WAIT 까지만 기다려요
  const [settled, setSettled] = useState(false)
  const allHere = !!c && logs.ready && tasks.ready
  useEffect(() => {
    if (!c || settled) return undefined
    const t = setTimeout(() => setSettled(true), allHere ? 0 : WAIT)
    return () => clearTimeout(t)
  }, [!c, allHere, settled]) // eslint-disable-line react-hooks/exhaustive-deps
  const [picked, setPicked] = useState(null) // 탭에서 고른 단계 id
  const [error, setError] = useState('')
  const [failed, setFailed] = useState(null) // 누른 버튼 옆에 보여 줄 오류 { at, message }
  const errorBox = useRef(null)
  useEffect(() => {
    if (error) errorBox.current?.scrollIntoView({ behavior: 'smooth', block: 'center' }) // 아래쪽 버튼을 눌렀어도 맨 위 오류가 보이게
  }, [error])
  const [notice, setNotice] = useState(search.get('paid') ? '결제가 끝났어요. 돈은 Orbit이 안전하게 맡아 둘게요.' : search.get('sent') ? '계약금을 보냈다고 전문가에게 알렸어요. 전문가가 확인하면 작업이 시작돼요.' : '')

  useEffect(() => {
    let alive = true
    fetchContract(id)
      .then((v) => alive && setC(v))
      .catch((e) => alive && setError(e.message))
    // 상대가 납품·승인하면 바로 보이게: 화면으로 돌아올 때 + 보는 동안 5초마다 새로 받아요
    const refresh = () => document.visibilityState !== 'hidden'
      && fetchContract(id).then((v) => alive && setC(v)).catch(() => {})
    const timer = setInterval(refresh, 5000)
    window.addEventListener('focus', refresh)
    document.addEventListener('visibilitychange', refresh)
    return () => {
      alive = false
      clearInterval(timer)
      window.removeEventListener('focus', refresh)
      document.removeEventListener('visibilitychange', refresh)
    }
  }, [id])

  // 단계가 많아 옆으로 넘칠 때: 보고 있는 단계의 탭이 보이게
  const tabs = useRef(null)
  const nowId = c?.milestones.find((m) => m.status !== 'APPROVED')?.id
  useEffect(() => {
    const on = tabs.current?.querySelector('[aria-selected="true"]')
    if (on) tabs.current.scrollLeft = on.offsetLeft - tabs.current.offsetLeft - (tabs.current.clientWidth - on.clientWidth) / 2
  }, [picked, nowId, settled || allHere])

  /** 버튼 하나 = 서버 한 번. 성공하면 서버가 돌려준 최신 화면으로 바꿔요. at 을 주면 오류를 맨 위가 아니라 그 자리(Failed)에 보여요 */
  const acting = useRef(false)
  const act = useCallback(async (fn, done, at) => {
    if (acting.current) return false // 두 번 눌러도 한 번만 보내요
    acting.current = true
    setError('')
    setFailed(null)
    setNotice('')
    try {
      const res = await fn()
      const next = res?.contract ?? res
      setC(next)
      setNotice(typeof done === 'function' ? done(res) : done || '')
      return true
    } catch (e) {
      if (at) setFailed({ at, message: e.message })
      else setError(e.message)
      return false
    } finally {
      acting.current = false
    }
  }, [])

  if (!c || !(settled || allHere)) {
    return (
      // 내 역할을 알기 전이라 방금 보던 쪽 메뉴를 그대로 둬요. 목록으로 가는 버튼은 못 불러왔을 때만 (불러오는 동안 떴다 사라지지 않게)
      <MarketShell mode={worker ? 'studio' : 'market'}><div className="ct-page">
        {error ? (
          <>
            <p className="error-banner" role="alert">{error}</p>
            <div className="row"><Link className="btn btn-surface" to={`/contracts?tab=${worker ? 'WORKER' : 'CLIENT'}`}>외주 목록으로</Link></div>
          </>
        ) : <p className="muted mk-wait">불러오는 중…</p>}
      </div></MarketShell>
    )
  }

  const client = c.role === 'CLIENT'
  // 아직 수락하지 않은 서비스 주문은 의뢰함에 있어요
  const inInbox = !client && c.source === 'PACKAGE' && (c.awaitingAcceptance || c.status === 'PENDING_PAYMENT')
  const st = CONTRACT_STATUS[c.status] ?? { label: c.status, tone: '' }
  const nextId = c.milestones.find((m) => m.status !== 'APPROVED')?.id
  const working = c.status === 'IN_PROGRESS' || c.status === 'COMPLETED'
  const news = logs.page ? newsByStep(logs.page.items, c.milestones) : {}
  // 이 단계의 할 일을 다 끝냈으면: 아직 안 알렸으면 상황 올리기('share'), 알렸으면 작업물 보내기('submit')를 권해요
  const next = tasks.board && logs.page ? contractNow(c, tasks.board.columns, logs.page.lastSharedAt).next : null
  const steps = c.milestones.map((m, i) => ({ m, n: i + 1, items: news[m.id] ?? [], cards: tasks.board ? stepCards(tasks.board.columns, i + 1) : [] }))
  // 보여 줄 단계 하나: 고른 것, 안 골랐으면 지금 하는 단계. 다 끝난 일은 눌러야 펼쳐요
  const openId = picked ?? (c.status === 'COMPLETED' ? null : nextId)
  const open = steps.find((x) => x.m.id === openId)
  const openNow = open?.m.id === nextId
  const consent = c.status === 'COMPLETED' && logs.page && (
    <Sec title="포트폴리오" id="ct-portfolio"><PortfolioConsent c={c} client={client} logs={logs} /></Sec>
  )
  const cancelOpen = c.cancelRequest?.status === 'OPEN'
  const cancelCard = <CancelCard c={c} client={client} act={act} />
  const hasCancel = c.payMode === 'ESCROW' && c.status === 'IN_PROGRESS'
  // 작업하는 동안의 할 일은 단계 안에, 취소 요청은 그 카드에 적혀 있어요
  const showNow = c.status !== 'IN_PROGRESS' || c.awaitingAcceptance || (c.payMode !== 'ESCROW' && !cancelOpen)

  return (
    <MarketShell mode={client ? 'market' : 'studio'} active={inInbox ? '/studio' : undefined}><div className="ct-page">
      {client && fromRequest ? (
        <Link className="muted small ct-back" to={`/market/requests/${fromRequest}`} state={{ mine: true }}>← 의뢰 보기</Link>
      ) : (
        <Link className="muted small ct-back" to={client ? '/contracts?tab=CLIENT' : inInbox ? '/studio' : '/contracts?tab=WORKER'}>
          {client ? '← 맡긴 일' : inInbox ? '← 일이 들어왔어요' : '← 진행 중인 일들'}
        </Link>
      )}

      <header className="ct-head">
        <div>
          <h1 className="title">{c.title}</h1>
          <p className="muted">{client ? `전문가 ${c.worker.name}` : `의뢰인 ${c.client.name}`} · {st.label}</p>
        </div>
        <div className="ct-head-btns">
          {!client && c.workspaceTeamId && <Link className="btn btn-surface" to={`/teams/${c.workspaceTeamId}/board`} onClick={openInOrbitApp}>작업 공간</Link>}
          <Link className="btn btn-surface" to={client ? clientMessages(c.threadId) : workerMessages(c.threadId)}><Icon name="chat" size={16} /> 채팅</Link>
        </div>
      </header>

      {notice && <p className="ok-banner" role="status">{notice}</p>}
      {error && <p className="error-banner" role="alert" ref={errorBox}>{error}</p>}

      <div className="ct-flow">
        {showNow && <NowCard c={c} client={client} act={act} onError={setError} openId={openId} onPick={setPicked} />}
        {/* 답을 기다리는 취소 요청·멈춘 자동 확정은 접지 않고 바로 보여요 */}
        {cancelOpen && cancelCard}
        <HoldCard c={c} act={act} />
        {c.payMode !== 'ESCROW' && c.status !== 'CANCELLED' && c.status !== 'COMPLETED' && <TransferCard c={c} client={client} act={act} />}

        {c.status === 'COMPLETED' && (
          <div className="ct-ending">
            {consent}
            <ReviewCard c={c} client={client} act={act} failed={failed} />
          </div>
        )}

        <section className="ct-stage" aria-label="진행 단계">
          <div className="ct-steps" role="tablist" ref={tabs} aria-label="단계 고르기">
            {steps.map(({ m, items }, i) => {
              const on = m.id === openId
              const unseen = client && !on && items.some((d) => !d.readAt || (d.question && !d.answer))
              return (
                <button key={m.id} type="button" role="tab" id={`tab-${m.id}`} aria-selected={on} aria-controls={`ms-${m.id}`}
                  className={`ct-step is-${m.status.toLowerCase()}${m.id === nextId && c.status === 'IN_PROGRESS' ? ' is-next' : ''}`} onClick={() => setPicked(on && c.status === 'COMPLETED' ? null : m.id)}>
                  <i aria-hidden="true">{m.status === 'APPROVED' ? <Icon name="check" size={13} /> : i + 1}</i>
                  <span>{m.title}</span>
                  {unseen && <em aria-label="새 상황이 있어요" />}
                </button>
              )
            })}
          </div>
          {open && (
            <MilestoneItem key={open.m.id} m={open.m} c={c} client={client} isNext={openNow} act={act} failed={failed} finished={openNow && next === 'submit'}
              news={logs.page && <StepNews key={openNow ? 'now' : 'past'} c={c} client={client} logs={logs} items={open.items} active={working && openNow}
                doneCards={openNow && next === 'share' ? open.cards : null} />}
              late={lateDays(open.m, c)}
              todo={client ? openNow && <StepCount tasks={tasks} n={open.n} />
                : !c.workspaceTeamId && openNow && working ? <WorkspaceCard c={c} act={act} />
                  : <StepTasks tasks={tasks} n={open.n} dueDate={open.m.dueDate} active={c.status === 'IN_PROGRESS' && !c.awaitingAcceptance && openNow && open.m.status !== 'SUBMITTED'} />} />
          )}
        </section>

        {c.status !== 'COMPLETED' && <ReviewCard c={c} client={client} act={act} failed={failed} />}

        {/* 가끔 확인하는 것: 요약만 보이고 누르면 펼쳐요 */}
        <div className="ct-more">
          <More title="금액" note={won(c.totalAmount)}><MoneyCard c={c} client={client} /></More>
          <More title="도움이 필요해요"><HelpCard c={c} act={act} cancel={hasCancel && !cancelOpen && cancelCard} /></More>
        </div>
      </div>
    </div></MarketShell>
  )
}

/** 누른 버튼 바로 아래에 뜨는 오류. 화면 밖이면 보이는 데까지 내려가요 */
function Failed({ failed, at }) {
  const box = useRef(null)
  const show = failed?.at === at
  useEffect(() => {
    if (show) box.current?.scrollIntoView({ behavior: 'smooth', block: 'nearest' })
  }, [show, failed])
  return show ? <p className="error-banner ct-failed" role="alert" ref={box}>{failed.message}</p> : null
}

/** 외주 화면의 한 구역 */
function Sec({ title, id, children }) {
  return (
    <section className="ct-sec" id={id}>
      <h2>{title}</h2>
      {children}
    </section>
  )
}

/** 맨 아래 접어 둔 한 줄: 왼쪽 이름, 오른쪽 요약 */
function More({ title, note, children }) {
  return (
    <details>
      <summary><b>{title}</b>{note && <span>{note}</span>}<Icon name="chevronDown" size={16} /></summary>
      <div>{children}</div>
    </details>
  )
}

/** 단계 마감이 지났는데 납품이 없는 날 수 (진행 중이고 아직 납품 전인 단계만, 한국 날짜) */
function lateDays(m, c) {
  if (c.status !== 'IN_PROGRESS' || !m.dueDate || !['WAITING', 'REVISION'].includes(m.status)) return 0
  const today = new Date(Date.now() + 9 * 3600e3).toISOString().slice(0, 10)
  if (m.dueDate >= today) return 0
  return Math.round((new Date(`${today}T00:00:00Z`) - new Date(`${m.dueDate}T00:00:00Z`)) / 86400e3)
}

/** 승인 전 확인 목록: 의뢰인이 납품을 승인하기 전에 스스로 확인할 것 */
const APPROVE_CHECKS = [
  { key: 'open', text: '작업물 설명의 링크·파일을 직접 열어 봤어요' },
  { key: 'scope', text: '이 단계에서 하기로 한 기능·작업물이 다 들어 있어요' },
  { key: 'device', text: '실제로 쓸 환경(휴대폰·PC·브라우저)에서 확인했어요' },
  { key: 'files', text: '필요한 원본(소스 코드·디자인 파일)을 받았거나 받을 방법을 알아요' },
  { key: 'money', text: '확정하면 이 단계 돈이 지급되고 되돌릴 수 없다는 걸 알아요' },
]
const checkKey = (id) => `orbit.market.approve-checks.${id}`
function readChecks(id) {
  try {
    return JSON.parse(localStorage.getItem(checkKey(id)) ?? '{}') ?? {}
  } catch {
    return {}
  }
}

function ApproveChecklist({ m, c, checks, setChecks }) {
  const done = APPROVE_CHECKS.filter((x) => checks[x.key]).length
  const toggle = (k) => setChecks((prev) => {
    const next = { ...prev, [k]: !prev[k] }
    try {
      localStorage.setItem(checkKey(m.id), JSON.stringify(next))
    } catch {
      // 저장소를 못 쓰면 이번 화면에서만 기억해요
    }
    return next
  })
  const revLeft = c.revisions - c.revisionsUsed
  return (
    <details className="ct-check ct-fold">
      <summary>확정하기 전에 확인할 것 <span className="num">{done}/{APPROVE_CHECKS.length}</span></summary>
      <ul>
        {APPROVE_CHECKS.map((x) => (
          <li key={x.key}>
            <label>
              <input type="checkbox" checked={!!checks[x.key]} onChange={() => toggle(x.key)} />
              <span>{x.key === 'money' ? `확정하면 ${won(m.gross)}이 지급되고 되돌릴 수 없다는 걸 알아요` : x.text}</span>
            </label>
          </li>
        ))}
      </ul>
      <p className="muted small">
        {revLeft > 0 ? `고칠 곳이 있으면 "수정 요청" 을 눌러요. 무료 수정은 ${revLeft}회 남았어요.` : '고칠 곳이 있으면 확정하기 전에 메시지로 먼저 합의해 주세요.'}
      </p>
    </details>
  )
}

/**
 * 금액 구역: 지금 돈이 어디 있는지 한 문장 + 영수증처럼 한 줄씩. 단계별 금액은 단계 목록에서 봐요.
 * 안전결제(ESCROW)는 Orbit 이 맡아 둔 돈, 예전 직접 송금(DIRECT)은 보낸 돈·남은 돈으로 보여요.
 */
function MoneyCard({ c, client }) {
  const escrow = c.payMode === 'ESCROW'
  const cancelled = c.status === 'CANCELLED'
  const unpaid = c.status === 'PENDING_PAYMENT'
  const paid = c.receivedTotal
  const receipt = escrow && !client && paid > 0 // 전문가가 받은 돈이 있으면 지급 금액 - 수수료 = 실수령액 으로 보여요
  const sumPaid = (key) => c.milestones.reduce((n, m) => n + (m.settlement?.status === 'PAID' ? (m.settlement[key] ?? 0) : 0), 0)
  const fee = sumPaid('fee')
  const left = c.revisions - c.revisionsUsed
  const rows = [
    // 영수증이면 전체 금액이 맨 위. 다 받았으면 지급 금액과 같은 숫자라서 빼요
    receipt && c.totalAmount !== paid && ['전체 금액', won(c.totalAmount)],
    escrow && client && paid > 0 && ['전문가에게 간 돈', won(paid)],
    escrow && c.heldAmount > 0 && ['Orbit이 맡아 둔 돈', won(c.heldAmount)],
    !escrow && c.depositPct > 0 && [`계약금 ${c.depositPct}%`, won(c.depositAmount)],
    !escrow && paid > 0 && [client ? '보낸 돈' : '받은 돈', won(paid)],
    !escrow && !cancelled && paid > 0 && c.totalAmount > paid && ['남은 돈', won(c.totalAmount - paid)],
    c.refundedAmount > 0 && ['환불', won(c.refundedAmount)],
    receipt && ['지급 금액', won(paid)],
    receipt && [`Orbit 수수료 (${c.feePct}%)`, fee > 0 ? `-${won(fee)}` : won(0)],
  ].filter(Boolean)
  return (
    <div className="ct-money">
      <p className="ct-money-say">{moneyText({ c, client, escrow, cancelled, unpaid, paid })}</p>
      <dl>
        {rows.map(([label, value]) => (
          <div key={label}><dt>{label}</dt><dd className="num">{value}</dd></div>
        ))}
        <div className="is-total"><dt>{receipt ? '실수령액' : '전체 금액'}</dt><dd className="num">{won(receipt ? sumPaid('amount') : c.totalAmount)}</dd></div>
      </dl>
      {!cancelled && c.status !== 'COMPLETED' && (
        <ul className="ct-money-notes">
          <li>{left >= 0 ? `무료 수정은 ${left}번 남았어요. (모두 ${c.revisions}번)` : `무료 수정 ${c.revisions}번을 다 쓰고 ${-left}번 더 했어요.`}</li>
          <li>작업물을 받고 {c.autoApproveDays}일 동안 답이 없으면 자동으로 확정돼요.</li>
        </ul>
      )}
    </div>
  )
}

/** 금액 구역 맨 위 문장: 지금 돈이 어디 있는지 */
function moneyText({ c, client, escrow, cancelled, unpaid, paid }) {
  if (cancelled) return c.refundedAmount > 0 ? `취소돼서 ${won(c.refundedAmount)}이 ${client ? '' : '의뢰인에게 '}환불돼요.` : '취소된 일이에요.'
  if (unpaid) return client ? '아직 결제하기 전이에요.' : '의뢰인이 아직 결제하기 전이에요.'
  if (c.status === 'COMPLETED') return client ? '전문가에게 돈이 모두 전달됐어요.' : '돈을 모두 받았어요.'
  if (!escrow) return paid > 0 ? `지금까지 ${won(paid)}을 ${client ? '보냈어요' : '받았어요'}.` : client ? '전문가에게 직접 보내는 방식이에요.' : '의뢰인에게 직접 받는 방식이에요.'
  if (c.heldAmount > 0) return client ? '돈은 Orbit이 맡아 두고 있어요. 단계를 확정할 때마다 전문가에게 보내 드려요.' : '돈은 Orbit이 맡아 두고 있어요. 의뢰인이 단계를 확정할 때마다 보내 드려요.'
  return `전체 금액은 ${won(c.totalAmount)}이에요.`
}

/** 맨 위 한 줄: 지금 무슨 상태이고 누가 무엇을 할 차례인지 + 버튼. 내 차례면 진한 색 */
function Now({ waiting, tone, title, children, actions }) {
  return (
    <section className={`sheet ct-now${waiting ? ' is-waiting' : ''}${tone ? ` is-${tone}` : ''}`}>
      <div className="ct-now-text">
        <Icon name={tone === 'done' ? 'checkCircle' : waiting ? 'clock' : 'arrowRight'} size={18} />
        <div>
          <h2>{title}</h2>
          {children && <p className="muted">{children}</p>}
        </div>
      </div>
      {actions && <div className="ct-now-actions">{actions}</div>}
    </section>
  )
}

function NowCard({ c, client, act, onError, openId, onPick }) {
  const sent = c.payment?.status === 'SENT'
  const { now } = contractFlow(c, client)
  if (c.awaitingAcceptance && c.status === 'IN_PROGRESS') {
    // 서비스 주문: 결제는 끝났고 작업자가 수락해야 시작돼요
    return (
      <Now waiting={client} title={client ? '전문가가 외주를 확인하고 있어요' : '새 외주예요. 수락하면 작업이 시작돼요'}
        actions={!client && <OrderDecision contract={c} onError={onError} />}>
        {client
          ? '수락하면 메시지가 열리고 작업이 시작돼요. 거절되면 결제한 금액은 전액 환불돼요.'
          : '수락하면 작업 공간이 생기고 진행 중인 일들로 옮겨 가요. 거절하면 사유가 의뢰인에게 가고, 결제 금액은 전액 환불돼요.'}
      </Now>
    )
  }
  const cancel = async () => {
    if (await askConfirm({ title: '외주 취소', description: `${c.payMode === 'ESCROW' ? '결제하기 전' : '계약금을 받기 전'} 외주를 취소할까요?\n되돌릴 수 없어요.`, confirmText: '외주 취소', danger: true, cancelText: '닫기' })) {
      act(() => cancelContract(c.id), '외주를 취소했어요')
    }
  }
  const received = async () => {
    if (await askConfirm({ title: '계약금 입금 확인', description: `통장에서 계약금 ${won(c.depositAmount)}이 들어온 걸 확인했나요?\n확인하면 작업이 시작돼요.`, confirmText: '확인했어요' })) {
      act(() => confirmDeposit(c.id), '계약금을 받았다고 기록했어요. 외주별 작업 공간을 만들었고, AI 가 단계별 할 일을 쪼개 넣는 중이에요 (몇 초 뒤 보드에서 확인).')
    }
  }
  if (c.status === 'PENDING_PAYMENT' && c.payMode === 'ESCROW') {
    return (
      <Now waiting={!client} title={client ? `${won(c.totalAmount)}을 결제하면 작업이 시작돼요` : '의뢰인의 결제를 기다리고 있어요'}
        actions={(
          <>
            <button type="button" className="btn btn-ghost" onClick={cancel}>외주 취소</button>
            {client && c.payment && <Link className="btn btn-primary" to={`/market/pay/${c.payment.orderId}`}>결제하기</Link>}
          </>
        )}>
        {c.payment?.dueAt ? `${formatFull(c.payment.dueAt)}까지 결제하지 않으면 자동으로 취소돼요.` : '결제한 돈은 Orbit 이 보관해요.'}
      </Now>
    )
  }
  if (c.status === 'PENDING_PAYMENT') {
    const title = client
      ? sent ? '전문가가 계약금을 확인하면 작업이 시작돼요' : `계약금 ${won(c.depositAmount)}을 보내면 작업이 시작돼요`
      : sent ? '의뢰인이 계약금을 보냈다고 했어요. 통장을 확인해 주세요' : '의뢰인의 계약금을 기다리고 있어요'
    return (
      <Now waiting={client === sent} title={title}
        actions={(
          <>
            {(!client || !sent) && <button type="button" className="btn btn-ghost" onClick={cancel}>외주 취소</button>}
            {client && c.payment && !sent && (
              <Link className="btn btn-primary" to={`/market/pay/${c.payment.orderId}`}>계약금 보내기</Link>
            )}
            {!client && (
              <button type="button" className={`btn ${sent ? 'btn-primary' : 'btn-surface'}`} onClick={received}>
                계약금 {won(c.depositAmount)} 받았어요
              </button>
            )}
          </>
        )}>
        {sent
          ? `보냈다고 표시한 시각 ${formatFull(c.payment.sentAt)}`
          : `Orbit 은 돈을 받지 않아요. 의뢰인이 전문가에게 직접 보내요.${c.payment?.dueAt ? ` ${formatFull(c.payment.dueAt)}까지 보내지 않으면 자동으로 취소돼요.` : ''}`}
      </Now>
    )
  }
  if (c.status === 'CANCELLED') {
    return (
      <Now tone="done" title="취소된 외주예요">
        {c.refundedAmount > 0 && `${client ? `결제한 돈 중 ${won(c.refundedAmount)}이 환불돼요.` : `의뢰인에게 ${won(c.refundedAmount)}이 환불돼요.`} 작업물 기록과 작업 공간은 그대로 남아 있어요.`}
      </Now>
    )
  }
  const done = c.status === 'COMPLETED'
  const go = done ? null : now.action // 끝난 뒤에는 바로 아래에 리뷰 칸이 있어요
  const step = go?.scrollTo?.startsWith('ms-') ? Number(go.scrollTo.slice(3)) : null // 그 단계 탭을 열어요. 이미 열려 있으면 버튼이 없어도 돼요
  return (
    <Now waiting={now.waiting} tone={done ? 'done' : ''} title={now.text}
      actions={go && step !== openId && (go.to
        ? <Link className="btn btn-primary" to={go.to} onClick={go.to.startsWith('/teams/') ? openInOrbitApp : undefined}>{go.label}</Link>
        : (
          <button type="button" className="btn btn-primary"
            onClick={() => (step ? onPick(step) : document.getElementById(go.scrollTo)?.scrollIntoView({ behavior: 'smooth', block: 'start' }))}>{go.label}</button>
        ))}>
      {done && now.waiting ? `${formatDay(c.completedAt)}에 모든 단계가 끝났어요` : now.sub}
    </Now>
  )
}

/** 보낸 작업물의 상태. 의뢰인이 확정해야 등록된 작업물이 돼요 (수정 요청은 아래 답 칸에 적혀 있어요) */
function subState(s, client) {
  if (!s.response) return <span className="pill warn">{client ? '확인해 주세요' : '확인 요청 중'}</span>
  return <span className="pill good">등록된 작업물</span>
}

/** 단계 안의 한 줄: 왼쪽 이름, 오른쪽 내용. 내용이 비면 줄도 안 보여요 (contract.css) */
function Row({ label, children }) {
  return <div className="ct-row"><h3>{label}</h3><div>{children}</div></div>
}

function MilestoneItem({ m, c, client, isNext, act: run, failed, news, todo, finished, late }) {
  const [note, setNote] = useState('')
  const [mode, setMode] = useState(null) // null | 'revision' | 'submit' (작업물 쓰는 칸을 펼침)
  const act = (fn, done) => run(fn, done, `ms-${m.id}`) // 오류는 이 단계의 버튼 아래에
  const paused = autoApprovePaused(c) // 취소 요청·문의가 풀리기 전: 확정은 못 하고 수정 요청만 (서버와 같은 기준)
  const canRevise = c.revisions > c.revisionsUsed // 무료 수정을 다 쓰면 서버도 막아요
  const running = c.status === 'IN_PROGRESS'
  const canSubmit = !client && running && isNext && (m.status === 'WAITING' || m.status === 'REVISION')
  const canRespond = client && running && m.status === 'SUBMITTED'

  const submit = async () => {
    if (await act(() => submitMilestone(c.id, m.id, note), `'${m.title}' 단계 확인을 요청했어요. 의뢰인이 확정하면 작업물이 등록돼요.`)) {
      setNote('')
      setMode(null)
    }
  }
  const approve = () => act(() => approveMilestone(c.id, m.id, note),
    c.payMode === 'ESCROW' ? `'${m.title}' 단계를 확정했어요. 보관 중인 ${won(m.gross)}이 전문가에게 지급돼요.`
      : m.gross > 0 ? `'${m.title}' 단계를 확정했어요. 잔금 ${won(m.gross)}을 전문가에게 보내 주세요.` : `'${m.title}' 단계를 확정했어요.`)
  // 승인 전 확인 목록 (이 브라우저에 단계별로 기억). 다 체크하지 않아도 승인은 되지만 한 번 더 물어봐요
  const [checks, setChecks] = useState(() => readChecks(m.id))
  const checkedApprove = async () => {
    const left = APPROVE_CHECKS.length - APPROVE_CHECKS.filter((x) => checks[x.key]).length
    if (left > 0 && !(await askConfirm({ title: '단계 확정', confirmText: '그래도 확정',
      description: `확인 목록에 아직 체크하지 않은 항목이 ${left}개 있어요.\n확정하면 ${won(m.gross)}이 지급되고 되돌릴 수 없어요. 그래도 확정할까요?` }))) return
    approve()
  }
  const balanceSent = () => act(() => markBalanceSent(c.id, m.id), `잔금을 보냈다고 전문가에게 알렸어요.`)
  const balanceReceived = async () => {
    if (await askConfirm({ title: '잔금 입금 확인', description: `'${m.title}' 잔금 ${won(m.settlement.gross)}이 통장에 들어온 걸 확인했나요?`, confirmText: '확인했어요' })) {
      act(() => confirmBalance(c.id, m.id), '잔금을 받았다고 기록했어요.')
    }
  }
  const revise = async () => {
    const ok = await act(() => requestRevision(c.id, m.id, note), '수정을 요청했어요.')
    if (ok) {
      setNote('')
      setMode(null)
    }
  }

  const approved = m.status === 'APPROVED'
  const payout = m.settlement && c.payMode === 'ESCROW' ? <PayoutLine m={m} client={client} feePct={c.feePct} /> : null
  const subs = m.submissions.map((s, i) => (
    <li key={s.id}>
      {s.response !== 'REVISION' && <p className="ct-sub-state">{subState(s, client)}</p>}
      <p>{s.note ? <Linkify text={s.note} /> : <span className="muted">(설명 없음)</span>}</p>
      <p className="muted small">{m.submissions.length > 1 && `${i + 1}번째 · `}{s.submittedBy} · {formatFull(s.submittedAt)}</p>
      {s.response && (
        <div className={`ct-resp is-${s.response.toLowerCase()}`}>
          <p className="small"><strong>{RESPONSE_LABEL[s.response]}</strong> <span className="muted">· {formatFull(s.respondedAt)}</span></p>
          {s.responseNote && <p>{s.responseNote}</p>}
        </div>
      )}
    </li>
  ))
  const balance = m.settlement && c.payMode !== 'ESCROW' && <BalanceLine m={m} client={client} onSent={balanceSent} onReceived={balanceReceived} />
  const left = m.status === 'SUBMITTED' && m.autoApproveAt ? timeLeft(m.autoApproveAt) : null
  // 도움 요청·취소 요청이 열려 있으면 서버가 자동 확정을 멈춰요
  const auto = m.status === 'SUBMITTED' && (m.autoApproveAt || (client && paused)) && (
    <p className={`ct-auto${client && left?.urgent && !paused ? ' is-urgent' : ''}`}>
      {paused ? (client ? `${pausedWhy(c)} 확정할 수 없어요.${canRevise ? ' 고칠 곳이 있으면 수정 요청은 보낼 수 있어요.' : ''}` : `${pausedWhy(c)} 자동 확정이 멈춰 있어요.`)
        : `${formatFull(m.autoApproveAt)}까지 답이 없으면 자동으로 확정되고 돈이 지급돼요.${client && left ? ` (${left.text} 남음)` : ''}`}
    </p>
  )
  // 무료 수정을 다 썼으면 (처음부터 0회인 외주도) 요청을 쓰기 전부터 알려요
  const noRevisions = !canRevise && (
    <p className="ct-norev muted small"><b>수정 횟수 없음</b> · 추가적인 수정은 <Link to={clientMessages(c.threadId)}>메시지</Link>를 통해 작업자와 합의하여 해결하셔야 합니다.</p>
  )
  const giveRevision = async () => {
    if (await askConfirm({ title: '수정 횟수 늘리기', confirmText: '1회 늘리기',
      description: '무료 수정을 1회 늘릴까요?\n의뢰인이 수정을 한 번 더 요청할 수 있어요. 늘린 횟수는 다시 줄일 수 없어요.' })) {
      act(() => addRevision(c.id), '수정 횟수를 1회 늘렸어요. 의뢰인에게 알림이 갔어요.')
    }
  }
  const moreRevision = !client && running && m.status === 'SUBMITTED' && !canRevise && (
    <div className="ct-submit">
      <button type="button" className="btn btn-surface" onClick={giveRevision}>수정 횟수 1회 늘리기</button>
      <span>남은 무료 수정이 없어요. <Link to={workerMessages(c.threadId)}>메시지</Link>로 추가 수정에 합의했다면 늘려 주세요.</span>
    </div>
  )
  const respond = canRespond && (mode === 'revision' ? (
    <div className="ct-action">
      <textarea className="textarea" rows={3} value={note} autoFocus onChange={(e) => setNote(e.target.value)}
        placeholder="무엇을 고쳐야 하는지 적어 주세요" aria-label={`${m.title} 수정 요청`} />
      <div className="row">
        <button type="button" className="btn btn-ghost" onClick={() => { setMode(null); setNote('') }}>돌아가기</button>
        <button type="button" className="btn btn-primary" onClick={revise} disabled={!note.trim() || !canRevise}>수정 요청 보내기</button>
      </div>
      {noRevisions}
    </div>
  ) : (
    <>
      <div className="row ct-respond">
        {!paused && <button type="button" className="btn btn-primary" onClick={checkedApprove}>확정하기{m.gross > 0 ? (c.payMode === 'ESCROW' ? ` (${won(m.gross)} 지급)` : ` (잔금 ${won(m.gross)})`) : ''}</button>}
        <button type="button" className="btn btn-surface" disabled={!canRevise} onClick={() => setMode('revision')}>수정 요청</button>
      </div>
      {noRevisions}
      {!paused && <ApproveChecklist m={m} c={c} checks={checks} setChecks={setChecks} />}
    </>
  ))
  const send = canSubmit && (mode === 'submit' ? (
    <div className="ct-action">
      <textarea className="textarea" rows={3} value={note} autoFocus onChange={(e) => setNote(e.target.value)}
        placeholder="작업물 설명과 링크" aria-label={`${m.title} 작업물 설명`} />
      <p className="muted small">보내면 의뢰인에게 확인 요청이 가요. 의뢰인이 확정하면 작업물로 등록되고, 고칠 곳이 있으면 수정 요청이 와요.</p>
      <div className="row">
        <button type="button" className="btn btn-ghost" onClick={() => setMode(null)}>닫기</button>
        <button type="button" className="btn btn-primary" onClick={submit}>확인 요청 보내기</button>
      </div>
    </div>
  ) : (
    <div className="ct-submit">
      <button type="button" className={`btn ${finished ? 'btn-primary' : 'btn-surface'}`} onClick={() => setMode('submit')}>{m.status === 'REVISION' ? '고쳐서 다시 보내기' : '작업물 보내기'}</button>
      {m.gross > 0 && c.payMode === 'ESCROW' && <span>확정되면 {won(m.gross)}을 받아요</span>}
    </div>
  ))
  const fail = <Failed failed={failed} at={`ms-${m.id}`} />
  // 끝난 단계는 보낸 것을 모두, 하는 중이면 마지막 것만 보이고 나머지는 접어요
  const work = (subs.length > 0 || payout || balance || send) && (
    <Row label="작업물">
      {subs.length > 0 && <ul className="ct-subs">{approved ? subs : subs.slice(-1)}</ul>}
      {!approved && subs.length > 1 && (
        <details className="ct-fold">
          <summary>이전 작업물 {subs.length - 1}개</summary>
          <ul className="ct-subs">{subs.slice(0, -1)}</ul>
        </details>
      )}
      {balance}
      {payout}
      {respond}
      {moreRevision}
      {!canSubmit && fail}
      {auto}
      {send}
      {canSubmit && fail}
    </Row>
  )

  return (
    <div id={`ms-${m.id}`} role="tabpanel" aria-labelledby={`tab-${m.id}`} className="ct-panel"
      ref={menuScope(() => {
        const bal = c.payMode !== 'ESCROW' ? m.settlement : null
        const focusNote = () => { const box = document.querySelector(`#ms-${m.id} .ct-action textarea`); box?.scrollIntoView({ block: 'center' }); box?.focus() }
        return {
          title: m.title,
          items: [
            canSubmit && { key: 'ms-write', label: '작업물 설명 쓰기', icon: 'edit', onSelect: () => { setMode('submit'); setTimeout(focusNote) } },
            canRespond && !paused && mode !== 'revision' && { key: 'ms-ok', label: '확정하기', icon: 'check', onSelect: async () => { if (await askConfirm({ title: '단계 확정', description: `'${m.title}' 단계를 확정할까요?`, confirmText: '확정' })) approve() } },
            canRespond && canRevise && { key: 'ms-rev', label: '수정 요청 쓰기', icon: 'restore', onSelect: () => { setMode('revision'); setTimeout(focusNote) } },
            bal && client && bal.status !== 'PAID' && bal.status !== 'SENT' && { key: 'ms-sent', label: '잔금 보냈어요', icon: 'send', onSelect: async () => { if (await askConfirm({ title: '잔금 보냄', description: `'${m.title}' 잔금 ${won(bal.gross)}을 보냈다고 알릴까요?`, confirmText: '알리기' })) balanceSent() } },
            bal && !client && bal.status !== 'PAID' && { key: 'ms-got', label: '잔금 받았어요', icon: 'checkCircle', onSelect: balanceReceived },
          ],
        }
      })}>
      <header className="ct-step-head">
        <h2>{stepSay(m, { client, isNext, late, status: c.status, paused, canRevise })}</h2>
        <span className="num">{[!approved && m.dueDate && `${formatDay(m.dueDate)}까지`, m.gross > 0 && won(m.gross)].filter(Boolean).join(' · ')}</span>
      </header>
      {canRespond ? <>{work}{news && <Row label="지금 상황">{news}</Row>}</> : (
        <>
          {!approved && m.status !== 'SUBMITTED' && <Row label="할 일">{todo}</Row>}
          {(approved || isNext) && news && <Row label={approved ? '올린 상황' : '지금 상황'}>{news}</Row>}
          {work}
        </>
      )}
    </div>
  )
}

/**
 * 결제 뒤 취소 (안전결제). 납품이 없으면 바로 취소(전액 환불), 납품이 있으면 이유를 적어 요청하고 상대가 수락하거나 24시간 답이 없으면 취소돼요 (크몽처럼).
 * 이미 승인되어 지급된 단계는 그대로고, 환불하고 남은 보관금은 작업자에게 지급돼요 (수수료 제외).
 */
function CancelCard({ c, client, act }) {
  const [open, setOpen] = useState(false)
  const [reason, setReason] = useState('')
  if (c.payMode !== 'ESCROW' || c.status !== 'IN_PROGRESS') return null
  const me = client ? 'CLIENT' : 'WORKER'
  const req = c.cancelRequest?.status === 'OPEN' ? c.cancelRequest : null
  const declined = c.cancelRequest?.status === 'DECLINED' ? c.cancelRequest : null
  const held = c.heldAmount

  const cancelNow = async () => {
    if (await askConfirm({ title: '외주 취소', description: `작업을 시작하기 전이라 바로 취소할 수 있어요.\n보관 중인 ${won(held)}이 의뢰인에게 전액 환불돼요. 취소할까요?`, confirmText: '외주 취소', danger: true, cancelText: '닫기' })) {
      act(() => cancelContract(c.id), '외주를 취소했어요. 보관금을 환불해요.')
    }
  }
  const send = async () => {
    const ok = await act(() => requestCancel(c.id, { reason }), '취소를 요청했어요. 상대가 답하면 알려 드려요.')
    if (ok) {
      setOpen(false)
      setReason('')
    }
  }
  const accept = async () => {
    if (await askConfirm({ title: '취소 수락', confirmText: '수락', cancelText: '닫기', danger: true, description: `취소를 수락할까요?\n보관 중인 ${won(req.refundAmount)}이 의뢰인에게 전액 환불돼요. 이미 확정된 단계의 지급은 그대로예요. 되돌릴 수 없어요.` })) {
      act(() => acceptCancel(c.id), '취소를 수락했어요. 보관금을 환불해요.')
    }
  }

  return (
    <section className="sheet ct-cancel" id="ct-cancel">
      <h2>취소·환불</h2>
      {req ? (
        <>
          <p>
            <strong>{req.requestedBy === me ? '내가 취소를 요청했어요' : `${client ? '전문가가' : '의뢰인이'} 취소를 요청했어요`}</strong>
          </p>
          <p className="muted small">이유: {req.reason}</p>
          <p className="small">
            의뢰인 환불 <strong className="num">{won(req.refundAmount)}</strong> (보관 중인 돈 전액)
          </p>
          <p className="muted small">
            {formatFull(req.expiresAt)}까지 답이 없으면 요청대로 자동으로 취소돼요. 그동안은 자동 확정이 멈춰요.
          </p>
          <div className="row">
            {req.requestedBy === me ? (
              <button type="button" className="btn btn-secondary" onClick={() => act(() => withdrawCancel(c.id), '요청을 거뒀어요.')}>요청 거두기</button>
            ) : (
              <>
                <button type="button" className="btn btn-surface" onClick={() => act(() => declineCancel(c.id), '취소 요청을 거절했어요. 계속 진행해요.')}>거절</button>
                <button type="button" className="btn btn-primary" onClick={accept}>수락하고 취소</button>
              </>
            )}
          </div>
        </>
      ) : !c.workStarted ? (
        <>
          <p className="muted small">아직 작업물이 없어서 바로 취소할 수 있어요. 보관 중인 {won(held)}은 의뢰인에게 전액 환불돼요.</p>
          <button type="button" className="btn btn-secondary" onClick={cancelNow}>작업 시작 전 취소</button>
        </>
      ) : open ? (
        <div className="ct-action">
          <p className="muted small">
            보관 중인 {won(held)}이 의뢰인에게 전액 환불돼요 (일부만 환불은 없어요). 이미 확정된 단계의 지급은 그대로예요.
            상대가 수락하거나 24시간 동안 답이 없으면 취소돼요.
          </p>
          <textarea className="textarea" rows={3} value={reason} onChange={(e) => setReason(e.target.value)}
            placeholder="취소하려는 이유 (상대에게 보여요)" aria-label="취소 이유" />
          <div className="row">
            <button type="button" className="btn btn-ghost" onClick={() => setOpen(false)}>닫기</button>
            <button type="button" className="btn btn-primary" onClick={send} disabled={!reason.trim()}>취소 요청 보내기</button>
          </div>
        </div>
      ) : (
        <>
          <p className="muted small">
            이미 작업물이 있어서 바로 취소할 수 없어요. 이유를 적어 요청하면 상대가 수락하거나 24시간 뒤 자동으로 취소돼요.
            {declined && ' 상대가 이전 요청을 거절했어요.'}
          </p>
          <button type="button" className="btn btn-secondary" onClick={() => setOpen(true)}>취소 요청하기</button>
        </>
      )}
    </section>
  )
}

/** 안전결제: 승인한 단계에서 지급된 돈. 작업자에게만 수수료·실제 지급액이 보여요 */
function PayoutLine({ m, client, feePct }) {
  const s = m.settlement
  return (
    <p className="ct-settle small good">
      {client
        ? <>지급 완료 <strong className="num">{won(s.gross)}</strong> · {formatFull(s.paidAt)}</>
        : <>지급 <strong className="num">{won(s.amount)}</strong> <span className="muted">({won(s.gross)} − 수수료 {feePct}% {won(s.fee)})</span> · {formatFull(s.paidAt)}</>}
    </p>
  )
}

/** 승인한 단계의 잔금: 보내기 전 → 의뢰인 보냈어요 → 작업자 받았어요 */
function BalanceLine({ m, client, onSent, onReceived }) {
  const s = m.settlement
  const amount = <strong className="num">{won(s.gross)}</strong>
  if (s.status === 'PAID') {
    return (
      <p className="ct-settle small good">
        잔금 {amount} {client ? '전문가가 받았어요' : '받았어요'} · {formatFull(s.paidAt)}
      </p>
    )
  }
  const sent = s.status === 'SENT'
  return (
    <div className="ct-settle ct-balance small">
      <span>
        잔금 {amount}{' '}
        {sent
          ? <>의뢰인이 보냈다고 했어요 · {formatFull(s.sentAt)}</>
          : client ? '전문가에게 보내 주세요' : '의뢰인이 보내기 전이에요'}
      </span>
      {client && !sent && <button type="button" className="btn btn-primary btn-sm" onClick={onSent}>보냈어요</button>}
      {client && sent && <span className="muted">전문가 확인 기다리는 중</span>}
      {!client && <button type="button" className={`btn btn-sm ${sent ? 'btn-primary' : 'btn-surface'}`} onClick={onReceived}>받았어요</button>}
    </div>
  )
}

/** 송금 안내: 의뢰인은 보고, 작업자는 계약금 비율(보내기 전에만)과 받는 곳을 적어요 */
function TransferCard({ c, client, act }) {
  const [edit, setEdit] = useState(false)
  const [pct, setPct] = useState(c.depositPct)
  const [guide, setGuide] = useState(c.transferGuide ?? '')
  const canPct = c.status === 'PENDING_PAYMENT' && c.payment?.status === 'READY'
  const pctNum = Number(pct)
  const pctOk = Number.isInteger(pctNum) && pctNum >= DEPOSIT_MIN && pctNum <= DEPOSIT_MAX
  const preview = Math.floor((c.totalAmount * (pctOk ? pctNum : c.depositPct)) / 100)

  const open = () => {
    setPct(c.depositPct)
    setGuide(c.transferGuide ?? '')
    setEdit(true)
  }
  const save = async () => {
    const body = { transferGuide: guide }
    if (canPct && pctNum !== c.depositPct) body.depositPct = pctNum
    if (await act(() => updateDeposit(c.id, body), '저장했어요. 의뢰인에게 알렸어요.')) setEdit(false)
  }

  return (
    <section className="sheet">
      <div className="row ct-card-head">
        <h2>송금 안내</h2>
        <span className="muted small">Orbit 은 돈을 받지 않아요 · 의뢰인이 전문가에게 직접 보내요</span>
        {!client && !edit && <button type="button" className="btn btn-surface btn-sm" onClick={open}>고치기</button>}
      </div>
      {!edit ? (
        c.transferGuide
          ? <p className="ct-guide-text">{c.transferGuide}</p>
          : <p className="muted small">{client ? '전문가가 아직 받는 곳을 적지 않았어요. 메시지로 물어봐 주세요.' : '받을 계좌나 방법을 적어 주세요. 의뢰인에게만 보여요.'}</p>
      ) : (
        <div className="ct-action ct-deposit-edit">
          <label className="field">
            <span>계약금 비율 ({DEPOSIT_MIN}~{DEPOSIT_MAX}%)</span>
            <span className="row">
              <input className="input num" type="number" min={DEPOSIT_MIN} max={DEPOSIT_MAX} step={5} value={pct}
                disabled={!canPct} onChange={(e) => setPct(e.target.value)} aria-label="계약금 비율" />
              <span>% = {won(preview)}</span>
            </span>
            {!canPct && <span className="muted small">의뢰인이 계약금을 보낸 뒤라 비율은 바꿀 수 없어요.</span>}
          </label>
          <label className="field">
            <span>받는 곳</span>
            <textarea className="textarea" rows={2} maxLength={500} value={guide} onChange={(e) => setGuide(e.target.value)}
              placeholder="은행 · 계좌번호 · 예금주" aria-label="송금 안내" />
          </label>
          <div className="row">
            <button type="button" className="btn btn-ghost" onClick={() => setEdit(false)}>취소</button>
            <button type="button" className="btn btn-primary" onClick={save} disabled={canPct && !pctOk}>저장</button>
          </div>
        </div>
      )}
    </section>
  )
}

/** 납품 설명 안의 링크를 누를 수 있게 (http·https 만) */
function Linkify({ text }) {
  const parts = text.split(/(https?:\/\/[^\s]+)/g)
  return parts.map((p, i) =>
    /^https?:\/\//.test(p) ? <a key={i} href={p} target="_blank" rel="noreferrer noopener">{p}</a> : <span key={i}>{p}</span>,
  )
}

/** 리뷰. 의뢰인은 내 리뷰를, 전문가는 내 답글을 쓰고 고치고 지울 수 있어요 */
function ReviewCard({ c, client, act: run, failed }) {
  const [editing, setEditing] = useState(false) // 의뢰인은 리뷰, 전문가는 답글
  const act = (fn, done) => run(fn, done, 'review')
  // 외주가 모두 끝난 뒤에만 써요 (서버와 같은 기준). 도중에 취소됐으면 승인한 단계가 있을 때만
  const ended = c.status === 'COMPLETED' || (c.status === 'CANCELLED' && c.milestones.some((m) => m.status === 'APPROVED'))
  const r = c.review

  if (!r && !(client && ended)) return null
  const save = async (fn, done) => {
    if (await act(fn, done)) setEditing(false)
  }
  const removeReview = async () => {
    if (await askConfirm({ title: '리뷰 삭제', description: `남긴 리뷰를 지울까요?${r.reply ? '\n전문가가 단 답글도 같이 지워져요.' : ''}`, confirmText: '삭제', danger: true })) {
      act(() => deleteReview(c.id), '리뷰를 지웠어요.')
    }
  }
  const removeReply = async () => {
    if (await askConfirm({ title: '답글 삭제', description: '단 답글을 지울까요?', confirmText: '삭제', danger: true })) {
      act(() => deleteReply(c.id), '답글을 지웠어요.')
    }
  }
  const tools = (what, onDelete) => (
    <div className="ct-review-tools">
      <button type="button" className="btn btn-ghost btn-sm" aria-label={`${what} 수정`} onClick={() => setEditing(true)}>수정</button>
      <button type="button" className="btn btn-ghost btn-sm" aria-label={`${what} 삭제`} onClick={onDelete}>삭제</button>
    </div>
  )
  return (
    <Sec title="리뷰" id="ct-review">
      {!r ? (
        <ReviewForm onSave={(rating, content) => save(() => writeReview(c.id, rating, content), '리뷰를 남겼어요. 고마워요!')} />
      ) : client && editing ? (
        <ReviewForm review={r} onClose={() => setEditing(false)}
          onSave={(rating, content) => save(() => updateReview(c.id, rating, content), '리뷰를 고쳤어요.')} />
      ) : (
        <div className="ct-review">
          <p className="ct-stars" aria-label={`별점 ${r.rating}점`}>{'★'.repeat(r.rating)}<span className="muted">{'★'.repeat(5 - r.rating)}</span></p>
          {r.content && <p>{r.content}</p>}
          <p className="muted small">{formatDay(r.createdAt)}</p>
          {client && tools('리뷰', removeReview)}
          {!client && (editing || !r.reply) ? (
            <ReplyForm reply={r.reply} onClose={() => setEditing(false)}
              onSave={(text) => save(() => replyReview(c.id, text), r.reply ? '답글을 고쳤어요.' : '답글을 달았어요')} />
          ) : r.reply && (
            <>
              <p className="ct-reply"><strong>{c.worker.name}</strong> {r.reply}</p>
              {!client && tools('답글', removeReply)}
            </>
          )}
        </div>
      )}
      <Failed failed={failed} at="review" />
    </Sec>
  )
}

/** 별점과 글. review 를 주면 고치기 */
function ReviewForm({ review, onSave, onClose }) {
  const [rating, setRating] = useState(review?.rating ?? 5)
  const [content, setContent] = useState(review?.content ?? '')
  return (
    <div className="ct-action">
      <div className="row" role="radiogroup" aria-label="별점">
        {[1, 2, 3, 4, 5].map((n) => (
          <button key={n} type="button" role="radio" aria-checked={rating === n} aria-label={`${n}점`}
            className={`ct-star-btn${n <= rating ? ' is-on' : ''}`} onClick={() => setRating(n)}>★</button>
        ))}
      </div>
      <textarea className="textarea" rows={3} value={content} onChange={(e) => setContent(e.target.value)}
        placeholder="어땠나요? 다른 의뢰인에게 도움이 돼요" aria-label="리뷰 내용" />
      <div className="row">
        {review && <button type="button" className="btn btn-ghost" onClick={onClose}>취소</button>}
        <button type="button" className="btn btn-primary" onClick={() => onSave(rating, content)}>{review ? '수정 저장' : '리뷰 남기기'}</button>
      </div>
      <p className="muted small">남긴 리뷰는 전문가 프로필에 보여요. 나중에 고치거나 지울 수 있어요.</p>
    </div>
  )
}

/** 전문가 답글. reply 가 있으면 고치기 */
function ReplyForm({ reply, onSave, onClose }) {
  const [text, setText] = useState(reply ?? '')
  return (
    <div className="ct-action">
      <textarea className="textarea" rows={2} value={text} onChange={(e) => setText(e.target.value)} placeholder="답글" aria-label="리뷰 답글" />
      <div className="row">
        {reply && <button type="button" className="btn btn-ghost" onClick={onClose}>취소</button>}
        <button type="button" className="btn btn-surface" disabled={!text.trim()} onClick={() => onSave(text)}>{reply ? '수정 저장' : '답글 달기'}</button>
      </div>
    </div>
  )
}

/**
 * 작업자: 이 외주의 팀 공간 (결제·계약금 확인 때 만들어져요. 할 일·회의·자료는 거기서).
 * 만들어지면 AI 가 단계별 화면·기능을 할 일로 쪼개 넣어요 (몇 초 뒤). "AI 로 할 일 더 뽑기" 로 다시 돌릴 수 있어요.
 */
function WorkspaceCard({ c, act }) {
  if (c.status !== 'IN_PROGRESS' && c.status !== 'COMPLETED') return null
  return (
    <section className="ct-workspace">
      <div>
        <strong>외주별 작업 공간이 아직 없어요</strong>
        <p className="muted small">만들면 전문가(팀원)가 들어가고, 단계와 AI 가 쪼갠 할 일이 들어가요.</p>
      </div>
      <button type="button" className="btn btn-primary btn-sm"
        onClick={() => act(() => openWorkspace(c.id), '작업 공간을 만들었어요. AI 가 할 일을 쪼개 넣는 중이에요 (몇 초 뒤 보드에서 확인)')}>작업 공간 만들기</button>
    </section>
  )
}

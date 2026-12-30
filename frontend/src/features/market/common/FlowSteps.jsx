import { Link } from 'react-router-dom'
import { openInOrbitApp } from './OrbitApp.jsx'
import './flow.css'

/**
 * 외주 진행 순서 바 (의뢰 → 견적·결정 → 결제 → 작업 → 납품·승인 → 완료) + "지금 할 일".
 * 어느 화면에서 보든 같은 6단계로 보여서, 지금 어디쯤이고 다음에 뭘 누르면 되는지 한눈에 알 수 있어요.
 * 중간 단계 납품·승인은 "작업" 안에서 오가고, 마지막 단계를 납품했을 때만 "납품·승인" 으로 넘어가요 (앞뒤로 왔다 갔다 하지 않게).
 *   <FlowSteps current={2} now={{ text: '계약금을 보내 주세요', action: { label: '계약금 보내기', to: '/market/pay/x' } }} />
 * action: { label, to } 는 이동, { label, scrollTo: 'element-id' } 는 그 자리로 내려가기. waiting=true 면 상대 차례.
 */
export const FLOW = ['의뢰·문의', '견적·결정', '결제', '작업', '작업물 확인', '완료']
const STEP = { REQUEST: 0, DECIDE: 1, PAY: 2, WORK: 3, DELIVER: 4, DONE: 5 }

export default function FlowSteps({ current, now, cancelled }) {
  return (
    <section className={`flow sheet${cancelled ? ' is-cancelled' : ''}`} aria-label="진행 순서">
      <ol className="flow-steps">
        {FLOW.map((label, i) => {
          const state = cancelled ? 'off' : i < current ? 'done' : i === current ? 'now' : 'todo'
          return (
            <li key={label} className={`flow-step is-${state}`} aria-current={state === 'now' ? 'step' : undefined}>
              <span className="flow-dot">{state === 'done' ? '✓' : i + 1}</span>
              <span className="flow-label">{label}</span>
            </li>
          )
        })}
      </ol>
      {now && (
        <div className={`flow-now${now.waiting ? ' is-waiting' : ''}`}>
          <div>
            <span className="flow-now-tag">{now.waiting ? '상대 차례' : '지금 할 일'}</span>
            <strong>{now.text}</strong>
            {now.sub && <p className="muted small">{now.sub}</p>}
          </div>
          {now.action && (now.action.to
            ? <Link className="btn btn-primary" to={now.action.to} onClick={now.action.to.startsWith('/teams/') ? openInOrbitApp : undefined}>{now.action.label}</Link>
            : (
              <button type="button" className="btn btn-primary"
                onClick={() => document.getElementById(now.action.scrollTo)?.scrollIntoView({ behavior: 'smooth', block: 'center' })}>
                {now.action.label}
              </button>
            ))}
        </div>
      )}
    </section>
  )
}

/**
 * 마지막 단계(최종 납품)까지 왔는지: 앞 단계가 모두 승인됐고 마지막 단계를 한 번이라도 납품했으면
 * (승인 대기·수정 요청·승인) "납품·승인" 단계예요. 그 전에는 중간 납품이 있어도 "작업" 이에요.
 */
function finalStage(c) {
  const ms = c.milestones ?? []
  if (!ms.length) return false
  const last = ms.at(-1)
  return ms.slice(0, -1).every((m) => m.status === 'APPROVED') && ['SUBMITTED', 'REVISION', 'APPROVED'].includes(last.status)
}

/**
 * 외주 상태 뱃지 하나: 외주 화면 맨 위 진행 순서와 같은 기준의 말 (결제 대기 / 작업 중 / 납품 확인 중 / 완료 / 취소됨).
 * 진행 중이면 최종 납품까지 왔는지(finalDelivered, 목록) 또는 단계 목록(milestones, 외주 화면)으로 정해요
 */
export function contractBadge(c) {
  if (c.status === 'COMPLETED') return { label: '완료', tone: 'good' }
  if (c.status === 'CANCELLED') return { label: '취소됨', tone: '' }
  if (c.status === 'PENDING_PAYMENT') return { label: c.payMode === 'DIRECT' ? '계약금 대기' : '결제 대기', tone: 'warn' }
  const delivered = c.milestones ? finalStage(c) : c.finalDelivered
  return delivered ? { label: '작업물 확인 중', tone: 'accent' } : { label: '작업 중', tone: 'accent' }
}

/** 취소 요청에 답을 기다리거나 도움 요청이 해결되기 전이면 자동 확정이 멈춰요 (서버와 같은 기준) */
export const autoApprovePaused = (c) => c.cancelRequest?.status === 'OPEN' || !!c.disputes?.some((d) => d.status === 'OPEN')
/** 왜 멈췄는지. 뒤에 '자동 확정이 멈춰 있어요' 를 붙여 써요 */
export const pausedWhy = (c) => (c.disputes?.some((d) => d.status === 'OPEN') ? '관리자가 확인하는 동안' : '취소 요청에 답이 날 때까지')

/** 외주(계약) 화면의 지금 단계와 할 일. client = 의뢰인으로 보는 중 */
export function contractFlow(c, client) {
  if (c.status === 'CANCELLED') return { current: STEP.PAY, cancelled: true, now: { text: '취소된 외주예요', waiting: true } }
  if (c.status === 'COMPLETED') {
    return {
      current: STEP.DONE,
      now: client && !c.review
        ? { text: '외주가 끝났어요. 리뷰를 남겨 주세요', sub: '남긴 리뷰는 전문가 프로필에 그대로 보여요', action: { label: '리뷰 쓰기', scrollTo: 'ct-review' } }
        : { text: '외주가 끝났어요', waiting: true },
    }
  }
  const sent = c.payment?.status === 'SENT'
  const escrow = c.payMode === 'ESCROW'
  if (c.status === 'PENDING_PAYMENT' && escrow) {
    return client
      ? { current: STEP.PAY, now: { text: `${won(c.totalAmount)}을 결제해 주세요`, sub: 'Orbit 이 보관했다가 단계를 확정할 때마다 전문가에게 지급해요',
          action: c.payment ? { label: '결제하기', to: `/market/pay/${c.payment.orderId}` } : null } }
      : { current: STEP.PAY, now: { text: '의뢰인의 결제를 기다리고 있어요', sub: '결제되면 작업이 시작되고 작업 공간이 만들어져요', waiting: true } }
  }
  if (c.status === 'PENDING_PAYMENT') {
    if (client) {
      return sent
        ? { current: STEP.PAY, now: { text: '전문가가 계약금을 확인하면 작업이 시작돼요', waiting: true } }
        : { current: STEP.PAY, now: { text: `계약금 ${won(c.depositAmount)}을 전문가에게 보내 주세요`, sub: '보낸 뒤 "보냈어요"를 누르면 전문가에게 알려요',
          action: c.payment ? { label: '계약금 보내기', to: `/market/pay/${c.payment.orderId}` } : null } }
    }
    return sent
      ? { current: STEP.PAY, now: { text: '의뢰인이 계약금을 보냈대요. 통장을 확인하고 "받았어요"를 눌러 주세요', sub: '누르면 외주별 작업 공간이 생기고 AI 가 할 일을 쪼개 넣어요', action: { label: '받았어요 누르러 가기', scrollTo: 'ct-banner' } } }
      : { current: STEP.PAY, now: { text: '의뢰인이 계약금을 보내길 기다리고 있어요', waiting: true } }
  }
  // 서비스 주문: 결제는 끝났고 작업자 수락을 기다려요
  if (c.awaitingAcceptance) {
    return client
      ? { current: STEP.WORK, now: { text: '전문가가 외주를 확인하고 있어요', sub: '수락하면 작업이 시작되고, 거절되면 전액 환불돼요', waiting: true } }
      : { current: STEP.WORK, now: { text: '새 외주예요. 수락하거나 거절해 주세요', sub: '수락하면 작업 공간이 생기고 진행 중인 일들로 옮겨 가요', action: { label: '수락·거절하러 가기', scrollTo: 'ct-banner' } } }
  }
  // 진행 중(확인 중 포함): 최종 납품 전까지는 "작업", 최종 납품부터 완료 전까지는 "납품·승인"
  const stage = finalStage(c) ? STEP.DELIVER : STEP.WORK
  // 취소 요청에 답할 차례
  const cr = c.cancelRequest
  if (cr?.status === 'OPEN') {
    return cr.requestedBy === (client ? 'CLIENT' : 'WORKER')
      ? { current: stage, now: { text: '취소 요청에 상대가 답하길 기다리고 있어요', sub: '마음이 바뀌면 요청을 거둘 수 있어요 (24시간 답이 없으면 자동 취소)', waiting: true } }
      : { current: stage, now: { text: '상대가 외주 취소를 요청했어요. 수락하거나 거절해 주세요 (24시간 안에 답이 없으면 자동 취소)', action: { label: '요청 보기', scrollTo: 'ct-cancel' } } }
  }
  // 납품 확인 > 잔금 > 작업 순서로 지금 할 일을 골라요
  const submitted = c.milestones.find((m) => m.status === 'SUBMITTED')
  const auto = autoApprovePaused(c) ? `${pausedWhy(c)} 자동 확정이 멈춰 있어요` : `답이 없으면 작업물을 받은 뒤 ${c.autoApproveDays}일 뒤 자동 확정돼요`
  const toSend = c.milestones.find((m) => m.settlement?.status === 'PENDING')
  const toConfirm = c.milestones.find((m) => m.settlement?.status === 'SENT')
  if (client) {
    if (submitted) return { current: stage, now: { text: `'${submitted.title}' 작업물을 확인하고 확정하거나 수정을 요청해 주세요`, sub: `${escrow ? '확정하면 보관 중인 돈이 전문가에게 지급돼요. ' : ''}${auto}`, action: { label: '작업물 보기', scrollTo: `ms-${submitted.id}` } } }
    if (toSend) return { current: stage, now: { text: `확정한 '${toSend.title}' 잔금 ${won(toSend.settlement.gross)}을 보내 주세요`, action: { label: '잔금 보내러 가기', scrollTo: `ms-${toSend.id}` } } }
    if (toConfirm) return { current: stage, now: { text: '전문가가 잔금을 확인하고 있어요', waiting: true } }
    const next = c.milestones.find((m) => m.status !== 'APPROVED')
    return { current: stage, now: { text: next ? `전문가가 '${next.title}' 단계를 작업하고 있어요` : '작업 중이에요', sub: '작업물이 오면 알림으로 알려 드려요', waiting: true } }
  }
  if (toConfirm) return { current: stage, now: { text: `의뢰인이 '${toConfirm.title}' 잔금을 보냈대요. 받았는지 확인해 주세요`, action: { label: '받았어요 누르러 가기', scrollTo: `ms-${toConfirm.id}` } } }
  if (submitted) return { current: stage, now: { text: `'${submitted.title}' 작업물을 의뢰인이 확인하고 있어요`, sub: auto, waiting: true } }
  if (toSend) return { current: stage, now: { text: `의뢰인이 '${toSend.title}' 잔금을 보낼 차례예요`, waiting: true } }
  const next = c.milestones.find((m) => m.status === 'WAITING' || m.status === 'REVISION')
  if (!next) return { current: stage, now: { text: '잔금 확인이 끝나면 외주가 완료돼요', waiting: true } }
  return {
    current: stage,
    now: {
      text: next.status === 'REVISION' ? `'${next.title}' 수정 요청이 왔어요. 고쳐서 다시 보내 주세요` : `'${next.title}' 단계를 하고 있어요. 다 되면 작업물을 보내 주세요`,
      action: { label: c.workspaceTeamId ? '할 일 보러 가기' : '작업물 보내러 가기', scrollTo: `ms-${next.id}` },
    },
  }
}

/**
 * 의뢰인: 내가 올린 일 (지원 기다림 → 비교·결정 → 결제 …).
 * 작업자를 정해 외주가 생겼으면 contract(외주 화면과 같은 데이터)를 넘겨 주세요. 그러면 외주 화면과 똑같은 단계·할 일을 보여 줘요.
 * contract 를 아직 못 받았으면 의뢰 목록의 외주 상태(contractStatus)로 대강 보여 줘요.
 */
export function requestFlow(s, contractId, applyPath, contract) {
  if (contractId && contract) {
    const flow = contractFlow(contract, true)
    // 외주 화면으로 가는 버튼은 늘 달아 둬요 (스크롤 버튼은 외주 화면에서만 의미가 있어서 바꿔요)
    const to = { label: '외주 진행 보기', to: `/contracts/${contractId}` }
    return { ...flow, now: flow.now && { ...flow.now, action: flow.now.action?.to ? flow.now.action : to } }
  }
  if (s.status === 'AWARDED' && contractId) {
    const to = { label: '외주 진행 보기', to: `/contracts/${contractId}` }
    if (s.contractStatus === 'COMPLETED') return { current: STEP.DONE, now: { text: '외주가 끝났어요', sub: '결과와 리뷰는 외주 화면에서 볼 수 있어요', action: to } }
    if (s.contractStatus === 'IN_PROGRESS' || s.contractStatus === 'DISPUTED') return { current: STEP.WORK, now: { text: '외주가 진행 중이에요', sub: '단계별 작업물 확인은 외주 화면에서 해요', action: to } }
    return { current: STEP.PAY, now: { text: '전문가를 골랐어요. 외주 화면에서 결제하면 시작돼요', action: to } }
  }
  if (s.status === 'AWARDED') {
    // 작업자는 정했지만 외주 정보를 아직 못 받았을 때 (고를 팀이 남아 있지 않아요)
    return { current: STEP.PAY, now: { text: '전문가를 고른 의뢰예요', sub: '외주 진행 현황에서 이어서 볼 수 있어요', action: { label: '진행 중', to: '/contracts?tab=CLIENT' } } }
  }
  if (s.applicationCount > 0) {
    return { current: STEP.DECIDE, now: { text: `견적 ${s.applicationCount}개를 비교하고 전문가를 골라 주세요`, sub: '금액, 기간, 지금까지 해 온 일을 한눈에 비교할 수 있어요. 고르면 바로 결제로 넘어가요', action: applyPath ? { label: '받은 견적 비교', to: applyPath } : null } }
  }
  return { current: STEP.DECIDE, now: { text: '견적을 기다리고 있어요', sub: s.status === 'OPEN' ? '의뢰가 잘 올라가 있어요. 견적이 오면 바로 알려 드릴게요' : '견적이 마감돼 있어요. 다시 견적을 받을 수 있어요', waiting: true } }
}

/** 작업자: 의뢰함의 의뢰 하나 (분석·질문·견적 → 의뢰인 결정 → 결제 → 외주 진행) */
export function inboxFlow(item) {
  if (item.status === 'DECLINED') return { current: STEP.DECIDE, cancelled: true, now: { text: item.applicationStatus === 'WITHDRAWN' ? '견적을 취소한 의뢰예요' : '거절한 의뢰예요', waiting: true } }
  if (item.status === 'ACCEPTED' || item.contractStatus) {
    // 계약 뒤에는 외주 상태를 따라가요 (의뢰함 항목은 '계약됨' 그대로여도 외주는 진행·완료됐을 수 있어요)
    const to = { label: '외주 진행 보기', to: item.contractId ? `/contracts/${item.contractId}` : '/contracts?tab=WORKER' }
    switch (item.contractStatus) {
      case 'IN_PROGRESS': return { current: STEP.WORK, now: { text: '외주가 진행 중이에요. 단계를 작업하고 작업물을 보내 주세요', action: to } }
      case 'COMPLETED': return { current: STEP.DONE, now: { text: '외주가 끝났어요', sub: '“번 돈” 메뉴에서 출금할 수 있어요', action: to } }
      case 'CANCELLED': return { current: STEP.PAY, cancelled: true, now: { text: '취소된 외주예요', action: to } }
      default: return { current: STEP.PAY, now: { text: '전문가를 골랐어요. 의뢰인이 결제하면 작업이 시작돼요', action: to } }
    }
  }
  if (item.status === 'ARCHIVED') {
    // 보관했거나, 다른 작업자로 결정·삭제된 의뢰: 질문·견적은 더 보낼 수 없어요
    return { current: STEP.DECIDE, cancelled: true, now: { text: '보관된 의뢰예요', sub: '마감됐거나 다른 전문가가 선택된 의뢰는 질문·견적을 보낼 수 없어요', waiting: true } }
  }
  if (item.status === 'QUOTED' && item.quoteStatus === 'DECLINED') {
    return { current: STEP.DECIDE, now: { text: '의뢰인이 견적을 거절했어요', sub: '대화로 조건을 맞춘 뒤 금액·기간을 바꿔 다시 견적을 보낼 수 있어요' } }
  }
  if (item.status === 'QUOTED') return { current: STEP.DECIDE, now: { text: '견적을 보냈어요. 의뢰인이 보고 결정해요', sub: '수락하면 알림이 오고 결제 단계로 넘어가요', waiting: true } }
  return {
    current: STEP.DECIDE,
    now: {
      text: item.status === 'QUESTION' ? '질문을 보냈어요. 답을 보고 견적을 보내 주세요' : 'AI 분석으로 견적 초안을 만들고, 질문하거나 견적을 보내 주세요',
      sub: '견적이 수락되면 외주가 정해지고, 의뢰인이 결제하면 외주별 작업 공간이 생겨요',
      action: { label: 'AI 분석 보기', scrollTo: 'ai-analysis' },
    },
  }
}

const won = (n) => `${(n ?? 0).toLocaleString('ko-KR')}원`

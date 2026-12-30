import { del, get, post, put } from '../../../api.js'

/**
 * 외주 진행 API (마켓 C). 서버: backend/.../market/contract/ContractController.java
 * 계약 만들기는 A(서비스 구매)·B(이 팀으로 결정, 견적 수락)의 서버가 해요. 화면은 받은 orderId 로 계약금 보내기 화면을 열어요:
 *   navigate(`/market/pay/${orderId}`)
 *
 * 새 외주는 안전결제(payMode ESCROW): 의뢰인이 총액을 결제 → Orbit 이 보관 → 단계를 승인할 때마다 수수료를 뺀 금액을 작업자에게 지급 → 다 승인되면 완료.
 * (지금은 모의 결제예요. 실제 돈이 오가지 않아요)
 * 예전 외주(payMode DIRECT)는 의뢰인이 작업자에게 직접 보내고 "보냈어요(SENT) / 받았어요(PAID)" 기록만 해요.
 *   계약금(기본 30%) → 작업자가 받았어요 → 작업 시작 → 단계 승인마다 그 단계 잔금 → 다 받으면 완료
 */
const base = (id) => `/api/market/contracts/${id}`
const ms = (id, milestoneId) => `${base(id)}/milestones/${milestoneId}`

export const fetchMyContracts = () => get('/api/market/contracts')
export const fetchContract = (id) => get(base(id))

export const fetchPayment = (orderId) => get(`/api/market/payments/${encodeURIComponent(orderId)}`)
/** 의뢰인: 계약금 보냈어요 */
export const markDepositSent = (orderId) => post(`/api/market/payments/${encodeURIComponent(orderId)}/sent`)
/** 의뢰인: 안전결제 결제하기 (지금은 모의 결제). method: CARD | TRANSFER */
export const payEscrow = (orderId, method) => post(`/api/market/payments/${encodeURIComponent(orderId)}/pay`, { method })
/** 작업자: 계약금 받았어요 (작업 시작) — 예전 직접 송금 계약만 */
export const confirmDeposit = (id) => post(`${base(id)}/deposit/received`)
/** 작업자: 계약금 비율(10~50, 보내기 전에만)·송금 안내. 안 바꿀 값은 빼고 보내요 */
export const openWorkspace = (id) => post(`${base(id)}/workspace`)
export const planWorkspace = (id) => post(`${base(id)}/workspace/plan`)

/** 작업자: 서비스 주문 수락 · 거절 (결제 뒤 수락 대기일 때). 결과 { threadId, contract } — 그 대화방으로 넘어가요 */
export const acceptOrder = (id) => post(`${base(id)}/order/accept`)
export const declineOrder = (id, reason) => post(`${base(id)}/order/decline`, { reason })

export const updateDeposit = (id, body) => put(`${base(id)}/deposit`, body)
export const cancelContract = (id) => post(`${base(id)}/cancel`)
/** 결제 뒤 취소 요청 (납품이 있을 때). body {reason}. 환불은 보관금 전액, 24시간 무응답이면 자동 취소 */
export const requestCancel = (id, body) => post(`${base(id)}/cancel-request`, body)
export const acceptCancel = (id) => post(`${base(id)}/cancel-request/accept`)
export const declineCancel = (id) => post(`${base(id)}/cancel-request/decline`)
export const withdrawCancel = (id) => post(`${base(id)}/cancel-request/withdraw`)

export const submitMilestone = (id, milestoneId, note) => post(`${ms(id, milestoneId)}/submit`, { note })
export const approveMilestone = (id, milestoneId, note) => post(`${ms(id, milestoneId)}/approve`, { note })
/** 무료 수정 횟수를 다 썼으면 서버가 막아요 */
export const requestRevision = (id, milestoneId, note) => post(`${ms(id, milestoneId)}/revision`, { note })
/** 작업자: 무료 수정을 다 썼을 때 1회 늘리기 */
export const addRevision = (id) => post(`${base(id)}/revisions/add`)
/** 의뢰인: 이 단계 잔금 보냈어요 */
export const markBalanceSent = (id, milestoneId) => post(`${ms(id, milestoneId)}/sent`)
/** 작업자: 이 단계 잔금 받았어요 */
export const confirmBalance = (id, milestoneId) => post(`${ms(id, milestoneId)}/received`)

/** 작업 현황 (읽기 전용 할 일 보드·진행률·최근 움직임). 의뢰인도 봐요 */
export const fetchProgress = (id) => get(`${base(id)}/progress`)
export const writeReview = (id, rating, content) => post(`${base(id)}/review`, { rating, content })
export const updateReview = (id, rating, content) => put(`${base(id)}/review`, { rating, content })
/** 전문가 답글도 같이 지워져요 */
export const deleteReview = (id) => del(`${base(id)}/review`)
export const deleteReply = (id) => del(`${base(id)}/review/reply`)
/** 다시 보내면 고쳐요 */
export const replyReview = (id, reply) => post(`${base(id)}/review/reply`, { reply })
/** 도움이 필요해요: 문의 사항으로 가요. { id, held } held 면 자동 확정을 멈췄어요 */
export const askHelp = (id, form) => post(`${base(id)}/inquiries`, form)
/** 해결됐어요 (도움을 청한 쪽만). 자동 확정이 다시 돌아요 */
export const closeDispute = (id) => post(`${base(id)}/disputes/close`)

export const won = (n) => `${(n ?? 0).toLocaleString('ko-KR')}원`

export const CONTRACT_STATUS = {
  PENDING_PAYMENT: { label: '결제 대기', tone: 'warn' },
  IN_PROGRESS: { label: '진행 중', tone: 'accent' },
  COMPLETED: { label: '완료', tone: 'good' },
  CANCELLED: { label: '취소됨', tone: '' },
  DISPUTED: { label: '확인 중', tone: 'bad' },
}

export const MILESTONE_STATUS = {
  WAITING: { label: '대기', tone: '' },
  SUBMITTED: { label: '확인 대기', tone: 'warn' },
  REVISION: { label: '수정 중', tone: 'bad' },
  APPROVED: { label: '확정됨', tone: 'good' },
}

export const DEPOSIT_MIN = 10
export const DEPOSIT_MAX = 50

export const RESPONSE_LABEL = { APPROVED: '확정', REVISION: '수정 요청', AUTO_APPROVED: '자동 확정' }

// ── 수익 출금 (안전결제로 받은 돈) ─────────────────────────────
export const fetchEarnings = () => get('/api/market/earnings')
export const saveWithdrawAccount = (body) => put('/api/market/earnings/account', body)
/** amount 를 비우면 출금 가능액 전부 */
export const withdraw = (amount) => post('/api/market/earnings/withdraw', amount == null ? {} : { amount })

/** 운영자만: 수수료·돈 흐름 요약 */
export const fetchAdminFees = () => get('/api/market/admin/fees')

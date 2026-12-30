/**
 * 외주 화면의 "도움이 필요해요" 에서 고르는 이유. 서버의 HelpReason(MarketInquiryDtos.java)과 이름이 같아야 해요.
 *   on     누구에게 보이는지
 *   hold   의뢰인이 고르면 해결될 때까지 자동 확정이 멈춰요 (서버의 HOLD_REASONS 와 같아야 해요)
 *   direct 직접 송금 외주에서만
 */
const HELP_REASONS = [
  { value: 'QUALITY', label: '작업물이 약속과 달라요', on: ['CLIENT'], hold: true, ask: '약속한 것과 받은 것이 어떻게 다른지 적어 주세요' },
  { value: 'NO_RESPONSE', label: '연락이 되지 않아요', on: ['CLIENT', 'WORKER'], hold: true, ask: '언제부터 답이 없는지 적어 주세요' },
  { value: 'NO_APPROVAL', label: '작업물을 보냈는데 확정해 주지 않아요', on: ['WORKER'], ask: '언제 보냈고 어떤 답을 들었는지 적어 주세요' },
  { value: 'REVISION_LIMIT', label: '정한 횟수를 넘겨 계속 고쳐 달라고 해요', on: ['WORKER'], ask: '지금까지 몇 번, 무엇을 고쳤는지 적어 주세요' },
  { value: 'NO_PAYMENT', label: '결제나 송금을 하지 않아요', on: ['WORKER'], direct: true, ask: '언제 받기로 했는지 적어 주세요' },
  { value: 'QUESTION', label: '궁금한 게 있어요', on: ['CLIENT', 'WORKER'], ask: '무엇이 궁금한지 편하게 적어 주세요' },
  { value: 'OTHER', label: '다른 문제가 있어요', on: ['CLIENT', 'WORKER'], ask: '무슨 일이 있었는지 적어 주세요' },
]
export const helpLabel = (value) => HELP_REASONS.find((r) => r.value === value)?.label ?? '도움 요청'

/** 이 외주에서 고를 수 있는 이유. hold 는 지금 고르면 정말 멈추는지 (진행 중인 외주의 의뢰인만) */
export const helpReasons = (c) => HELP_REASONS
  .filter((r) => r.on.includes(c.role) && !(r.direct && c.payMode === 'ESCROW'))
  .map((r) => ({ ...r, hold: !!r.hold && c.role === 'CLIENT' && c.status === 'IN_PROGRESS' }))

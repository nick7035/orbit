/**
 * 마켓 공통 상태 값. 이름은 서버 enum(MarketCodes.java)·DB check 값과 똑같아요.
 * 분야 이름은 마켓 전체(A·B·C)가 여기 하나만 써요. 화면 문구를 바꿀 때도 여기만 고치면 돼요 (DB 값은 그대로).
 */

export const CATEGORIES = [
  { value: 'DEV_APP', label: '앱 개발', icon: 'phone' },
  { value: 'DEV_WEB', label: '웹사이트 제작', icon: 'browser' },
  { value: 'DESIGN', label: '디자인', icon: 'palette' },
  { value: 'DOC', label: 'PPT·문서', icon: 'file' },
  { value: 'VIDEO', label: '영상', icon: 'video' },
  { value: 'MARKETING', label: '마케팅', icon: 'megaphone' },
]

export const BUDGET_TYPES = [
  { value: 'FIXED', label: '금액 고정' },
  { value: 'RANGE', label: '최소·최대 금액' },
  { value: 'QUOTE', label: '견적 받기' },
]

export const SCOPES = [
  { value: 'ALL', label: '누구나', hint: '마켓의 모든 전문가가 견적을 보낼 수 있어요' },
  { value: 'VERIFIED_ONLY', label: '인증 전문가만', hint: '외주를 완료했거나 포트폴리오를 공개한 전문가만 견적을 보낼 수 있어요' },
  { value: 'INVITED_ONLY', label: '정해진 전문가만', hint: '의뢰를 받은 전문가만 의뢰를 보고 견적을 보낼 수 있어요' },
]

/** 상태 → [화면 문구, 색(pill 클래스)] */
export const REQUEST_STATUS = {
  OPEN: ['견적 받는 중', 'good'],
  CLOSED: ['견적 마감', 'warn'],
  AWARDED: ['전문가 선택 완료', 'accent'],
}

/**
 * 화면에 보이는 의뢰 상태. 작업자를 정한 뒤(AWARDED)에는 외주가 어디까지 왔는지를 보여줘요.
 * 의뢰 필터 칩 같은 곳은 위 REQUEST_STATUS 를 그대로 써요.
 */
export const REQUEST_STATUS_VIEW = {
  ...REQUEST_STATUS,
  'AWARDED:PENDING_PAYMENT': ['결제 대기', 'accent'],
  'AWARDED:IN_PROGRESS': ['진행 중', 'accent'],
  'AWARDED:DISPUTED': ['진행 중', 'warn'],
  'AWARDED:COMPLETED': ['완료', 'good'],
}
export const requestStatusKey = (status, contractStatus) =>
  status === 'AWARDED' && contractStatus && contractStatus !== 'CANCELLED' ? `AWARDED:${contractStatus}` : status

export const APPLICATION_STATUS = {
  PENDING: ['검토 중', ''],
  ON_HOLD: ['보류', 'warn'],
  ACCEPTED: ['결정됨', 'good'],
  REJECTED: ['선택 안 됨', 'bad'],
  WITHDRAWN: ['견적 취소', ''],
}

export const QUOTE_STATUS = {
  DRAFT: ['작성 중', ''],
  SENT: ['답변 기다리는 중', 'accent'],
  ACCEPTED: ['수락됨', 'good'],
  DECLINED: ['거절됨', 'bad'],
  EXPIRED: ['기한 지남', ''],
}

export const INBOX_STATUS = {
  NEW: ['새 의뢰', 'accent'],
  QUESTION: ['질문 보냄', 'warn'],
  QUOTED: ['견적 보냄', 'accent'],
  QUOTE_DECLINED: ['견적 거절됨', 'warn'],
  DECLINED: ['거절·취소', 'bad'],
  ACCEPTED: ['선택됨', 'good'],
  // 서비스 주문 (수락하기 전)
  'O:UNPAID': ['결제 대기', ''],
  'O:DEPOSIT': ['입금 확인', 'warn'],
  'O:ACCEPT': ['수락 대기', 'warn'],
  ARCHIVED: ['보관', ''],
  'C:PENDING_PAYMENT': ['결제 대기', 'accent'],
  'C:IN_PROGRESS': ['외주 진행 중', 'accent'],
  'C:COMPLETED': ['외주 완료', 'good'],
  'C:CANCELLED': ['외주 취소', 'bad'],
}
/** 수락 전 서비스 주문의 지금 단계: 수락할 차례 · (예전 직접 송금) 계약금 확인할 차례 · 의뢰인 결제를 기다림 */
export const orderStep = (c) => (c.awaitingAcceptance ? 'ACCEPT' : c.waitingForMe ? 'DEPOSIT' : 'UNPAID')

/** 의뢰함 뱃지: 외주가 생겼으면 외주 상태로. 의뢰인이 견적을 거절했으면 '견적 거절됨' (다시 보낼 수 있어요) */
export const inboxStatusKey = (i) => (i.order ? `O:${orderStep(i.order)}` : i.contractStatus ? `C:${i.contractStatus}`
  : i.status === 'QUOTED' && i.quoteStatus === 'DECLINED' ? 'QUOTE_DECLINED' : i.status)

export const INBOX_SOURCE = {
  MARKET: '마켓',
  LINK: '직접 의뢰 링크',
  REPEAT: '재의뢰',
}

export const labelOf = (list, value) => list.find((x) => x.value === value)?.label ?? value ?? ''

/** 문의 종류. 서버의 Category(MarketInquiryDtos.java)와 이름이 같아야 해요. hint 는 무엇을 적으면 빨리 답할 수 있는지 */
export const INQUIRY_CATEGORIES = [
  { value: 'PAYMENT', label: '결제·환불', hint: '외주 이름과 결제한 날을 함께 적어 주세요. 카드 번호는 적지 마세요.' },
  { value: 'CONTRACT', label: '외주 진행', hint: "외주 화면 맨 아래 '도움이 필요해요'에서 보내면 어느 일인지 자동으로 붙고, 필요하면 돈 지급도 멈출 수 있어요." },
  { value: 'SERVICE', label: '서비스·의뢰', hint: '서비스나 의뢰 제목을 적어 주세요. 나쁜 글이나 사람은 그 화면의 신고 버튼으로 알려 주세요.' },
  { value: 'WITHDRAWAL', label: '번 돈·출금', hint: '출금을 신청한 날과 금액을 적어 주세요. 계좌 번호는 적지 마세요.' },
  { value: 'ACCOUNT', label: '계정·프로필', hint: '어떤 화면에서 무엇이 안 되는지 적어 주세요. 비밀번호는 절대 적지 마세요.' },
  { value: 'BUG', label: '오류 신고', hint: '무엇을 눌렀을 때 어떻게 됐는지 순서대로 적고, 화면 사진을 올려 주시면 빨리 찾을 수 있어요.' },
  { value: 'SUGGEST', label: '제안', hint: '있으면 좋을 기능이나 불편한 점을 편하게 적어 주세요.' },
  { value: 'OTHER', label: '기타', hint: '위에 없는 내용이면 여기로 보내 주세요.' },
]
/** [상태 글, 색]. 관리자와 회원이 같은 말로 봐요. 자동 확정을 멈춘 문의는 답변이 와도 해결될 때까지 끝난 게 아니에요 */
export const inquiryState = ({ answer, contract }) => (
  contract?.held ? [answer ? '답변 왔어요 · 돈 멈춤' : '확인 중 · 돈 멈춤', 'bad']
    : answer ? ['답변 완료', 'good']
      : contract?.solved ? ['해결됨', 'good'] : ['답변 기다리는 중', 'warn'])
export const inquiryLabel = (value) => INQUIRY_CATEGORIES.find((c) => c.value === value)?.label ?? value

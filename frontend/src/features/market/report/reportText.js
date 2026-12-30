/** 신고에 쓰는 말. 서버의 Reason·Target(MarketReportDtos.java)과 이름이 같아야 해요 */
export const REPORT_TARGET = { SERVICE: '서비스', REQUEST: '의뢰', PROFILE: '프로필', REVIEW: '리뷰', MESSAGE: '메시지', THREAD: '대화방' }

const ALL = Object.keys(REPORT_TARGET)
const POSTS = ['SERVICE', 'REQUEST', 'PROFILE']
const TALK = ['MESSAGE', 'THREAD']
const REASONS = [
  { value: 'ABUSE', label: '욕설·비방·협박', hint: '욕하거나 겁을 주거나 차별하는 말', on: ['MESSAGE', 'THREAD', 'REVIEW', 'PROFILE', 'REQUEST'] },
  { value: 'FRAUD', label: '사기·거짓 정보', hint: '사실과 다른 내용으로 속이거나 돈만 받으려고 해요', on: ALL },
  { value: 'OUTSIDE', label: '마켓 밖 거래 유도', hint: '계좌 이체나 다른 메신저로 따로 거래하자고 해요', on: [...POSTS, ...TALK] },
  { value: 'SPAM', label: '광고·도배', hint: '관계없는 홍보나 같은 내용을 되풀이해요', on: ALL },
  { value: 'SEXUAL', label: '음란·불쾌한 내용', hint: '성적이거나 보기 불편한 글·사진', on: ALL },
  { value: 'FAKE_ID', label: '다른 사람인 척', hint: '남의 이름이나 회사를 사칭해요', on: ['PROFILE', ...TALK] },
  { value: 'COPYRIGHT', label: '도용·저작권 침해', hint: '남의 작업물이나 사진을 허락 없이 썼어요', on: POSTS },
  { value: 'PRIVACY', label: '개인정보 노출', hint: '연락처·주소 같은 정보가 드러나 있어요', on: ALL },
  { value: 'ILLEGAL', label: '불법·위험한 일', hint: '법을 어기는 일을 맡기거나 권해요', on: [...POSTS, ...TALK] },
  { value: 'OTHER', label: '기타', hint: '위에 없는 문제 (내용을 꼭 적어 주세요)', on: ALL },
]
export const reasonsFor = (type) => REASONS.filter((r) => r.on.includes(type))
export const reasonLabel = (value) => REASONS.find((r) => r.value === value)?.label ?? value

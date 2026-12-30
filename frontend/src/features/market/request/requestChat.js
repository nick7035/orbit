import { answerOf, briefQuestions, tidyBrief } from './brief.js'

/**
 * 질문에 답하며 일 맡기기(RequestChat.jsx)의 질문·선택지와, 답을 의뢰 폼 값으로 바꾸는 계산.
 * 답(answers): category '' 는 기타 · what 글 · needs 목록 · budget { type, min, max, label } · days { value, label }
 *   brief 자세한 질문에 답한 것 (brief.js) · skills 고른 기술 · skipped 자세한 질문을 건너뛰었는지
 * 아직 답하지 않은 칸은 undefined 예요.
 */
const DETAIL = 'q:' // 자세한 질문의 차례 이름 (q:screens …)
export const detailKey = (step) => (step?.startsWith(DETAIL) ? step.slice(DETAIL.length) : null)

/** 물어볼 차례 전부. 분야를 고르기 전에는 자세한 질문을 몰라서 공통 질문만 */
export function questionsOf({ category, brief = [], skipped }) {
  const details = category === undefined ? [] : briefQuestions(category, brief).map((q) => DETAIL + q.key)
  const answered = (k) => answerOf(brief, detailKey(k)) !== undefined
  return ['category', 'what', 'needs', ...(skipped ? details.filter(answered) : details), 'budget', 'days']
}
export const isAnswered = (answers, step) => (detailKey(step) ? answerOf(answers.brief ?? [], detailKey(step)) !== undefined : answers[step] !== undefined)

/** 다음에 물어볼 것. 다 답했으면 null */
export const nextQuestion = (answers) => questionsOf(answers).find((k) => !isAnswered(answers, k)) ?? null

/** 분야를 바꾸면 분야마다 다른 답은 다시 물어요. 하는 일·준비 상태는 그대로 */
export function changeCategory(answers, category) {
  if (answers.category === category) return answers
  return { ...answers, category, needs: undefined, budget: undefined, skills: [], brief: (answers.brief ?? []).filter((b) => ['kind', 'ready'].includes(b.key)) }
}

/** 분야마다: 무엇을 적으면 되는지 예시와, 꼭 필요한 것으로 자주 고르는 말 */
const GUIDE = {
  DEV_APP: { example: '예) 동네 꽃집 주문 앱이 필요해요. 손님이 꽃을 고르고 받을 날짜를 정해요', needs: ['회원가입', '결제', '알림 보내기', '예약', '관리자 화면', '앱스토어 등록', '끝난 뒤 관리'] },
  DEV_WEB: { example: '예) 카페 예약 홈페이지가 필요해요. 손님이 날짜와 시간을 골라요', needs: ['휴대폰에서도 잘 보이기', '예약 받기', '문의 받기', '결제', '게시판', '관리자 화면', '끝난 뒤 관리'] },
  DESIGN: { example: '예) 새로 여는 빵집 로고가 필요해요. 따뜻한 느낌이면 좋겠어요', needs: ['시안 여러 개', '명함', '간판·현수막', 'SNS 이미지', '인쇄용 파일'] },
  DOC: { example: '예) 졸업 작품 발표 자료 15장이 필요해요. 내용은 다 써 뒀어요', needs: ['내용 정리', '표·그래프', '발표 대본', '애니메이션', '급하게'] },
  VIDEO: { example: '예) 여행 영상을 1분짜리 쇼츠로 편집하고 싶어요', needs: ['자막', '배경 음악', '썸네일', '세로 영상', '급하게'] },
  MARKETING: { example: '예) 새로 연 미용실을 인스타그램으로 알리고 싶어요', needs: ['글·사진 만들기', '광고 돌리기', '계정 관리', '블로그 글', '결과 보고'] },
}
const OTHER = { example: '예) 무엇이 왜 필요한지 편하게 적어 주세요', needs: ['원본 파일', '중간에 확인하기', '급하게'] }
export const guideOf = (category) => GUIDE[category] ?? OTHER

const nice = (won) => {
  const step = won >= 5_000_000 ? 500_000 : won >= 500_000 ? 50_000 : 10_000
  return Math.max(10_000, Math.round(won / step) * step)
}
export const manText = (won) => `${(won / 10_000).toLocaleString('ko-KR')}만`
const range = (min, max) => ({ type: 'RANGE', min, max, label: `${manText(min)} ~ ${manText(max)} 원` })

/** 금액 버튼. 그 분야 참고값(budget-hint)의 낮은 편·보통·높은 편으로 나누고, 없으면 흔한 금액대로 */
export function budgetChoices(hint) {
  const points = hint?.amountMid
    ? [nice(hint.amountLow), nice(hint.amountMid), nice(hint.amountHigh), nice(hint.amountHigh * 1.5)]
    : [100_000, 300_000, 1_000_000, 3_000_000]
  const steps = [...new Set(points)].sort((a, b) => a - b)
  if (steps.length < 2) steps.push(nice(steps[0] * 1.5 + 10_000))
  return steps.slice(1).map((max, i) => range(steps[i], max))
}

export const DAY_CHOICES = [
  { value: 7, label: '일주일' }, { value: 14, label: '2주' }, { value: 30, label: '한 달' }, { value: '', label: '이야기해서 정할래요' },
]

/** AI 를 못 쓸 때: 답을 그대로 이어 붙인 글 */
export function plainDraft({ what = '', needs = [] }) {
  const text = what.trim()
  const first = text.split('\n').find((l) => l.trim())?.trim() ?? ''
  return {
    title: first.length > 40 ? `${first.slice(0, 39).trimEnd()}…` : first,
    description: needs.length ? `${text}\n\n꼭 필요한 것\n${needs.map((n) => `- ${n}`).join('\n')}` : text,
    deliverables: [],
  }
}

/** 답한 것만 의뢰 폼 값으로 (중간에 "직접 쓸래요" 를 눌러도 여기까지 답한 것은 남아요) */
export function toForm(answers, draft) {
  const { category, what, budget, days, brief, skills } = answers
  const text = draft ?? (what === undefined ? null : plainDraft(answers))
  return {
    ...(category !== undefined && { category }),
    ...(text && { title: text.title, description: text.description }),
    ...(text?.deliverables?.length && { deliverables: text.deliverables }),
    ...(budget && { budgetType: budget.type, budgetMin: budget.min ?? '', budgetMax: budget.max ?? '' }),
    ...(days && { workDays: days.value }),
    ...(brief && category !== undefined && tidyBrief(category, brief, skills ?? [])),
  }
}

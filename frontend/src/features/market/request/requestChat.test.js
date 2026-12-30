import test from 'node:test'
import assert from 'node:assert/strict'
import { budgetChoices, changeCategory, nextQuestion, plainDraft, questionsOf, toForm } from './requestChat.js'

test('아직 답하지 않은 것부터 차례로 묻고, 기타(빈 값)와 없음(빈 목록)도 답으로 친다', () => {
  assert.equal(nextQuestion({}), 'category')
  assert.equal(nextQuestion({ category: '', what: '글', needs: [] }), 'q:kind')
  const brief = [{ key: 'kind', value: '새로 만들기' }, { key: 'ready', value: '생각만 있어요' }]
  assert.equal(nextQuestion({ category: '', what: '글', needs: [], brief }), 'budget')
  assert.equal(nextQuestion({ category: '', what: '글', needs: [], brief, budget: { type: 'QUOTE' }, days: { value: '' } }), null)
})

test('금액 버튼은 그 분야 참고값으로 이어지게 나누고, 참고값이 없으면 흔한 금액대다', () => {
  assert.deepEqual(budgetChoices({ amountLow: 85000, amountMid: 150000, amountHigh: 190000 }).map((c) => c.label),
    ['9만 ~ 15만 원', '15만 ~ 19만 원', '19만 ~ 29만 원'])
  assert.deepEqual(budgetChoices({ amountLow: 100000, amountMid: 100000, amountHigh: 100000 }).map((c) => [c.min, c.max]), [[100000, 150000]])
  assert.deepEqual(budgetChoices(null).map((c) => c.label), ['10만 ~ 30만 원', '30만 ~ 100만 원', '100만 ~ 300만 원'])
  for (const c of budgetChoices({ amountLow: 1000, amountMid: 2000, amountHigh: 3000 })) assert.ok(c.min < c.max)
})

test('답을 의뢰 폼 값으로 옮기고, 답하지 않은 칸은 건드리지 않는다', () => {
  assert.deepEqual(toForm({ category: 'DESIGN' }), { category: 'DESIGN' })
  assert.deepEqual(toForm({ category: '', what: '로고가 필요해요', needs: ['원본 파일'], budget: { type: 'QUOTE' }, days: { value: 7 } }), {
    category: '', title: '로고가 필요해요', description: '로고가 필요해요\n\n꼭 필요한 것\n- 원본 파일',
    budgetType: 'QUOTE', budgetMin: '', budgetMax: '', workDays: 7,
  })
  assert.equal(plainDraft({ what: '가'.repeat(60) }).title.length, 40)
})

test('자세한 질문을 건너뛰면 답한 것만 남고 금액으로 간다', () => {
  const a = { category: 'DEV_WEB', what: '글', needs: [], brief: [{ key: 'kind', value: '새로 만들기' }], skipped: true }
  assert.deepEqual(questionsOf(a), ['category', 'what', 'needs', 'q:kind', 'budget', 'days'])
  assert.equal(nextQuestion(a), 'budget')
})

test('분야를 바꾸면 그 분야의 답만 다시 묻는다', () => {
  const a = { category: 'DEV_WEB', what: '글', needs: ['결제'], budget: {}, days: { value: 7 }, skills: ['React'], brief: [{ key: 'kind', value: '새로 만들기' }, { key: 'screens', value: '1~3개' }] }
  const b = changeCategory(a, 'DESIGN')
  assert.deepEqual([b.needs, b.budget, b.skills, b.brief.map((x) => x.key), b.days.value], [undefined, undefined, [], ['kind'], 7])
  assert.equal(changeCategory(a, 'DEV_WEB'), a)
})

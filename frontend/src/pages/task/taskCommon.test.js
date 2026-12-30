import assert from 'node:assert/strict'
import test from 'node:test'
import { formatTime, isDueSoon, isMyProposal } from './taskCommon.js'

test('마감 임박은 PC 시간대가 달라도 한국 날짜로 세요', (t) => {
  // 한국 12월 27일 00:30 = UTC 26일 15:30
  t.mock.timers.enable({ apis: ['Date'], now: Date.parse('2026-12-26T15:30:00Z') })
  assert.equal(isDueSoon({ dueDate: '2027-01-03' }), true) // 7일 뒤
  assert.equal(isDueSoon({ dueDate: '2027-01-04' }), false)
  assert.equal(isDueSoon({ dueDate: null }), false)
  assert.equal(isDueSoon({ dueDate: '2027-02-01', overdue: true }), true)
  assert.match(formatTime('2026-12-26T15:30:00Z'), /12\. ?27\./)
})

test('내 제안은 한 번도 배정한 적 없는 카드만이에요', () => {
  const me = { userId: 3 }
  const task = { createdBy: 3, assigneeId: null, stage: 'TODO', proposal: true }
  assert.equal(isMyProposal(task, me), true)
  assert.equal(isMyProposal({ ...task, proposal: false }, me), false) // 배정했다가 담당자가 비었어요
  assert.equal(isMyProposal({ ...task, createdBy: 4 }, me), false)
  assert.equal(isMyProposal({ ...task, assigneeId: 3 }, me), false)
})

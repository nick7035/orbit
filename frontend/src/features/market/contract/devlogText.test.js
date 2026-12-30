import test from 'node:test'
import assert from 'node:assert/strict'
import { devlogPeriod, devlogText, devlogTitle, doneText, newsByStep } from './devlogText.js'

test('제목은 첫 줄에서, 글이 없으면 질문·사진·링크 순서로 만들어요', () => {
  assert.equal(devlogTitle({ text: '\n- 예약 화면 완성했어요\n다음 줄' }), '예약 화면 완성했어요')
  assert.equal(devlogTitle({ text: '  ', question: '취소는 언제까지요?' }), '취소는 언제까지요?')
  assert.equal(devlogTitle({ photos: ['a', 'b'] }), '사진 2장을 보냈어요')
  assert.equal(devlogTitle({ links: [{}] }), '링크를 보냈어요')
  assert.equal(devlogTitle({ text: '가'.repeat(200) }).length, 80)
  assert.equal(devlogTitle({}), '')
})

test('첫 줄이 제목이면 한 번만, 따로 쓴 제목은 같이 보여 줘요', () => {
  for (const text of ['예약 화면 완성\n둘째 줄', '가'.repeat(200), '- 목록으로 썼어요\n- 둘']) {
    assert.equal(devlogText({ title: devlogTitle({ text }), body: text }), text)
  }
  assert.equal(devlogText({ title: '3주차', body: '- 결제를 붙였어요' }), '3주차\n- 결제를 붙였어요')
  assert.equal(devlogText({ title: '사진 2장을 보냈어요', body: null }), '사진 2장을 보냈어요')
  assert.equal(devlogText({ title: '취소는 언제까지요?', body: null, question: '취소는 언제까지요?' }), '')
})

test('기간은 지난 소식 다음 날부터 오늘까지, 같은 날 또 보내면 오늘 하루', () => {
  const now = Date.parse('2026-12-28T01:00:00Z')
  assert.deepEqual(devlogPeriod([], now), { periodStart: '2026-12-22', periodEnd: '2026-12-28' })
  assert.deepEqual(devlogPeriod([{ status: 'SHARED', periodEnd: '2026-12-24' }, { status: 'DRAFT', periodEnd: '2026-12-27' }], now),
    { periodStart: '2026-12-25', periodEnd: '2026-12-28' })
  assert.deepEqual(devlogPeriod([{ status: 'SHARED', periodEnd: '2026-12-28' }], now), { periodStart: '2026-12-28', periodEnd: '2026-12-28' })
})

test('올린 때에 하고 있던 단계로 나누고, 초안은 빼요', () => {
  const steps = [
    { id: 20, sortOrder: 2, status: 'WAITING', approvedAt: null },
    { id: 10, sortOrder: 1, status: 'APPROVED', approvedAt: '2026-12-20T00:00:00Z' },
  ]
  const at = (id, sharedAt, status = 'SHARED') => ({ id, sharedAt, status })
  const out = newsByStep([at(1, '2026-12-19T00:00:00Z'), at(2, '2026-12-21T00:00:00Z'), at(3, null, 'DRAFT')], steps)
  assert.deepEqual(out[10].map((d) => d.id), [1])
  assert.deepEqual(out[20].map((d) => d.id), [2])
  // 모두 끝난 뒤에 올린 것은 마지막 단계로
  const done = steps.map((m) => ({ ...m, status: 'APPROVED', approvedAt: '2026-12-20T00:00:00Z' }))
  assert.deepEqual(newsByStep([at(4, '2026-12-25T00:00:00Z')], done)[20].map((d) => d.id), [4])
})

test('지난번에 올린 뒤로 끝낸 할 일만 글로 만들어요', () => {
  const card = (title, completedAt) => ({ title, completedAt })
  const cards = [card('결제 붙이기', '2026-12-22T00:00:00Z'), card('로그인', '2026-12-10T00:00:00Z'), card('날짜 고르기', '2026-12-21T00:00:00Z'), card('2단계 · 개발', '2026-12-23T00:00:00Z'), card('알림', null)]
  assert.equal(doneText(cards, '2026-12-20T00:00:00Z'), '2가지를 끝냈어요\n- 날짜 고르기\n- 결제 붙이기')
  assert.equal(doneText(cards, '2026-12-30T00:00:00Z'), '')
})

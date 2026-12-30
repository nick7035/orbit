import test from 'node:test'
import assert from 'node:assert/strict'
import { checkPlan, contractNow, dueText, stepSay, stepTasks } from './contractNow.js'

const task = (stage, labels, completedAt = null) => ({ stage, labels, completedAt })
const board = (...tasks) => [{ stage: 'TODO', tasks }]
const c = (over = {}) => ({ status: 'IN_PROGRESS', milestones: [{ title: '설계', status: 'APPROVED' }, { title: '개발', status: 'WAITING', ...over }] })

test('지금 단계의 할 일만 세고 작업물 보내기 카드는 빼요', () => {
  const columns = board(task('DONE', ['외주', '2단계'], '2026-12-01T00:00:00Z'), task('TODO', ['2단계']), task('TODO', ['2단계', '작업물']), task('DONE', ['1단계']), task('TODO', []))
  assert.deepEqual(stepTasks(columns, 2), { total: 2, done: 1, lastDoneAt: '2026-12-01T00:00:00Z' })
  assert.equal(contractNow(c(), columns, null).next, null)
})

test('다 끝내면 상황 올리기를, 올린 뒤에는 작업물 보내기를 권해요', () => {
  const columns = board(task('DONE', ['2단계'], '2026-12-02T00:00:00Z'), task('TODO', ['2단계', '작업물']))
  assert.equal(contractNow(c(), columns, null).next, 'share')
  assert.equal(contractNow(c(), columns, '2026-12-01T00:00:00Z').next, 'share')
  assert.equal(contractNow(c(), columns, '2026-12-03T00:00:00Z').next, 'submit')
  assert.equal(contractNow(c({ status: 'SUBMITTED' }), columns, null).next, null)
  assert.equal(contractNow(c(), board(), null).next, null) // 할 일이 없으면 권하지 않아요
})

test('마감까지 남은 날', () => {
  assert.equal(dueText('2027-01-10', '2026-12-28'), '13일 남았어요')
  assert.equal(dueText('2026-12-28', '2026-12-28'), '오늘까지')
  assert.equal(dueText('2026-12-26', '2026-12-28'), '2일 지났어요')
  assert.equal(dueText(null), null)
})

test('체크하면 할 일: 혼자면 바로 완료, 검토할 사람이 있으면 확인을 기다려요', () => {
  const solo = { userId: 1, canManage: true, canSelfReview: true }
  const lead = { userId: 1, canManage: true, canSelfReview: false }
  const member = { userId: 2, canManage: false, canSelfReview: false }
  const t = (stage, assigneeId) => ({ stage, assigneeId, assigneeName: '민수' })
  assert.deepEqual(checkPlan(t('IN_PROGRESS', 1), solo).steps, ['submit', 'approve'])
  assert.deepEqual(checkPlan(t('TODO', null), solo).steps, ['assign', 'submit', 'approve'])
  assert.deepEqual(checkPlan(t('IN_PROGRESS', 1), lead).steps, ['submit'])
  assert.deepEqual(checkPlan(t('REVIEW', 1), lead).steps, ['cancel-submit'])
  assert.deepEqual(checkPlan(t('REVIEW', 2), lead).steps, ['approve'])
  assert.deepEqual(checkPlan(t('IN_PROGRESS', 2), member).steps, ['submit'])
  assert.equal(checkPlan(t('IN_PROGRESS', 3), member).steps, null)
  assert.equal(checkPlan(t('TODO', null), member).steps, null)
  assert.deepEqual(checkPlan(t('DONE', 1), solo).steps, ['reopen'])
  assert.equal(checkPlan(t('DONE', 2), member).steps, null)
})

test('단계 한 줄 안내는 역할과 상태에 맞게 나와요', () => {
  const say = (status, x) => stepSay({ status }, { isNext: true, ...x })
  assert.match(say('SUBMITTED', { client: true }), /확정해 주세요/)
  assert.match(say('SUBMITTED', { client: true, paused: true }), /수정 요청만/)
  assert.match(say('SUBMITTED', { client: true, paused: true, canRevise: false }), /아직은 확정할 수 없어요/)
  assert.match(say('SUBMITTED', { client: false }), /의뢰인이/)
  assert.match(say('REVISION', { client: false }), /수정 요청/)
  assert.equal(say('WAITING', { client: false, late: 3 }), '마감이 3일 지났어요. 다 되면 작업물을 보내 주세요.')
  assert.match(say('WAITING', { client: true, isNext: false }), /앞 단계/)
  assert.match(say('APPROVED', { client: true, isNext: false }), /확정된/)
  assert.match(say('WAITING', { client: true, status: 'PENDING_PAYMENT' }), /결제하면/)
})

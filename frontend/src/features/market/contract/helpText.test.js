import test from 'node:test'
import assert from 'node:assert/strict'
import { helpReasons } from './helpText.js'

const pick = (c) => helpReasons({ status: 'IN_PROGRESS', payMode: 'ESCROW', ...c })
const names = (list) => list.map((r) => r.value)

test('돈은 진행 중인 외주의 의뢰인이 물을 때만 멈춰요', () => {
  assert.deepEqual(names(pick({ role: 'CLIENT' }).filter((r) => r.hold)), ['QUALITY', 'NO_RESPONSE'])
  assert.equal(pick({ role: 'WORKER' }).some((r) => r.hold), false)
  assert.equal(pick({ role: 'CLIENT', status: 'COMPLETED' }).some((r) => r.hold), false)
})

test('역할과 결제 방식에 맞는 이유만 보여요', () => {
  assert.equal(names(pick({ role: 'CLIENT' })).includes('NO_APPROVAL'), false)
  assert.equal(names(pick({ role: 'WORKER' })).includes('QUALITY'), false)
  assert.equal(names(pick({ role: 'WORKER' })).includes('NO_PAYMENT'), false)
  assert.equal(names(pick({ role: 'WORKER', payMode: 'DIRECT' })).includes('NO_PAYMENT'), true)
})

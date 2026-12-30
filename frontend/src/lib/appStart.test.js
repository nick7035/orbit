import test from 'node:test'
import assert from 'node:assert/strict'
import { startMessage, startTools } from './appStart.js'

test('성공하면 터미널로 이어 가라고 알려요', () => {
  assert.match(startMessage({ ok: true }), /^터미널 창에서 이어서/)
  assert.match(startMessage({ ok: true }, 'Codex'), /Codex 가 이 폴더를 믿는지/)
})

test('취소는 빈 글', () => {
  assert.equal(startMessage({ ok: false, reason: 'CANCELLED' }), '')
})

test('아는 이유는 그 문장', () => {
  assert.equal(startMessage({ ok: false, reason: 'BUSY' }), '앱 확인창을 먼저 닫아 주세요')
  assert.equal(startMessage({ ok: false, reason: 'NOT_FOUND' }), '지금은 볼 수 없는 설계도예요')
})

test('모르는 이유와 null 은 알 수 없는 실패', () => {
  for (const reply of [{ ok: false, reason: 'WHAT' }, { ok: false }, null, undefined]) {
    assert.equal(startMessage(reply), '시작하지 못했어요. 잠시 뒤에 다시 해 주세요')
  }
})

test('고를 수 있는 도구: 앱이 알려 준 것만, 0.3.1 은 Claude 만, 브라우저는 없음', () => {
  const ids = (launch) => startTools(launch).map((tool) => tool.id)
  const start = () => {}
  assert.deepEqual(ids({ start, tools: ['claude', 'codex', 'agy', 'new'] }), ['claude', 'codex', 'agy'])
  assert.deepEqual(ids({ start }), ['claude'])
  assert.deepEqual(ids(undefined), [])
})

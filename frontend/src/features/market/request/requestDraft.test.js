import test from 'node:test'
import assert from 'node:assert/strict'
import { pickDraft } from './requestDraft.js'

const H = 60 * 60 * 1000
test('로그인 전에 쓰던 글이 더 새것이면 그것을, 오래된 것은 버린다', () => {
  const now = 100 * 24 * H
  const at = (h, n) => ({ at: now - h * H, n })
  assert.equal(pickDraft(at(5, 'm'), at(1, 'g'), now).n, 'g')
  assert.equal(pickDraft(at(1, 'm'), at(5, 'g'), now).n, 'm')
  assert.equal(pickDraft(null, at(25, 'g'), now), null) // 로그인 안 하고 쓴 글은 하루만
  assert.equal(pickDraft(at(24 * 15, 'm'), null, now), null)
  assert.equal(pickDraft(null, null, now), null)
})

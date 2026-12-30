import assert from 'node:assert/strict'
import { test } from 'node:test'
import { leaderText, roleLabel } from './roles.js'

test('여행 팀만 팀장을 리더라고 불러요', () => {
  assert.equal(roleLabel('LEADER', true), '리더')
  assert.equal(roleLabel('LEADER'), '팀장')
  assert.equal(roleLabel('MANAGER', true), '관리자')
  assert.equal(leaderText('팀장만'), '팀장만')
})

test('뒤에 붙는 말도 맞게 바꿔요', () => {
  assert.equal(leaderText('팀장은 관리자에게 팀장을 넘겨요', true), '리더는 관리자에게 리더를 넘겨요')
  assert.equal(leaderText('다시 팀장이 되려면 새 팀장이 넘겨요', true), '다시 리더가 되려면 새 리더가 넘겨요')
  assert.equal(leaderText('팀장이나 관리자, 팀장·관리자, 팀장에게', true), '리더나 관리자, 리더·관리자, 리더에게')
})

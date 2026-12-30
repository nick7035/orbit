import test from 'node:test'
import assert from 'node:assert/strict'
import { SIDE_MIN, sidePercent } from './calUtil.js'

test('오른쪽 두 칸 나누기: 끈 자리의 비율로 바꿔요', () => {
  assert.equal(sidePercent(300, 600), 50)
  assert.equal(sidePercent(400, 600), 66.7)
})

test('오른쪽 두 칸 나누기: 두 칸 모두 최소 높이보다 낮아지지 않아요', () => {
  assert.equal(sidePercent(-10, 600), SIDE_MIN / 6)
  assert.equal(sidePercent(9999, 600), (600 - SIDE_MIN) / 6)
  assert.equal(sidePercent(100, 200), 50) // 둘 다 최소 높이도 안 될 만큼 낮으면 반반
})

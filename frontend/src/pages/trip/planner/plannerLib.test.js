import test from 'node:test'
import assert from 'node:assert/strict'
import { MAP_MIN, PLAN_MIN, SPLIT_W, splitPercent } from './plannerLib.js'

test('계획과 지도 나누기: 끈 자리의 비율로 바꿔요', () => {
  assert.equal(splitPercent(500, 1000), 50)
  assert.equal(splitPercent(612, 1200), 51)
})

test('계획과 지도 나누기: 두 칸 모두 최소 너비보다 좁아지지 않아요', () => {
  assert.equal(splitPercent(-50, 1000), PLAN_MIN / 10)
  assert.equal(splitPercent(5000, 1000), (1000 - MAP_MIN - SPLIT_W) / 10)
  assert.equal(splitPercent(300, 0), 60) // 아직 그려지기 전
})

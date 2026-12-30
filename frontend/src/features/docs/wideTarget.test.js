import { test } from 'node:test'
import assert from 'node:assert/strict'
import { wideTarget } from './wideTarget.js'

const block = (top, bottom, scrollWidth = 900, clientWidth = 600) => ({ top, bottom, scrollWidth, clientWidth })

test('아래 끝에 걸친 넓은 블록을 골라요', () => {
  assert.equal(wideTarget([block(0, 100), block(120, 900)], 500), 1)
  assert.equal(wideTarget([block(-300, 900)], 500), 0) // 화면을 다 덮어도
})

test('자기 스크롤바가 보이거나 아직 안 보이면 고르지 않아요', () => {
  assert.equal(wideTarget([block(100, 500)], 500), -1)
  assert.equal(wideTarget([block(100, 501)], 500), -1) // 소수점 차이
  assert.equal(wideTarget([block(500, 900)], 500), -1)
  assert.equal(wideTarget([], 500), -1)
})

test('넘치지 않는 블록은 건너뛰어요', () => {
  assert.equal(wideTarget([block(100, 900, 600, 600)], 500), -1)
})

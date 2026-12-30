import { test } from 'node:test'
import assert from 'node:assert/strict'
import { clickAction } from './cloudClick.js'

test('마우스는 한 번에 고르고, 두 번째 누름은 두 번 누르기에 맡겨요', () => {
  assert.equal(clickAction({ detail: 1 }), 'only')
  assert.equal(clickAction({ detail: 2 }), null)
  assert.equal(clickAction({ detail: 1, ctrlKey: true }), 'toggle')
  assert.equal(clickAction({ detail: 1, metaKey: true }), 'toggle')
  assert.equal(clickAction({ detail: 1, shiftKey: true }, { selecting: true }), 'range')
})

test('손가락은 한 번에 열고, 고르는 중이면 더 골라요', () => {
  assert.equal(clickAction({ detail: 1 }, { touch: true }), 'open')
  assert.equal(clickAction({ detail: 1 }, { touch: true, selecting: true }), 'toggle')
})

test('화면 읽기 도구로 누르면 바로 열어요', () => {
  assert.equal(clickAction({ detail: 0 }), 'open')
})

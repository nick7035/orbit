const test = require('node:test')
const assert = require('node:assert/strict')
const { SMALL, NORMAL, LARGE, stepZoom } = require('../src/zoom')

test('단축키를 계속 눌러도 작게 · 크게에서 멈춘다', () => {
  assert.equal(stepZoom(NORMAL, 1), LARGE)
  assert.equal(stepZoom(LARGE, 1), LARGE)
  assert.equal(stepZoom(NORMAL, -1), SMALL)
  assert.equal(stepZoom(SMALL, -1), SMALL)
})

test('반대쪽으로 누르면 원래 크기를 거친다', () => {
  assert.equal(stepZoom(LARGE, -1), NORMAL)
  assert.equal(stepZoom(SMALL, 1), NORMAL)
})

test('예전에 끝없이 줄이거나 키워 둔 크기도 돌아온다', () => {
  assert.equal(stepZoom(-6, -1), SMALL)
  assert.equal(stepZoom(-6, 1), NORMAL)
  assert.equal(stepZoom(7, 1), LARGE)
  assert.equal(stepZoom(7, -1), NORMAL)
})

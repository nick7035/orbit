import { test } from 'node:test'
import assert from 'node:assert/strict'
import { edgeScroll, moved, overlaps, pickedBy, rectOf, splitKeys } from './marquee.js'

const item = (key, left, top) => ({ key, rect: { left, top, right: left + 100, bottom: top + 20 } })

test('5px 넘게 움직여야 끌기예요', () => {
  assert.equal(moved({ x: 0, y: 0 }, { x: 3, y: 4 }), false)
  assert.equal(moved({ x: 0, y: 0 }, { x: 6, y: 0 }), true)
})

test('어느 쪽으로 끌어도 같은 네모예요', () => {
  const want = { left: 1, top: 2, right: 5, bottom: 9 }
  assert.deepEqual(rectOf({ x: 1, y: 2 }, { x: 5, y: 9 }), want)
  assert.deepEqual(rectOf({ x: 5, y: 9 }, { x: 1, y: 2 }), want)
})

test('걸친 것은 고르고 맞닿기만 한 것은 안 골라요', () => {
  const box = { left: 0, top: 0, right: 50, bottom: 50 }
  assert.ok(overlaps(box, { left: 49, top: 49, right: 90, bottom: 90 }))
  assert.ok(!overlaps(box, { left: 50, top: 0, right: 90, bottom: 40 }))
  const items = [item('file:1', 0, 0), item('file:2', 0, 100), item('folder:3', 40, 40)]
  assert.deepEqual([...pickedBy(box, items)], ['file:1', 'folder:3'])
  assert.deepEqual([...pickedBy(box, items, ['file:2'])], ['file:2', 'file:1', 'folder:3'])
})

test('위아래 끝에 가까우면 스크롤해요', () => {
  assert.equal(edgeScroll(200, 0, 400), 0)
  assert.ok(edgeScroll(10, 0, 400) < 0)
  assert.ok(edgeScroll(395, 0, 400) > 0)
  assert.equal(edgeScroll(-500, 0, 400), -18)
})

test('파일과 폴더 번호를 나눠요', () => {
  assert.deepEqual(splitKeys(['file:12', 'folder:3', 'file:4']), { file: new Set([12, 4]), folder: new Set([3]) })
})

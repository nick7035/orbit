import assert from 'node:assert/strict'
import { test } from 'node:test'
import { cardsOf, pull, put } from './recent.js'

test('최근에 넣은 것만 남아요', () => {
  const map = new Map()
  put(map, 'a', 1, 2)
  put(map, 'b', 2, 2)
  put(map, 'a', 3, 2) // 다시 넣으면 새것으로 쳐요
  put(map, 'c', 4, 2)
  assert.deepEqual([...map], [['a', 3], ['c', 4]])
})

test('다음 쪽에 또 온 카드는 한 번만 보여요', () => {
  const pages = [{ items: [{ id: 3 }, { id: 2 }] }, { items: [{ id: 2 }, { id: 1 }] }]
  assert.deepEqual(cardsOf(pages), [{ card: { id: 3 }, i: 0 }, { card: { id: 2 }, i: 1 }, { card: { id: 1 }, i: 1 }])
})

test('보던 쪽 수만큼 다시 받고, 다음 쪽에는 마지막 줄을 넘겨요', async () => {
  const asked = []
  const load = async (page, last) => {
    asked.push([page, last?.id])
    return { items: [{ id: 10 - page }], hasNext: page < 1 }
  }
  assert.equal((await pull(load, 1, () => true)).length, 1)
  assert.equal((await pull(load, 5, () => true)).length, 2) // 목록이 줄었으면 거기까지만
  assert.deepEqual(asked, [[0, undefined], [0, undefined], [1, 10]])
  assert.equal(await pull(load, 5, () => false), null)
})

import test from 'node:test'
import assert from 'node:assert/strict'
import { notifyOnce } from './notifyOnce.js'

const memory = (init) => {
  const m = new Map(init ? [['orbit.notified', init]] : [])
  return { getItem: (k) => m.get(k) ?? null, setItem: (k, v) => m.set(k, v) }
}
/** 한 번에 하나씩만 들여보내는 잠금 */
const lock = () => {
  let last = Promise.resolve()
  return { request: (_name, fn) => (last = last.then(fn)) }
}

test('창이 여러 개여도 같은 메시지는 한 번만 알린다', async () => {
  const opts = { storage: memory(), locks: lock() }
  const shown = []
  await Promise.all([1, 2, 3].map((w) => notifyOnce('chat-7', () => shown.push(w), opts)))
  await notifyOnce('chat-8', () => shown.push('next'), opts)
  assert.deepEqual(shown, [1, 'next'])
})

test('팀 대화와 1:1 대화의 번호가 같아도 따로 알린다', async () => {
  const opts = { storage: memory(), locks: null }
  let n = 0
  await notifyOnce('chat-7', () => n++, opts)
  await notifyOnce('dm-7', () => n++, opts)
  assert.equal(n, 2)
})

test('저장이 막혔거나 값이 깨져 있어도 알림은 띄운다', async () => {
  let n = 0
  const blocked = { getItem() { throw new Error('막힘') }, setItem() {} }
  await notifyOnce('chat-1', () => n++, { storage: blocked, locks: null })
  await notifyOnce('chat-1', () => n++, { storage: memory('{깨짐'), locks: null })
  assert.equal(n, 2)
})

test('기록은 최근 50개만 남긴다', async () => {
  const storage = memory()
  for (let i = 0; i < 60; i++) await notifyOnce(`chat-${i}`, () => {}, { storage, locks: null })
  const saved = JSON.parse(storage.getItem('orbit.notified'))
  assert.equal(saved.length, 50)
  assert.equal(saved.at(-1), 'chat-59')
})

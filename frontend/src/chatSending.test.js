import test from 'node:test'
import assert from 'node:assert/strict'
import { afterReconnect } from './reconnect.js'
import { sendOnce } from './sendOnce.js'
import { withNewer, withQuote } from './features/chat/messageChanges.js'

const lost = () => Promise.reject(Object.assign(new Error('끊김'), { code: 'NETWORK_ERROR' }))

test('답을 못 받은 글을 그대로 다시 보내면 같은 번호를 써요', async () => {
  const keys = []
  const failing = (b) => { keys.push(b.clientKey); return lost() }
  const ok = (b) => { keys.push(b.clientKey); return Promise.resolve('보냄') }
  await assert.rejects(sendOnce('room:1', { content: '안녕' }, failing))
  assert.equal(await sendOnce('room:1', { content: '안녕' }, ok), '보냄')
  assert.equal(keys[0], keys[1])
  await sendOnce('room:1', { content: '안녕' }, ok) // 보낸 뒤 또 쓴 같은 글은 새 글이에요
  assert.notEqual(keys[1], keys[2])
})

test('글이 바뀌었거나, 다른 방이거나, 서버가 거절했으면 새 번호예요', async () => {
  const keys = []
  const go = (slot, content, answer) => sendOnce(slot, { content }, (b) => { keys.push(b.clientKey); return answer() }).catch(() => {})
  await go('room:2', '하나', lost)
  await go('room:2', '둘', lost)
  await go('room:3', '둘', () => Promise.reject(Object.assign(new Error('안 돼요'), { status: 403 })))
  await go('room:3', '둘', lost)
  assert.equal(new Set(keys).size, 4)
})

test('인용한 원글이 바뀌거나 지워지면 답장에도 보여요', () => {
  const m = { id: 5, content: '네', reply: { id: 3, content: '처음', deleted: false } }
  assert.equal(withQuote(m, { id: 3, content: '고침' }).reply.content, '고침')
  assert.deepEqual(withQuote(m, { id: 3, content: null, deleted: true }).reply, { id: 3, content: null, file: null, vote: null, deleted: true })
  assert.equal(withQuote(m, { id: 4, content: '남' }), m)
})

test('목록을 받는 동안 먼저 온 새 메시지를 지우지 않아요', () => {
  const page = [{ id: 1 }, { id: 2 }]
  assert.deepEqual(withNewer(page, [{ id: 2 }, { id: 3 }]).map((m) => m.id), [1, 2, 3])
  assert.equal(withNewer(page, [{ id: 2 }]), page)
  assert.deepEqual(withNewer([], [{ id: 9 }]), [{ id: 9 }])
})

test('처음 연결되기 전에 연 화면도 연결되면 다시 받아요', () => {
  let count = 0
  const early = afterReconnect(() => count++)
  early('connecting')
  early('connected')
  assert.equal(count, 1)
  const late = afterReconnect(() => count++)
  late('connected')
  assert.equal(count, 1)
})

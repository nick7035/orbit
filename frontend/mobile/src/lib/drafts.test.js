import test from 'node:test'
import assert from 'node:assert/strict'
import { draftKey, readDraft, sendDraft, watchDrafts, writeDraft } from '../chat/drafts.js'

const picked = [{ id: 5, name: '민수', start: 0 }]
const reply = { id: 3 }
let room = 0
function fresh(user = 1) {
  const key = draftKey(user, ++room)
  writeDraft(key, { text: '@민수 안녕 ', picked, reply })
  return key
}
function held() {
  let fail, pass
  const promise = new Promise((resolve, reject) => { pass = resolve; fail = reject })
  return { post: () => promise, fail, pass }
}

test('보내면 바로 비우고, 실패하면 되돌려요', async () => {
  const key = fresh()
  let body
  const request = sendDraft(key, value => {
    body = value
    return Promise.reject(new Error('실패'))
  })
  assert.deepEqual(readDraft(key), { text: '', picked: [], reply: null, error: '', sending: true })
  await assert.rejects(request)
  assert.deepEqual(body, { content: '@민수 안녕', mentionUserIds: [5], replyToId: 3 })
  assert.deepEqual(readDraft(key), { text: '@민수 안녕 ', picked, reply, error: '실패', sending: false })
})

test('그사이 새로 쓴 글과 합치고 자리를 밀어요. 새로 고른 답장은 지켜요', async () => {
  const key = fresh()
  const hold = held()
  const request = sendDraft(key, hold.post)
  writeDraft(key, { text: '@지원 또', picked: [{ id: 6, name: '지원', start: 0 }], reply: { id: 9 } })
  hold.fail(new Error('실패'))
  await assert.rejects(request)
  const now = readDraft(key)
  assert.equal(now.text, '@민수 안녕 \n@지원 또')
  assert.deepEqual(now.picked.map(p => [p.id, p.start]), [[5, 0], [6, 8]])
  assert.ok(now.text.startsWith('@지원', now.picked[1].start))
  assert.equal(now.reply.id, 9)
})

test('늦게 온 성공은 새 답장과 새 글을 건드리지 않아요', async () => {
  const key = fresh()
  const hold = held()
  const request = sendDraft(key, hold.post)
  writeDraft(key, { text: '다음 글', reply: { id: 9 } })
  hold.pass({ id: 1 })
  await request
  assert.equal(readDraft(key).text, '다음 글')
  assert.equal(readDraft(key).reply.id, 9)
})

test('방을 나갔다 돌아온 뒤 실패해도 새 입력칸에 바로 알려요', async () => {
  const key = fresh()
  const hold = held()
  const request = sendDraft(key, hold.post)
  const seen = []
  const off = watchDrafts(() => seen.push(readDraft(key).text))
  hold.fail(new Error('실패'))
  await assert.rejects(request)
  off()
  assert.deepEqual(seen, ['@민수 안녕 '])
})

test('회원이 다르면 같은 방이어도 따로예요', () => {
  writeDraft(draftKey(1, 100), { text: '내 글' })
  assert.equal(readDraft(draftKey(2, 100)).text, '')
})

test('실패 안내는 방을 나갔다 와도 남고, 글을 고치면 지워져요', async () => {
  const key = fresh()
  await assert.rejects(sendDraft(key, () => Promise.reject(Object.assign(new Error('연결'), { code: 'NETWORK_ERROR' }))))
  assert.match(readDraft(key).error, /^보냈는지 알 수 없어요/)
  writeDraft(key, { reply: null })
  assert.match(readDraft(key).error, /^보냈는지/)
  writeDraft(key, { text: '고친 글' })
  assert.equal(readDraft(key).error, '')
})

test('보내는 중에는 두 번째 글을 보내지 않아요', async () => {
  const key = fresh()
  const hold = held()
  const request = sendDraft(key, hold.post)
  writeDraft(key, { text: '둘째' })
  let calls = 0
  assert.equal(await sendDraft(key, () => calls++), undefined)
  assert.equal(calls, 0)
  assert.equal(readDraft(key).text, '둘째')
  hold.pass({ id: 1 })
  assert.deepEqual(await request, { id: 1 })
  assert.equal(readDraft(key).sending, false)
})

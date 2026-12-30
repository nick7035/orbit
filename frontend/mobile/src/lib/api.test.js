import test from 'node:test'
import assert from 'node:assert/strict'
import { api } from '../../../src/api.js'

function answer(t, fetch) {
  const before = globalThis.fetch
  globalThis.fetch = fetch
  t.after(() => { globalThis.fetch = before })
}

const offline = e => {
  assert.equal(e.code, 'NETWORK_ERROR')
  assert.equal(e.status, undefined)
  assert.match(e.message, /^인터넷에 연결되지 않았어요/)
  return true
}

test('연결에 실패하면 상태 값 없이 쉬운 문구를 줘요', async t => {
  answer(t, async () => { throw new TypeError('Failed to fetch') })
  await assert.rejects(api('/api/x'), offline)
})

test('본문을 읽다 끊겨도 같아요', async t => {
  answer(t, async () => ({ status: 200, ok: true, text: async () => { throw new TypeError('network error') } }))
  await assert.rejects(api('/api/x'), offline)
})

test('취소는 그대로 던져요', async t => {
  const abort = new DOMException('취소', 'AbortError')
  answer(t, async () => { throw abort })
  await assert.rejects(api('/api/x'), e => e === abort)
})

test('403 은 그대로예요', async t => {
  answer(t, async () => ({ status: 403, ok: false, text: async () => '<html>' }))
  await assert.rejects(api('/api/x'), e => e.code === 'NETWORK_BLOCKED' && e.status === undefined)
})

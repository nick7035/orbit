import test from 'node:test'
import assert from 'node:assert/strict'

// auth.js 가 읽는 저장소를 흉내 내요
const box = new Map()
globalThis.localStorage = { getItem: (k) => box.get(k) ?? null, setItem: (k, v) => box.set(k, String(v)), removeItem: (k) => box.delete(k) }
const { saveLogin } = await import('../../../auth.js')
const { keep, recall } = await import('./kept.js')
const login = (id) => saveLogin({ accessToken: `t${id}`, expiresAt: new Date(Date.now() + 3600e3).toISOString(), user: { id, name: `u${id}`, email: `${id}@x.test` } })

test('기억한 것을 그대로 돌려주고, 없으면 null 이다', () => {
  keep('a', [1])
  assert.deepEqual(recall('a'), [1])
  assert.equal(recall('b'), null)
})

test('다른 계정으로 바뀌면 앞 계정의 것이 보이지 않는다', () => {
  login(1)
  keep('contracts', ['1번 회원의 외주'])
  login(2)
  assert.equal(recall('contracts'), null)
  login(1)
  assert.equal(recall('contracts'), null)
})

test('너무 많아지면 오래된 것부터 버린다', () => {
  for (let i = 0; i < 45; i++) keep(`k${i}`, i)
  assert.equal(recall('k0'), null)
  assert.equal(recall('k44'), 44)
})

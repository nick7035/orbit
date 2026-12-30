import { test } from 'node:test'
import assert from 'node:assert/strict'
import { addPhone, dayLabel, endsSoon, phoneName, removePhone, shouldSee, touchPhone } from './phonePass.js'

const MINUTE = 60_000
const HOUR = 60 * MINUTE

function browser(t) {
  const data = new Map()
  const before = Object.getOwnPropertyDescriptor(globalThis, 'localStorage')
  Object.defineProperty(globalThis, 'localStorage', { configurable: true, value: {
    getItem: key => data.get(key) ?? null,
    setItem: (key, value) => data.set(key, value),
    removeItem: key => data.delete(key),
  } })
  t.after(() => {
    if (before) Object.defineProperty(globalThis, 'localStorage', before)
    else delete globalThis.localStorage
  })
}

const reply = (data, status = 200) => new Response(JSON.stringify(status === 200
  ? { success: true, data } : { success: false, error: { code: 'X', message: '실패' } }), { status })
const seen = (gate, state = 'mine') => reply({ gate, current: { state, expiresAt: null } })

test('와이파이에서 늘렸으면 12시간, 그 밖에는 1분 쉬어요', () => {
  const inside = { user: 1, at: 0, extended: true }
  const outside = { user: 1, at: 0, extended: false }
  assert.equal(shouldSee(null, 1, 0), true)
  assert.equal(shouldSee(inside, 1, 12 * HOUR - 1), false)
  assert.equal(shouldSee(inside, 1, 12 * HOUR), true)
  assert.equal(shouldSee(outside, 1, MINUTE - 1), false)
  assert.equal(shouldSee(outside, 1, MINUTE), true)
  assert.equal(shouldSee(inside, 2, 1), true)
  assert.equal(shouldSee({ ...inside, at: HOUR }, 1, 0), true)
})

test('밖에서 열었고 5일 이하로 남았을 때만 알려요', () => {
  const now = Date.parse('2027-01-18T00:00:00Z')
  const data = (gate, state, days) => ({ gate, current: { state, expiresAt: new Date(now + days * 24 * HOUR).toISOString() } })
  assert.equal(endsSoon(data('pass', 'mine', 5), now), true)
  assert.equal(endsSoon(data('pass', 'mine', 5.01), now), false)
  assert.equal(endsSoon(data('inside', 'mine', 1), now), false)
  assert.equal(endsSoon(data('pass', 'other', 1), now), false)
  assert.equal(endsSoon(undefined, now), false)
  assert.equal(dayLabel('2027-01-22T15:30:00Z'), '1월 23일') // 한국 날짜
})

test('기종을 못 읽으면 안드로이드 휴대폰이에요', async t => {
  assert.equal(await phoneName(), '안드로이드 휴대폰')
  navigator.userAgentData = { getHighEntropyValues: async () => ({ model: 'SM-S921N' }) }
  t.after(() => { delete navigator.userAgentData })
  assert.equal(await phoneName(), 'SM-S921N')
})

test('아침에 밖에서 열고 1분 뒤 와이파이에서 돌아오면 다시 불러요', async t => {
  browser(t)
  let now = 1_000_000
  let gate = 'pass'
  t.mock.method(Date, 'now', () => now)
  const fetch = t.mock.method(globalThis, 'fetch', async () => seen(gate))
  await touchPhone(1)
  gate = 'inside'
  now += MINUTE
  await touchPhone(1)
  now += HOUR
  await touchPhone(1)
  assert.equal(fetch.mock.callCount(), 2)
})

test('로그인이 끝나 실패한 것은 쉬지 않고 다시 불러요', async t => {
  browser(t)
  let status = 401
  const fetch = t.mock.method(globalThis, 'fetch', async () => status === 200 ? seen('inside') : reply(null, status))
  await assert.rejects(touchPhone(1))
  status = 200
  await touchPhone(1)
  assert.equal(fetch.mock.callCount(), 2)
})

test('끊기와 등록은 먼저 보낸 seen 이 끝난 뒤에 보내요', async t => {
  browser(t)
  const sent = []
  let answer
  t.mock.method(globalThis, 'fetch', (path, options = {}) => {
    sent.push(`${options.method} ${path}`)
    if (path.endsWith('/seen')) return new Promise(resolve => { answer = () => resolve(seen('inside')) })
    return Promise.resolve(reply(null))
  })
  const all = [touchPhone(1), removePhone({ current: true }), addPhone('폰'), removePhone({ id: 3 })]
  while (!answer) await new Promise(resolve => setImmediate(resolve))
  await new Promise(resolve => setImmediate(resolve))
  assert.deepEqual(sent, ['POST /api/phone-pass/seen'])
  answer()
  await Promise.all(all)
  assert.deepEqual(sent.slice(1),
    ['DELETE /api/phone-pass/current', 'POST /api/phone-pass', 'DELETE /api/phone-pass/3'])
})

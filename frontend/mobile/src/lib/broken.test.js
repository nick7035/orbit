import test from 'node:test'
import assert from 'node:assert/strict'
import { brokenMessage, checkScreen, isLoadError, shouldReload } from './broken.js'

const entry = '/assets/mobile-abc.js'
const page = (status, html = '') => async (url, options) => {
  assert.equal(url, '/m')
  assert.equal(options.cache, 'no-store')
  return { status, ok: status < 300, text: async () => html }
}
const check = fetch => checkScreen({ entry, fetch, signal: new AbortController().signal })

test('화면 파일을 못 받은 오류만 가려요', () => {
  assert.ok(isLoadError(new TypeError('Failed to fetch dynamically imported module: https://x/assets/a.js')))
  assert.ok(isLoadError(new Error('Unable to preload CSS for /assets/a.css')))
  assert.equal(isLoadError(new TypeError("Cannot read properties of undefined (reading 'x')")), false)
})

test('새 버전 · 같은 버전 · 연결 안 됨 · 403', async () => {
  assert.equal(await check(page(200, '<script type="module" src="/assets/mobile-new.js"></script>')), 'new')
  assert.equal(await check(page(200, `<script type="module" src="${entry}"></script>`)), 'same')
  assert.equal(await check(async () => { throw new TypeError() }), 'offline')
  assert.equal(await check(page(403)), 'blocked')
  assert.equal(await check(page(502)), 'failed')
})

test('저절로는 새 버전만, 다시 시도는 /m 이 열리면 새로 고쳐요', () => {
  assert.equal(shouldReload('new', false), true)
  assert.equal(shouldReload('same', false), false)
  assert.equal(shouldReload('same', true), true)
  for (const result of ['offline', 'blocked', 'failed', null]) assert.equal(shouldReload(result, true), false)
  assert.match(brokenMessage('offline'), /인터넷/)
  assert.match(brokenMessage('blocked'), /허용된/)
  assert.equal(brokenMessage('same'), '화면을 못 열었어요')
})

test('화면을 떠난 뒤 온 답은 버려요', async () => {
  for (const fail of [false, true]) {
    const controller = new AbortController()
    let finish
    const request = checkScreen({ entry, signal: controller.signal, fetch: () => new Promise((resolve, reject) => {
      finish = () => fail ? reject(new TypeError()) : resolve({ status: 200, ok: true, text: async () => '' })
    }) })
    controller.abort()
    finish()
    assert.equal(await request, null)
  }
})

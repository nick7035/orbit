import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { api, upload } from './api.js'
import { clearRevokedPush } from './pushDevice.js'

for (const method of ['api', 'upload']) {
  test(method + '에서 입구의 403과 서버의 403을 구분해요', async t => {
    let body
    t.mock.method(globalThis, 'fetch', async () => new Response(body, { status: 403 }))
    globalThis.XMLHttpRequest = class {
      upload = {}
      status = 403
      open() {}
      send() {
        this.responseText = body
        this.onload()
      }
    }
    t.after(() => { delete globalThis.XMLHttpRequest })
    const request = () => method === 'api' ? api('/api/test') : upload('/api/test', new Blob()).promise
    body = '접근 권한이 없어요.'
    await assert.rejects(request(), e => {
      assert.equal('status' in e, false)
      assert.equal(e.code, 'NETWORK_BLOCKED')
      assert.equal(e.message, '허용된 인터넷 연결에서만 쓸 수 있어요. 와이파이를 확인해 주세요')
      return true
    })
    body = JSON.stringify({ success: false, error: { code: 'FORBIDDEN', message: '권한이 없어요' } })
    await assert.rejects(request(), { status: 403, code: 'FORBIDDEN', message: '권한이 없어요' })
  })
}

for (const permission of ['default', 'denied']) {
  test(permission + '일 때 알림을 켰던 사람만 다시 안내해요', async t => {
    const asked = 'orbit.push.asked.7'
    const data = new Map([[asked, '1']])
    globalThis.window = new EventTarget()
    const storage = Object.getOwnPropertyDescriptor(globalThis, 'localStorage')
    Object.defineProperty(globalThis, 'localStorage', { configurable: true, value: {
      getItem: key => data.get(key) ?? null,
      removeItem: key => data.delete(key),
    } })
    navigator.serviceWorker = { getRegistration: async () => undefined }
    t.after(() => {
      delete globalThis.window
      if (storage) Object.defineProperty(globalThis, 'localStorage', storage)
      else delete globalThis.localStorage
      delete navigator.serviceWorker
    })
    await clearRevokedPush(7, permission)
    assert.equal(data.get(asked), '1')
    data.set('orbit.push', JSON.stringify({ user: 7, id: 3 }))
    await clearRevokedPush(7, permission)
    assert.equal(data.has(asked), false)
    assert.equal(data.has('orbit.push'), false)
  })
}

test('앱 연결 파일은 비어 있거나 Orbit 지문 하나만 있어요', async () => {
  const file = new URL('../public/.well-known/assetlinks.json', import.meta.url)
  const links = JSON.parse(await readFile(file, 'utf8'))
  if (Array.isArray(links) && !links.length) return
  const fingerprint = links[0].target.sha256_cert_fingerprints[0]
  assert.match(fingerprint, /^(?:[\dA-F]{2}:){31}[\dA-F]{2}$/)
  assert.deepEqual(links, [{
    relation: ['delegate_permission/common.handle_all_urls'],
    target: { namespace: 'android_app', package_name: 'kr.co.orbitstation.app', sha256_cert_fingerprints: [fingerprint] },
  }])
})

import { test } from 'node:test'
import assert from 'node:assert/strict'
import { isOpenOnWeb, needsDesktopApp } from './webGate.js'
import { kakaoResultPath } from '../pages/auth/kakaoLink.js'

const WIN = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Safari/537.36'
const web = { dev: false, desktop: false }

test('윈도우 크롬·엣지는 막는다', () => {
  assert.equal(needsDesktopApp(WIN, web), true)
  assert.equal(needsDesktopApp(`${WIN} Edg/140.0`, web), true)
})

test('앱 · 다른 운영체제 · 개발 서버는 막지 않는다', () => {
  assert.equal(needsDesktopApp(WIN, { dev: false, desktop: true }), false) // 메인 창
  assert.equal(needsDesktopApp(`${WIN} Electron/45.5.0`, web), false) // 앱이 연 새 창
  assert.equal(needsDesktopApp(WIN, { dev: true, desktop: false }), false)
  for (const ua of [
    'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) Chrome/140.0',
    'Mozilla/5.0 (X11; Linux x86_64) Firefox/140.0',
    'Mozilla/5.0 (Linux; Android 15) Chrome/140.0 Mobile',
    'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) Safari/604.1',
  ]) assert.equal(needsDesktopApp(ua, web), false, ua)
})

test('웹에서 여는 주소와 막는 주소', () => {
  for (const p of ['/login', '/Login', '/login/', '/login/oauth', '/login/kakao', '/signup', '/password-reset',
    '/join/abc', '/join/qr', '/join/abc/', '/invite/x1', '/market', '/market/requests/3', '/studio', '/messages', '/contracts/12']) {
    assert.equal(isOpenOnWeb(p), true, p)
  }
  for (const p of ['/', '/app', '/me', '/teams', '/teams/1', '/TEAMS/1', '/teams/new', '/joinx', '/join', '/join/',
    '/loginx', '/login/foo', '/marketplace']) {
    assert.equal(isOpenOnWeb(p), false, p)
  }
})

test('카카오 첫 연결 뒤 갈 곳', () => {
  const ok = { ok: true }
  for (const to of ['/market/requests/3', '/invite/x1', '/community', '/app']) assert.equal(kakaoResultPath(ok, to, true), to)
  // 앱·Mac 은 그대로
  assert.equal(kakaoResultPath(ok, '/market', false), '/me?kakao=connected')
  assert.equal(kakaoResultPath(ok, '/join/qr', false), '/join/qr')
  assert.equal(kakaoResultPath(ok, '/m/chat', false), '/m/chat')
  const fail = { ok: false, message: '이미 연결됐어요' }
  for (const webOnly of [true, false]) {
    assert.equal(kakaoResultPath(fail, '/market', webOnly), `/me?kakao=error&reason=${encodeURIComponent(fail.message)}`)
  }
})

/** 저장 못 한 글만 담는 가짜 localStorage. 열어 준 상태가 남지 않게 판정 모듈을 새로 불러요 */
let loaded = 0
async function gate(...keys) {
  globalThis.localStorage = Object.fromEntries(keys.map((key) => [key, '{}']))
  return import(`./webGate.js?draft=${++loaded}`)
}
const doc = (userId) => `orbit.docDraft.v1.${userId}.10.ab`
const code = (userId) => `orbit.codeDraft.v1.${userId}.20.cd`

test('내 문서 글이나 코드가 남아 있으면 막지 않는다', async () => {
  for (const key of [doc(1), code(1)]) {
    const { blocksOrbit } = await gate(key)
    assert.equal(blocksOrbit(1, true), false, key)
  }
})

test('남의 글만 있거나 글이 없으면 막는다', async () => {
  for (const keys of [[doc(2), code(11)], []]) {
    const { blocksOrbit } = await gate(...keys)
    assert.equal(blocksOrbit(1, true), true)
  }
  const { blocksOrbit } = await gate()
  assert.equal(blocksOrbit(undefined, true), true)
})

test('로그인하지 않았으면 누구의 글이든 있으면 막지 않는다', async () => {
  for (const key of [doc(2), code(3)]) {
    const { blocksOrbit } = await gate(key)
    assert.equal(blocksOrbit(undefined, true), false, key)
  }
})

test('한 번 열어 준 뒤에는 글이 없어져도 계속 연다', async () => {
  const { blocksOrbit, isOpenedForDrafts } = await gate(doc(1))
  assert.equal(isOpenedForDrafts(), false)
  assert.equal(blocksOrbit(1, true), false)
  globalThis.localStorage = {}
  assert.equal(blocksOrbit(1, true), false)
  assert.equal(isOpenedForDrafts(), true)
})

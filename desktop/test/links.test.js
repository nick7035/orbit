const test = require('node:test')
const assert = require('node:assert/strict')
const { isWebPageUrl, appLoginCode, isLoginPage } = require('../src/links')

const BASE = 'https://orbitstation.co.kr'

test('마켓 · 커뮤니티 주소만 브라우저로 보낸다', () => {
  for (const p of ['/market', '/market/requests/3', '/studio', '/messages?t=1', '/contracts/12#a', '/community', '/community/blueprint/1?x#y']) assert.equal(isWebPageUrl(BASE + p, BASE), true, p)
  for (const p of ['/', '/app', '/marketplace', '/teams/1/chat', '/communityx', '/login?next=/market', '/login?redirect=/community']) assert.equal(isWebPageUrl(BASE + p, BASE), false, p)
})

test('다른 사이트와 잘못된 주소는 해당하지 않는다', () => {
  assert.equal(isWebPageUrl('https://evil.example/market', BASE), false)
  assert.equal(isWebPageUrl('https://evil.example/community', BASE), false)
  assert.equal(isWebPageUrl('http://orbitstation.co.kr/market', BASE), false)
  assert.equal(isWebPageUrl('javascript:alert(1)', BASE), false)
  assert.equal(isWebPageUrl('/market', BASE), false)
  assert.equal(isWebPageUrl(BASE + '/market', null), false)
})

test('orbit:// 주소에서는 모양이 맞는 로그인 코드만 꺼낸다', () => {
  const code = 'aB3_-'.repeat(8) + 'xyz'
  assert.equal(appLoginCode(`orbit://open?code=${code}`), code)
  assert.equal(appLoginCode(`orbit://open/?code=${code}`), code)
  for (const bad of ['orbit://open', 'orbit://open?code=', `orbit://open?code=${code}a`, 'orbit://open?code=../../x', `orbit://other?code=${code}`,
    `https://open?code=${code}`, '--hidden', undefined]) assert.equal(appLoginCode(bad), null, String(bad))
})

test('로그인 전 화면에서만 웹에서 온 로그인을 받는다', () => {
  for (const p of ['/login', '/login?redirect=/app', '/login/app', '/signup', '/password-reset']) assert.equal(isLoginPage(BASE + p, BASE), true, p)
  for (const p of ['/app', '/teams/1/meeting', '/loginx', '/']) assert.equal(isLoginPage(BASE + p, BASE), false, p)
  assert.equal(isLoginPage('https://evil.example/login', BASE), false)
  assert.equal(isLoginPage('', BASE), false)
})

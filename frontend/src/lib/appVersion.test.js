import test from 'node:test'
import assert from 'node:assert/strict'
import { appVersion, isOldVersion } from './appVersion.js'

const app = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Orbit/0.3.4 Chrome/156.0.8078.109 Electron/45.5.0 Safari/537.36'

test('앱에서만 앱 버전을 읽는다', () => {
  assert.equal(appVersion(app), '0.3.4')
  assert.equal(appVersion('Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/156.0.0.0 Safari/537.36'), null)
  assert.equal(appVersion('Mozilla/5.0 Other/1.0.0 Electron/45.5.0'), null)
})

test('최신보다 옛날 버전일 때만 true', () => {
  assert.equal(isOldVersion('0.3.4', '0.3.5'), true)
  assert.equal(isOldVersion('0.3.9', '0.3.10'), true) // 글자가 아니라 숫자로 비교
  assert.equal(isOldVersion('0.3.4', '0.3.4'), false)
  assert.equal(isOldVersion('0.4.0', '0.3.9'), false)
  assert.equal(isOldVersion('0.3.4', null), false)
  assert.equal(isOldVersion(null, '0.3.4'), false)
})

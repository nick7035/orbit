import test from 'node:test'
import assert from 'node:assert/strict'
import { withRecent } from './searchTerms.js'

test('띄어쓰기나 대소문자만 다른 말은 한 번만 나온다', () => {
  assert.deepEqual(withRecent(['로고 디자인', '앱'], '로고디자인'), ['로고디자인', '앱'])
})

test('최근 검색어는 새로 찾은 말이 맨 앞이고, 같은 말은 한 번만, 5개까지다', () => {
  assert.deepEqual(withRecent(['로고', '앱'], ' 앱 '), ['앱', '로고'])
  assert.deepEqual(withRecent(['로고'], '  '), ['로고'])
  assert.deepEqual(withRecent(['1', '2', '3', '4', '5'], '6'), ['6', '1', '2', '3', '4'])
})

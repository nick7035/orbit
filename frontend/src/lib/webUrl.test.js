import assert from 'node:assert/strict'
import { test } from 'node:test'
import { tidyUrl, withHttps } from './webUrl.js'

test('https:// 가 없으면 붙여요', () => {
  for (const [typed, want] of [
    ['naver.com', 'https://naver.com'], [' www.naver.com/a?b=1#c ', 'https://www.naver.com/a?b=1#c'],
    ['a.kr:8080/x', 'https://a.kr:8080/x'], ['//naver.com', 'https://naver.com'], ['한글.한국', 'https://한글.한국'],
    ['a.kr/go?to=https://b.kr', 'https://a.kr/go?to=https://b.kr'],
  ]) assert.equal(withHttps(typed), want)
})

test('이미 붙어 있으면 그대로 두고, 두 번 붙었으면 하나만 남겨요', () => {
  for (const url of ['https://naver.com', 'http://naver.com', 'HTTPS://naver.com', 'https://a.kr/https://b.kr', 'http://localhost:3000']) assert.equal(withHttps(url), url)
  assert.equal(withHttps('https://https://naver.com'), 'https://naver.com')
  assert.equal(withHttps('https://http://https://naver.com/a'), 'https://naver.com/a')
  assert.equal(withHttps(withHttps('naver.com')), 'https://naver.com')
})

test('사이트 주소가 아니면 손대지 않아요 (위험한 주소가 통과하지 않게)', () => {
  for (const text of ['', 'javascript:alert(1)', 'javascript:a.com', 'data:text/html,a.kr', 'mailto:a@b.kr', 'a@b.kr', 'ftp://a.kr', '그냥 글자', '/teams/1/board', 'https://', '3.5']) assert.equal(withHttps(text), text)
  assert.equal(withHttps(null), '')
})

test('칸에서 나올 때 바뀐 것이 있을 때만 바꿔요', () => {
  const got = []
  tidyUrl('https://a.kr', (v) => got.push(v)).onBlur()
  tidyUrl('a.kr', (v) => got.push(v)).onBlur()
  assert.deepEqual(got, ['https://a.kr'])
})

import test from 'node:test'
import assert from 'node:assert/strict'
import { FIX, briefQuestions, optionOf, putAnswer, tidyBrief } from './brief.js'

const keys = (c, b) => briefQuestions(c, b).map((q) => q.key)

test('분야마다 필요한 것만 묻고, 기술은 앱·웹에서만 묻는다', () => {
  assert.deepEqual(keys('DEV_WEB'), ['kind', 'screens', 'design', 'tech', 'ready'])
  assert.deepEqual(keys('MARKETING'), ['channel', 'term', 'ready'])
  assert.deepEqual(keys(''), ['kind', 'ready'])
  for (const c of ['DESIGN', 'DOC', 'VIDEO']) assert.ok(!keys(c).includes('tech') && keys(c).includes('files'))
})

test('고치는 일이면 지금 쓰는 기술을 묻는다', () => {
  const tech = briefQuestions('DEV_APP', [{ key: 'kind', value: FIX }]).find((q) => q.key === 'tech')
  assert.equal(tech.label, '지금 쓰는 기술')
})

test('서버가 받는 모양: 질문 12개 · 이름 40자 안, 열쇠는 영어 소문자', () => {
  for (const c of ['DEV_APP', 'DEV_WEB', 'DESIGN', 'DOC', 'VIDEO', 'MARKETING', '']) {
    const qs = briefQuestions(c)
    assert.ok(qs.length <= 12)
    for (const q of qs) assert.ok(/^[a-z]{1,20}$/.test(q.key) && q.label.length <= 40 && q.options.every((o) => optionOf(o).value))
  }
})

test('올릴 때는 이 분야의 답만 차례대로 남기고, 고른 기술을 표에도 적는다', () => {
  let b = putAnswer([], { key: 'ready', label: '준비 상태' }, '생각만 있어요')
  b = putAnswer(b, { key: 'kind', label: '하는 일' }, '새로 만들기')
  b = putAnswer(b, { key: 'mood', label: '원하는 느낌' }, '귀엽게')
  const web = tidyBrief('DEV_WEB', b, ['React', 'Spring'])
  assert.deepEqual(web.brief.map((x) => [x.key, x.value]), [['kind', '새로 만들기'], ['tech', 'React, Spring'], ['ready', '생각만 있어요']])
  assert.deepEqual(tidyBrief('DESIGN', b, ['React']).skills, [])
  assert.equal(putAnswer(b, { key: 'mood' }, '').length, 2)
})

test('새로 만들기에서 고치기로 바꾸면 기술 답을 비운다', () => {
  const b = [{ key: 'kind', value: '새로 만들기' }, { key: 'tech', value: '전문가에게 맡길래요' }]
  assert.deepEqual(putAnswer(b, { key: 'kind', label: '하는 일' }, FIX).map((x) => x.key), ['kind'])
  assert.equal(putAnswer(b, { key: 'kind', label: '하는 일' }, '아직 몰라요').length, 2)
})
